package com.nemaz.school.reports.application;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.reports.ReportJobQueued;
import com.nemaz.school.reports.application.ReportJobModels.Job;
import com.nemaz.school.reports.application.ReportJobModels.Status;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Housekeeping of background reports.
 * <ul>
 * <li><b>Stuck jobs:</b> a queued job nobody picked up, or a running one whose lease ran out (its instance died), is queued again;
 * after {@code maxAttempts} workers it ends FAILED {@code report.worker_lost}, and a job somebody asked to cancel ends CANCELLED.
 * Workers take the lease first, so this is harmless when the worker is merely slow.</li>
 * <li><b>Expiry:</b> a file is deleted when its job's {@code expires_at} has passed (default 7 days after it was made); the job
 * becomes EXPIRED and keeps no content.</li>
 * <li><b>History:</b> the rows of finished jobs without a file are removed after {@code historyRetention}.</li>
 * </ul>
 */
@Component
public class ReportJobMaintenance {

	private static final Logger log = LoggerFactory.getLogger(ReportJobMaintenance.class);

	private static final int BATCH = 100;

	private final ReportJobStore store;

	private final ReportJobService service;

	private final ReportProperties properties;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	ReportJobMaintenance(ReportJobStore store, ReportJobService service, ReportProperties properties, AuditLog audit,
			ApplicationEventPublisher events, Clock clock) {
		this.store = store;
		this.service = service;
		this.properties = properties;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
	@SchedulerLock(name = "reports.resubmit-stuck", lockAtMostFor = "PT5M")
	@Transactional
	public Integer resubmitStuck() {
		List<UUID> stuck = this.store.stuck(this.properties.stuckAfter(), BATCH);
		for (UUID id : stuck) {
			Job job = this.store.find(id).orElse(null);
			if (job == null) {
				continue;
			}
			if (job.status() == Status.RUNNING && job.cancelRequested()) {
				if (this.store.cancelled(id, null)) {
					record(job, "report.job.cancelled", AuditOutcome.SUCCESS, null);
				}
			}
			else if (job.status() == Status.RUNNING && job.attempts() >= this.properties.maxAttempts()) {
				if (this.store.fail(id, null, "report.worker_lost")) {
					record(job, "report.job.failed", AuditOutcome.FAILURE, "report.worker_lost");
				}
			}
			else {
				this.events.publishEvent(new ReportJobQueued(id));
				log.warn("Queued report job {} again: its worker is gone or it was never started", id);
			}
		}
		return stuck.size();
	}

	/** Deletes the files whose time is up. Each job in its own transaction, so one bad file never holds the rest. */
	@Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT10M")
	@SchedulerLock(name = "reports.expire-files", lockAtMostFor = "PT30M")
	public Integer expireFiles() {
		int total = 0;
		List<UUID> due;
		do {
			due = this.store.dueExpiry(BATCH);
			int expired = 0;
			for (UUID id : due) {
				Job job = this.store.find(id).orElse(null);
				if (job != null && expire(job)) {
					expired++;
				}
			}
			total += expired;
			if (expired == 0) {
				break;
			}
		}
		while (due.size() == BATCH);
		if (total > 0) {
			log.info("Deleted the files of {} expired reports", total);
		}
		return total;
	}

	/** One file: the job becomes EXPIRED, the media module removes the object. */
	boolean expire(Job job) {
		boolean done = this.service.expire(job.id());
		if (done) {
			record(job, "report.job.expired", AuditOutcome.SUCCESS, null);
		}
		return done;
	}

	@Scheduled(cron = "0 50 3 * * *", zone = "UTC")
	@SchedulerLock(name = "reports.purge-history", lockAtMostFor = "PT30M")
	@Transactional
	public Integer purgeHistory() {
		return this.store.purgeHistory(this.clock.instant().minus(this.properties.historyRetention()));
	}

	private void record(Job job, String action, AuditOutcome outcome, String code) {
		AuditEntry entry = AuditEntry.of(action, outcome).actor(null).target("report_job", job.id()).school(job.schoolId())
			.metadata("type", job.type());
		this.audit.record((code != null) ? entry.metadata("code", code) : entry);
	}

}
