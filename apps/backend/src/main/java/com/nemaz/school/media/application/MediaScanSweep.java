package com.nemaz.school.media.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.nemaz.school.media.MediaStatus;
import com.nemaz.school.media.domain.MalwareScanner;
import com.nemaz.school.media.infrastructure.MediaRepository;
import io.micrometer.core.instrument.MeterRegistry;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Retries the malware scans that are due (U-11): files whose attempt ended in a retryable error and whose back-off has passed,
 * and files whose worker died (its lease expired). {@link MediaProcessor#process} decides what is really due and quarantines a
 * file that has waited too long or used up its attempts, so this job only offers candidates. It also keeps the gauges that the
 * runbook alerts on: {@code school.media.scan.backlog} (files waiting), {@code school.media.scan.oldest.seconds} (the longest
 * wait) and {@code school.media.scanner.up} (1 when the scanner answers a ping).
 */
@Component
public class MediaScanSweep {

	private static final Logger log = LoggerFactory.getLogger(MediaScanSweep.class);

	private static final int BATCH = 50;

	/** One run stops starting new scans after this long (the lock is held for the run). */
	static final Duration BUDGET = Duration.ofMinutes(5);

	private final MediaRepository media;

	private final MediaProcessor processor;

	private final MalwareScanner scanner;

	private final Clock clock;

	private final AtomicLong backlog = new AtomicLong();

	private final AtomicLong oldestSeconds = new AtomicLong();

	private final AtomicLong up = new AtomicLong(1);

	MediaScanSweep(MediaRepository media, MediaProcessor processor, MalwareScanner scanner, MeterRegistry meters,
			Clock clock) {
		this.media = media;
		this.processor = processor;
		this.scanner = scanner;
		this.clock = clock;
		meters.gauge("school.media.scan.backlog", this.backlog);
		meters.gauge("school.media.scan.oldest.seconds", this.oldestSeconds);
		meters.gauge("school.media.scanner.up", this.up);
	}

	@Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT1M")
	@SchedulerLock(name = "media.scan-sweep", lockAtMostFor = "PT15M")
	public Integer sweep() {
		Instant start = this.clock.instant();
		int handled = 0;
		// one batch per run (the job runs every 30 seconds): a file that cannot be advanced is not retried in a tight loop
		List<UUID> due = this.media.findScanDue(start, PageRequest.of(0, BATCH));
		for (UUID id : due) {
			try {
				this.processor.process(id);
				handled++;
			}
			catch (RuntimeException ex) {
				// the file stays SCANNING with its lease; the next run (or the age limit) deals with it
				log.warn("Scan sweep failed for media {}: {}", id, ex.getClass().getSimpleName());
			}
			if (Duration.between(start, this.clock.instant()).compareTo(BUDGET) > 0) {
				break;
			}
		}
		refreshGauges();
		return handled;
	}

	void refreshGauges() {
		this.backlog.set(this.media.countByStatus(MediaStatus.SCANNING));
		Instant oldest = this.media.oldestScanStart();
		this.oldestSeconds.set((oldest == null) ? 0 : Math.max(0, Duration.between(oldest, this.clock.instant()).toSeconds()));
		this.up.set(this.scanner.reachable() ? 1 : 0);
	}

}
