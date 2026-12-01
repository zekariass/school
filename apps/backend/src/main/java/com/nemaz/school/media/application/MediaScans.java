package com.nemaz.school.media.application;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.media.MediaQuarantined;
import com.nemaz.school.media.MediaStatus;
import com.nemaz.school.media.domain.MalwareScanner;
import com.nemaz.school.media.domain.Media;
import com.nemaz.school.media.domain.MediaVariantRow;
import com.nemaz.school.media.domain.ObjectStorage;
import com.nemaz.school.media.domain.ObjectStorage.ObjectHead;
import com.nemaz.school.media.domain.ScanResult;
import com.nemaz.school.media.infrastructure.MalwareScannerProperties;
import com.nemaz.school.media.infrastructure.MediaRepository;
import com.nemaz.school.media.infrastructure.MediaVariantRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The malware scan of one document (U-11), fail closed.
 *
 * <p>
 * An attempt (outside any transaction, it can take a while): the upload is copied from the key the client could write to into the
 * platform's own key (so the bytes scanned are the bytes served), its size and first bytes are checked again, and the copy is
 * streamed to the {@link MalwareScanner}. The verdict is applied in a short transaction:
 * <ul>
 * <li>CLEAN: the file may be processed (PROCESSING) and, after that, READY. Nothing else makes a document READY.</li>
 * <li>INFECTED: QUARANTINED at once, signature code kept, audit row, {@link MediaQuarantined} event.</li>
 * <li>ERROR (scanner down, slow, size limit, storage trouble): the file stays SCANNING and unreadable; a retryable error is
 * repeated with an exponential back-off by the sweep job; a permanent error, too many attempts, or too long a wait ends in
 * QUARANTINED with reason {@code scan_failed}. An error is never turned into a pass.</li>
 * </ul>
 * Scanner output, file names and uploader text never reach logs, audit rows or events.
 */
@Component
class MediaScans {

	private static final Logger log = LoggerFactory.getLogger(MediaScans.class);

	static final String FAILED_INFECTED = "scan_infected";

	static final String FAILED_SCAN = "scan_failed";

	private final MalwareScanner scanner;

	private final MalwareScannerProperties props;

	private final MediaRepository media;

	private final MediaVariantRepository variants;

	private final ObjectStorage storage;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final MeterRegistry meters;

	private final Clock clock;

	private final TransactionTemplate tx;

	MediaScans(MalwareScanner scanner, MalwareScannerProperties props, MediaRepository media,
			MediaVariantRepository variants, ObjectStorage storage, AuditLog audit, ApplicationEventPublisher events,
			MeterRegistry meters, Clock clock, PlatformTransactionManager transactions) {
		this.scanner = scanner;
		this.props = props;
		this.media = media;
		this.variants = variants;
		this.storage = storage;
		this.audit = audit;
		this.events = events;
		this.meters = meters;
		this.clock = clock;
		this.tx = new TransactionTemplate(transactions);
	}

	/** The end of a worker's lease. Truncated to microseconds, as stored, so that it can be compared with what the database returns. */
	Instant leaseUntil(Instant now) {
		return now.plus(this.props.lease()).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
	}

	boolean expired(Media m, Instant now) {
		return m.getScanStartedAt() != null && m.getScanStartedAt().plus(this.props.maxAge()).isBefore(now);
	}

	/**
	 * Runs one scan attempt of a claimed file and applies its verdict. Returns true only when the file is clean and has moved to
	 * PROCESSING; in every other case it is unreadable (still SCANNING, or QUARANTINED, or gone) and the caller stops. {@code lease}
	 * is the end of the lease the worker took when it claimed the file: a verdict is applied only while that lease is still the
	 * file's (fencing). A worker that was too slow and was replaced must not make the file READY, because the worker that replaced it
	 * may have copied newer bytes over the object it scanned.
	 */
	boolean scan(UUID mediaId, String objectKey, String mimeType, long sizeBytes, Instant lease) {
		ScanResult result = attempt(mediaId, objectKey, mimeType, sizeBytes);
		Boolean proceed = this.tx.execute((status) -> apply(mediaId, result, lease));
		return Boolean.TRUE.equals(proceed);
	}

	private ScanResult attempt(UUID mediaId, String objectKey, String mimeType, long sizeBytes) {
		try {
			String uploadKey = MediaKeys.uploadKey(objectKey);
			if (!uploadKey.equals(objectKey) && this.storage.head(uploadKey).isPresent()) {
				// scan what the platform holds, not what the uploader's URL can still change
				this.storage.copy(uploadKey, objectKey);
				this.storage.delete(uploadKey);
			}
			Optional<ObjectHead> head = this.storage.head(objectKey);
			if (head.isEmpty()) {
				return ScanResult.error("object_missing", false);
			}
			if (head.get().size() != sizeBytes) {
				return ScanResult.error("size_changed", false);
			}
			Set<String> detected = MagicBytes.detect(this.storage.getRange(objectKey, 0, MagicBytes.SNIFF_LENGTH));
			if (!detected.contains(mimeType)) {
				return ScanResult.error("content_mismatch", false);
			}
			try (InputStream in = this.storage.get(objectKey)) {
				return this.scanner.scan(in, sizeBytes);
			}
		}
		catch (IOException | RuntimeException ex) {
			// the object store failed, or the adapter broke its contract: never a pass
			log.warn("Scan of media {} could not run: {}", mediaId, ex.getClass().getSimpleName());
			return ScanResult.error("storage_error", true);
		}
	}

	private boolean apply(UUID mediaId, ScanResult result, Instant lease) {
		Media m = this.media.lockById(mediaId).orElse(null);
		if (m == null || m.getStatus() != MediaStatus.SCANNING || !lease.equals(m.getScanNextAt())) {
			// deleted, or taken over by another worker after the lease expired: this verdict is not applied
			return false;
		}
		Instant now = this.clock.instant();
		switch (result.verdict()) {
			case CLEAN -> {
				m.scanClean(this.scanner.id(), now);
				this.media.saveAndFlush(m);
				count("clean");
				return true;
			}
			case INFECTED -> {
				quarantine(m, MediaQuarantined.INFECTED, result.signature(), null, now);
				count("infected");
				return false;
			}
			default -> {
				count("error");
				m.scanFailedAttempt(now.plus(backoff(m.getScanAttempts() + 1)));
				boolean giveUp = !result.retryable() || m.getScanAttempts() >= this.props.maxAttempts() || expired(m, now);
				if (giveUp) {
					quarantine(m, MediaQuarantined.SCAN_FAILED, null, result.errorCode(), now);
				}
				else {
					this.media.saveAndFlush(m);
				}
				return false;
			}
		}
	}

	/** Called in a transaction with the row locked: a file that waited too long, or a permanent error. */
	void quarantineExpired(Media m, Instant now) {
		quarantine(m, MediaQuarantined.SCAN_FAILED, null, "max_age", now);
		count("error");
	}

	/** Exponential back-off: initial delay, doubled per attempt, capped. */
	Duration backoff(int attempt) {
		Duration delay = this.props.retryInitialDelay();
		for (int i = 1; i < attempt && delay.compareTo(this.props.retryMaxDelay()) < 0; i++) {
			delay = delay.multipliedBy(2);
		}
		return (delay.compareTo(this.props.retryMaxDelay()) > 0) ? this.props.retryMaxDelay() : delay;
	}

	private void quarantine(Media m, String reason, String signature, String detail, Instant now) {
		boolean infected = MediaQuarantined.INFECTED.equals(reason);
		m.quarantinedByScan(infected ? FAILED_INFECTED : FAILED_SCAN, signature, now);
		this.media.saveAndFlush(m);
		// a file that had previews when it was READY (a rescan after the scanner was introduced) must not keep them
		List<MediaVariantRow> rows = this.variants.findByMediaIdOrderByVariant(m.getId());
		rows.forEach((v) -> this.storage.delete(v.getObjectKey()));
		this.variants.deleteByMediaId(m.getId());
		this.audit.record(AuditEntry.of("media.quarantined", AuditOutcome.FAILURE)
			.actor(null)
			.target("media", m.getId())
			.school(m.getSchoolId())
			.metadata("purpose", m.getPurpose().name())
			.metadata("reason", reason)
			.metadata("signature", signature)
			.metadata("detail", detail)
			.metadata("scanner", this.scanner.id())
			.metadata("attempts", m.getScanAttempts()));
		this.events.publishEvent(new MediaQuarantined(m.getId(), m.getOwnerId(), m.getSchoolId(), m.getPurpose(), reason));
		this.meters.counter("school.media.quarantined", "reason", reason).increment();
		log.warn("Media {} quarantined ({})", m.getId(), reason);
	}

	private void count(String result) {
		this.meters.counter("school.media.scan", "result", result).increment();
	}

}
