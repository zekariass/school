package com.nemaz.school.media.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.nemaz.school.media.domain.Media;
import com.nemaz.school.media.domain.ObjectStorage;
import com.nemaz.school.media.infrastructure.MalwareScannerProperties;
import com.nemaz.school.media.infrastructure.MediaRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes uploads that were requested but never completed: after 24 hours the row and any
 * object the client left behind are deleted. Completing later gives 404, and the client simply
 * asks for a new upload. Also deletes the objects of quarantined files after their retention
 * period ({@link #purgeQuarantined()}).
 */
@Component
public class MediaMaintenance {

	private static final Logger log = LoggerFactory.getLogger(MediaMaintenance.class);

	static final Duration STALE_AFTER = Duration.ofHours(24);

	private static final int BATCH = 200;

	private final MediaRepository media;

	private final ObjectStorage storage;

	private final Clock clock;

	private final MalwareScannerProperties scanner;

	MediaMaintenance(MediaRepository media, ObjectStorage storage, Clock clock, MalwareScannerProperties scanner) {
		this.media = media;
		this.storage = storage;
		this.clock = clock;
		this.scanner = scanner;
	}

	/**
	 * Deletes the stored object of quarantined files once the retention period ({@code school.media.scanner.quarantine-retention},
	 * default 7 days, {@code PT0S} for the next run) has passed. Decision (U-11): the safer choice is deletion. Nothing delivers a
	 * quarantined file to anybody, so the only reason to keep the bytes is an operator's investigation in the object store; the row
	 * (signature code, scanner, times) stays as the record, and the uploader still has the original on their device.
	 */
	@Scheduled(cron = "0 45 * * * *", zone = "UTC")
	@SchedulerLock(name = "media.purge-quarantined", lockAtMostFor = "PT30M")
	@Transactional
	public Integer purgeQuarantined() {
		Instant now = this.clock.instant();
		int total = 0;
		List<Media> due;
		do {
			due = this.media.findQuarantinedToPurge(now.minus(this.scanner.quarantineRetention()), PageRequest.of(0, BATCH));
			for (Media m : due) {
				this.storage.delete(m.getObjectKey());
				this.storage.delete(MediaKeys.uploadKey(m.getObjectKey()));
				m.originalPurged(now);
			}
			this.media.saveAllAndFlush(due);
			total += due.size();
		}
		while (due.size() == BATCH);
		if (total > 0) {
			log.info("Deleted the objects of {} quarantined files", total);
		}
		return total;
	}

	@Scheduled(cron = "0 15 * * * *", zone = "UTC")
	@SchedulerLock(name = "media.purge-stale-uploads", lockAtMostFor = "PT30M")
	@Transactional
	public Integer purgeStaleUploads() {
		int total = 0;
		List<Media> stale;
		do {
			stale = this.media.findStalePending(this.clock.instant().minus(STALE_AFTER), PageRequest.of(0, BATCH));
			for (Media m : stale) {
				this.storage.delete(MediaKeys.clientKey(m.getMediaKind(), m.getObjectKey()));
				this.storage.delete(m.getObjectKey());
			}
			this.media.deleteAll(stale);
			this.media.flush();
			total += stale.size();
		}
		while (stale.size() == BATCH);
		if (total > 0) {
			log.info("Removed {} stale media uploads", total);
		}
		return total;
	}

}
