package com.nemaz.school.reports.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.reports.ReportJobQueued;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.application.ReportJobModels.Job;
import com.nemaz.school.reports.application.ReportJobModels.ParamView;
import com.nemaz.school.reports.application.ReportJobModels.ReportJobView;
import com.nemaz.school.reports.application.ReportJobModels.ReportTypeView;
import com.nemaz.school.reports.application.ReportJobModels.StartReportRequest;
import com.nemaz.school.reports.application.ReportJobModels.Status;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Asking for, watching, cancelling and removing background reports (U-34). Every job is its requester's alone: another person's job
 * does not exist (404), even for an administrator of the same school. Starting one repeats the synchronous endpoint's checks through
 * the report's {@link ReportSource}, takes a rate limit that fails closed, allows one active job per person and report type, and
 * queues it; the worker is {@link ReportJobWorker}.
 */
@Service
@Transactional(readOnly = true)
public class ReportJobService {

	private static final Duration START_WINDOW = Duration.ofHours(1);

	private final ReportJobStore store;

	private final ReportSources sources;

	private final SchoolGate gate;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final MediaService media;

	private final MessageSource messages;

	private final ReportProperties properties;

	private final Clock clock;

	private final TransactionTemplate write;

	ReportJobService(ReportJobStore store, ReportSources sources, SchoolGate gate, RateLimiter limiter, AuditLog audit,
			ApplicationEventPublisher events, MediaService media, MessageSource messages, ReportProperties properties, Clock clock,
			PlatformTransactionManager transactions) {
		this.write = new TransactionTemplate(transactions);
		this.store = store;
		this.sources = sources;
		this.gate = gate;
		this.limiter = limiter;
		this.audit = audit;
		this.events = events;
		this.media = media;
		this.messages = messages;
		this.properties = properties;
		this.clock = clock;
	}

	// --- the types -----------------------------------------------------------------------

	/**
	 * The reports of the school the caller may run (what the synchronous endpoints would let them export). 404 outside the school.
	 * Not transactional: a report's access check throws for a person without the permission (and the owner's transactional bean marks
	 * the transaction it joined as rollback-only even when the exception is caught here), so each check gets its own transaction.
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public List<ReportTypeView> types(CurrentUser user, UUID schoolId) {
		requireVisible(user, schoolId);
		return this.sources.all()
			.stream()
			.filter((s) -> s.scope() == ReportScope.SCHOOL && s.mayAccess(user, schoolId, Map.of()))
			.map(ReportJobService::typeView)
			.toList();
	}

	/** The platform reports the caller may run (not transactional, see {@link #types}). */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public List<ReportTypeView> platformTypes(CurrentUser user) {
		return this.sources.all()
			.stream()
			.filter((s) -> s.scope() == ReportScope.PLATFORM && s.mayAccess(user, null, Map.of()))
			.map(ReportJobService::typeView)
			.toList();
	}

	private static ReportTypeView typeView(ReportSource source) {
		return new ReportTypeView(source.type(), source.scope(),
				source.parameters().stream().map((p) -> new ParamView(p.name(), p.kind(), p.required())).toList());
	}

	// --- starting --------------------------------------------------------------------------

	/**
	 * Not transactional: the checks of a report throw for a person without the permission (see {@link #types}); only the insert, the
	 * audit row and the event are one transaction.
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public ReportJobView start(CurrentUser user, UUID schoolId, StartReportRequest request) {
		ReportScope scope = (schoolId != null) ? ReportScope.SCHOOL : ReportScope.PLATFORM;
		if (schoolId != null) {
			requireVisible(user, schoolId);
		}
		ReportSource source = this.sources.find(request.type()).filter((s) -> s.scope() == scope)
			.orElseThrow(() -> ApiException.badRequest("report.type_unknown"));
		Map<String, String> given = ReportParameters.check(source, request.parameters());
		// the same checks, in the same order, as the synchronous endpoint (404 outside the school, 403 without the permission, 403 feature off)
		source.requireAccess(user, schoolId, given);
		Map<String, String> normalized = source.normalize(user, schoolId, given);
		ReportParameters.requireComplete(source, normalized);
		this.limiter.consume("report-job-start", user.userId().toString(), this.properties.startsPerHour(), START_WINDOW,
				"report.rate_limited", RateLimiter.FailureMode.CLOSED);
		String language = language();
		UUID id;
		try {
			id = this.write.execute((status) -> {
				UUID created = this.store.insert(scope, schoolId, user.userId(), source.type(), normalized, language);
				this.audit.record(AuditEntry.of("report.job.requested", AuditOutcome.SUCCESS)
					.target("report_job", created)
					.school(schoolId)
					.metadata("type", source.type())
					.metadata("scope", scope.name()));
				this.events.publishEvent(new ReportJobQueued(created));
				return created;
			});
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("report.already_running");
		}
		return view(this.store.find(id).orElseThrow());
	}

	/**
	 * 404 unless the school is visible to the person: a member or a reader of it ({@code school.read}), or somebody whom one of the
	 * reports lets in (a finance role holds the fee report permission without {@code school.read}), exactly as the synchronous exports
	 * decide. Run outside a transaction.
	 */
	private void requireVisible(CurrentUser user, UUID schoolId) {
		try {
			this.gate.requireVisible(user, schoolId);
			return;
		}
		catch (ApiException notVisible) {
			if (this.sources.all().stream().anyMatch((s) -> s.scope() == ReportScope.SCHOOL && s.mayAccess(user, schoolId, Map.of()))) {
				return;
			}
			throw notVisible;
		}
	}

	private static String language() {
		return LocaleContextHolder.getLocale().toLanguageTag();
	}

	// --- reading ---------------------------------------------------------------------------

	/** The caller's own jobs of one school, newest first. 404 outside the school. Not transactional, see {@link #requireVisible}. */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public CursorPage<ReportJobView> list(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		requireVisible(user, schoolId);
		return page(user, schoolId, cursor, limit);
	}

	/** The caller's own platform report jobs, newest first. */
	public CursorPage<ReportJobView> listPlatform(CurrentUser user, String cursor, Integer limit) {
		return page(user, null, cursor, limit);
	}

	private CursorPage<ReportJobView> page(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		int size = Math.min(Cursors.clampLimit(limit), this.properties.maxListed());
		Instant afterCreated = null;
		UUID afterId = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				afterCreated = Instant.parse(parts.get(0));
				afterId = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<Job> jobs = this.store.list(user.userId(), schoolId, afterCreated, afterId, size + 1);
		return CursorPage.fromOverfetch(jobs, size, (j) -> Cursors.encode(j.createdAt().toString(), j.id().toString())).map(this::view);
	}

	public ReportJobView get(CurrentUser user, UUID id) {
		return view(owned(user, id));
	}

	private Job owned(CurrentUser user, UUID id) {
		return this.store.findOwned(id, user.userId()).orElseThrow(() -> ApiException.notFound("report.job_not_found"));
	}

	// --- cancelling and removing -----------------------------------------------------------

	/** A queued job is cancelled at once; a running one is told to stop (the worker ends it within seconds). 409 once it is over. */
	@Transactional
	public ReportJobView cancel(CurrentUser user, UUID id) {
		Job job = owned(user, id);
		boolean done = this.store.cancelQueued(id, user.userId()) || this.store.requestCancel(id, user.userId());
		if (!done) {
			throw ApiException.conflict("report.job_not_cancellable");
		}
		this.audit.record(AuditEntry.of("report.job.cancelled", AuditOutcome.SUCCESS)
			.target("report_job", id)
			.school(job.schoolId())
			.metadata("type", job.type()));
		return view(this.store.find(id).orElseThrow());
	}

	/**
	 * Removes a finished job: a ready file is deleted now (the job becomes EXPIRED), a failed, cancelled or expired job disappears
	 * from the list. 409 while it is queued or running (cancel it first).
	 */
	@Transactional
	public void remove(CurrentUser user, UUID id) {
		Job job = owned(user, id);
		switch (job.status()) {
			case COMPLETED -> expire(job.id());
			case FAILED, CANCELLED, EXPIRED -> this.store.deleteFinished(id, user.userId());
			default -> throw ApiException.conflict("report.job_active");
		}
		this.audit.record(AuditEntry.of("report.job.removed", AuditOutcome.SUCCESS)
			.target("report_job", id)
			.school(job.schoolId())
			.metadata("type", job.type()));
	}

	/** COMPLETED becomes EXPIRED and its file is discarded (the media module removes the object). */
	@Transactional
	public boolean expire(UUID id) {
		return this.store.expire(id).map((mediaId) -> {
			this.media.discard(mediaId);
			return true;
		}).orElse(false);
	}

	// --- shape -----------------------------------------------------------------------------

	ReportJobView view(Job job) {
		Locale locale = LocaleContextHolder.getLocale();
		Integer percent = null;
		if (job.status() == Status.COMPLETED) {
			percent = 100;
		}
		else if (job.rowsTotal() != null && job.rowsTotal() > 0) {
			percent = (int) Math.min(99, job.rowsWritten() * 100 / job.rowsTotal());
		}
		boolean ready = job.status() == Status.COMPLETED && job.expiresAt() != null && job.expiresAt().isAfter(this.clock.instant());
		String failure = null;
		if (job.failureCode() != null) {
			failure = this.messages.getMessage("error." + job.failureCode(), null,
					this.messages.getMessage("error.report.failed", null, locale), locale);
		}
		return new ReportJobView(job.id(), job.scope(), job.schoolId(), job.type(), job.status(), job.parameters(), job.rowsWritten(),
				job.rowsTotal(), percent, job.failureCode(), failure, job.cancelRequested() && job.status() == Status.RUNNING,
				job.createdAt(), job.startedAt(), job.finishedAt(), (job.status() == Status.COMPLETED) ? job.expiresAt() : null,
				ready ? job.resultMediaId() : null, ready ? job.fileName() : null, ready ? job.sizeBytes() : null);
	}

}
