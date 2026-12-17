package com.nemaz.school.reports.application;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.reports.ReportRequest;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.application.ReportJobModels.Job;
import com.nemaz.school.reports.application.ReportJobModels.Status;
import com.nemaz.school.reports.application.ReportJobStore.Beat;
import com.nemaz.school.tenancy.TenantDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs one report job (U-34), following the roster import's pattern: take the lease first (a redelivered event, a second instance
 * or a sweeper that republished a job finds it taken and does nothing), write the file in a temporary file with a heartbeat that
 * renews the lease and reads the person's cancellation, store it through the media module and complete the job in one transaction
 * that only the lease owner can finish. Everything the job does it does <b>as its requester with their rights of this moment</b>:
 * the account must still be active and the report's own {@code requireAccess} must still pass, else the job fails
 * {@code report.access_lost} and nothing is written.
 * <p>
 * Nothing of the report (a row, a parameter value, an exception's message) reaches a log, an audit row, an event or a
 * notification: a failure is a stable code, the log line has the job id and the exception class.
 */
@Component
public class ReportJobWorker {

	private static final Logger log = LoggerFactory.getLogger(ReportJobWorker.class);

	private static final String CSV = "text/csv";

	private final ReportJobStore store;

	private final ReportSources sources;

	private final RoleAssignments roles;

	private final MediaService media;

	private final NotificationService notifications;

	private final TenantDirectory directory;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	private final ReportProperties properties;

	private final Clock clock;

	private final TransactionTemplate snapshot;

	private final TransactionTemplate own;

	private final TransactionTemplate each;

	ReportJobWorker(ReportJobStore store, ReportSources sources, RoleAssignments roles, MediaService media,
			NotificationService notifications, TenantDirectory directory, AuditLog audit, JdbcClient jdbc, ReportProperties properties,
			Clock clock, PlatformTransactionManager transactions) {
		this.store = store;
		this.sources = sources;
		this.roles = roles;
		this.media = media;
		this.notifications = notifications;
		this.directory = directory;
		this.audit = audit;
		this.jdbc = jdbc;
		this.properties = properties;
		this.clock = clock;
		// one consistent view for every page of a report, however long it takes
		this.snapshot = new TransactionTemplate(transactions);
		this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.own = new TransactionTemplate(transactions);
		// heartbeats and the failure write are their own short transactions, whatever the report's transaction holds
		this.each = new TransactionTemplate(transactions);
		this.each.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/** Takes the job if it is waiting (or its worker is gone) and runs it to its end. Never throws. */
	public void run(UUID jobId) {
		Job job = this.store.find(jobId).orElse(null);
		if (job == null || (job.status() != Status.QUEUED && job.status() != Status.RUNNING)) {
			return;
		}
		String owner = UUID.randomUUID().toString();
		if (!this.store.claim(jobId, owner, this.properties.leaseDuration(), this.properties.maxAttempts())) {
			return;
		}
		Path temp = null;
		try {
			ReportSource source = this.sources.find(job.type()).orElseThrow(() -> ApiException.badRequest("report.type_unknown"));
			CurrentUser user = requester(job);
			try {
				source.requireAccess(user, job.schoolId(), job.parameters());
			}
			catch (ApiException | AccessDeniedException ex) {
				throw ApiException.forbidden("report.access_lost");
			}
			temp = Files.createTempFile("report-job-", ".csv");
			long rows = write(job, owner, source, user, temp);
			finish(job, owner, source, temp, rows);
		}
		catch (JobWriter.Cancelled ex) {
			if (this.each.execute((s) -> this.store.cancelled(jobId, owner))) {
				audit(job, "report.job.cancelled", null);
			}
		}
		catch (JobWriter.LeaseLost ex) {
			log.info("Report job {} was taken over by another worker", jobId);
		}
		catch (ApiException ex) {
			fail(job, owner, ex.code());
		}
		catch (Exception ex) {
			// never the message: a database error can quote a value
			log.error("Report job {} failed ({})", jobId, ex.getClass().getName());
			fail(job, owner, "report.failed");
		}
		finally {
			deleteQuietly(temp);
		}
	}

	/** The requester as the checks of the report know them, read now: grants of this moment, and only an ACTIVE account. */
	private CurrentUser requester(Job job) {
		String status = this.jdbc.sql("select status from users where id = :id").param("id", job.requestedBy()).query(String.class).optional()
			.orElse("");
		if (!"ACTIVE".equals(status)) {
			throw ApiException.forbidden("report.access_lost");
		}
		return new CurrentUser(job.requestedBy(), null, Locale.forLanguageTag(job.locale()), this.roles.activeGrants(job.requestedBy()));
	}

	private long write(Job job, String owner, ReportSource source, CurrentUser user, Path temp) {
		AtomicReference<Long> expected = new AtomicReference<>();
		Locale locale = Locale.forLanguageTag(job.locale());
		Locale before = LocaleContextHolder.getLocale();
		LocaleContextHolder.setLocale(locale);
		try {
			return this.snapshot.execute((status) -> {
				try (OutputStream out = Files.newOutputStream(temp); JobWriter writer = new JobWriter(out, this.properties.maxRows(),
						(rows) -> beat(job.id(), owner, rows, expected.get()))) {
					source.generate(new ReportRequest(job.id(), job.schoolId(), user, locale, job.parameters(), expected::set), writer);
					beat(job.id(), owner, writer.rows(), expected.get());
					return writer.rows();
				}
				catch (IOException ex) {
					throw new java.io.UncheckedIOException(ex);
				}
			});
		}
		finally {
			LocaleContextHolder.setLocale(before);
		}
	}

	private void beat(UUID jobId, String owner, long rows, Long total) {
		Beat answer = this.each.execute((s) -> this.store.heartbeat(jobId, owner, this.properties.leaseDuration(), rows, total));
		if (answer == Beat.CANCEL) {
			throw new JobWriter.Cancelled();
		}
		if (answer == Beat.LOST) {
			throw new JobWriter.LeaseLost();
		}
	}

	private void finish(Job job, String owner, ReportSource source, Path temp, long rows) throws IOException {
		Instant expiresAt = this.clock.instant().plus(this.properties.retention());
		long size = Files.size(temp);
		boolean done = Boolean.TRUE.equals(this.own.execute((status) -> {
			MediaContext context = (job.scope() == ReportScope.SCHOOL) ? MediaContext.school(job.schoolId())
					: MediaContext.user(job.requestedBy());
			UUID mediaId = this.media.storeGeneratedFile(new MediaService.GeneratedFile(MediaPurpose.REPORT_EXPORT, context,
					job.requestedBy(), source.fileName(job.parameters()), CSV, temp));
			if (!this.store.complete(job.id(), owner, mediaId, source.fileName(job.parameters()), size, rows, expiresAt)) {
				// cancelled or taken over meanwhile: the file written in this transaction is removed with it
				status.setRollbackOnly();
				return false;
			}
			audit(job, "report.job.completed", rows);
			notifyOwner(job, "REPORT_READY");
			return true;
		}));
		if (!done) {
			Job now = this.store.find(job.id()).orElse(null);
			if (now != null && now.cancelRequested()) {
				this.each.execute((s) -> this.store.cancelled(job.id(), owner));
				audit(job, "report.job.cancelled", null);
			}
		}
	}

	private void fail(Job job, String owner, String code) {
		boolean failed = Boolean.TRUE.equals(this.each.execute((status) -> {
			if (!this.store.fail(job.id(), owner, code)) {
				return false;
			}
			audit(job, "report.job.failed", code);
			notifyOwner(job, "REPORT_FAILED");
			return true;
		}));
		if (!failed) {
			log.info("Report job {} had already ended when it failed", job.id());
		}
	}

	private void audit(Job job, String action, Object detail) {
		AuditEntry entry = AuditEntry.of(action, "report.job.failed".equals(action) ? AuditOutcome.FAILURE : AuditOutcome.SUCCESS)
			.actor(job.requestedBy())
			.target("report_job", job.id())
			.school(job.schoolId())
			.metadata("type", job.type());
		if (detail instanceof Long rows) {
			entry = entry.metadata("rows", rows);
		}
		else if (detail instanceof String code) {
			entry = entry.metadata("code", code);
		}
		this.audit.record(entry);
	}

	/** Generic text, no figure and no name; the page to open is the person's Downloads. */
	private void notifyOwner(Job job, String type) {
		if (this.notifications.alreadyNotified(job.requestedBy(), type, "report_job", job.id())) {
			return;
		}
		NotificationRequest.Builder builder = NotificationRequest.to(type, job.requestedBy()).source("report_job", job.id());
		if (job.scope() == ReportScope.SCHOOL) {
			builder.school(job.schoolId());
			this.directory.school(job.schoolId()).ifPresent((school) -> builder.path("/s/" + school.slug() + "/downloads"));
		}
		else {
			builder.path("/platform/downloads");
		}
		this.notifications.notify(builder.build());
	}

	private static void deleteQuietly(Path file) {
		if (file != null) {
			try {
				Files.deleteIfExists(file);
			}
			catch (IOException ex) {
				log.warn("Could not delete a temporary report file");
			}
		}
	}

}
