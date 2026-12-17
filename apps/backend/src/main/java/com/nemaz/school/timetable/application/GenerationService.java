package com.nemaz.school.timetable.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.timetable.TimetableGenerationRequested;
import com.nemaz.school.timetable.application.GenerationStore.Job;
import com.nemaz.school.timetable.application.GenerationStore.StoredOptions;
import com.nemaz.school.timetable.application.GenerationStore.StoredSummary;
import com.nemaz.school.timetable.application.GenerationStore.StoredUnplaced;
import com.nemaz.school.timetable.application.GeneratorModels.ExistingLessons;
import com.nemaz.school.timetable.application.GeneratorModels.GenerateRequest;
import com.nemaz.school.timetable.application.GeneratorModels.JobStatus;
import com.nemaz.school.timetable.application.GeneratorModels.JobView;
import com.nemaz.school.timetable.application.GeneratorModels.SummaryView;
import com.nemaz.school.timetable.application.GeneratorModels.UnplacedReason;
import com.nemaz.school.timetable.application.GeneratorModels.UnplacedView;
import com.nemaz.school.timetable.application.TimetableLookups.VersionRow;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starting, reading and cancelling runs of the timetable generator (M38). Callers authorize ({@code school.timetable.manage}, the
 * feature, and for a start the setting {@code timetable.generator.enabled}: see {@code TimetableAccess.requireGenerator}).
 *
 * <p>
 * A run is a row in {@code timetable_generation_jobs} plus the event {@link TimetableGenerationRequested}, published in the same
 * transaction; {@link GenerationRunner} does the work in the background. <b>One live job per school</b> (a unique index: a second
 * start is 409 {@code timetable.generator_running}). The generator only ever writes to a DRAFT version (409
 * {@code timetable.version_not_draft} otherwise); a published version is never touched, to change one copy it first.
 */
@Service
@Transactional
public class GenerationService {

	private static final int RECENT_JOBS = 10;

	private static final List<Integer> DEFAULT_WEEKDAYS = List.of(1, 2, 3, 4, 5);

	private final GenerationStore store;

	private final TimetableLookups lookups;

	private final GeneratorProperties properties;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final JdbcClient jdbc;

	GenerationService(GenerationStore store, TimetableLookups lookups, GeneratorProperties properties, RateLimiter limiter, AuditLog audit,
			ApplicationEventPublisher events, JdbcClient jdbc) {
		this.store = store;
		this.lookups = lookups;
		this.properties = properties;
		this.limiter = limiter;
		this.audit = audit;
		this.events = events;
		this.jdbc = jdbc;
	}

	public JobView start(CurrentUser user, UUID schoolId, UUID versionId, GenerateRequest r) {
		VersionRow version = this.lookups.draft(schoolId, versionId);
		this.limiter.consume("timetable-generate", user.userId().toString(), this.properties.startsPerHour(), Duration.ofHours(1),
				"timetable.generator_rate_limited", RateLimiter.FailureMode.CLOSED);
		ExistingLessons existing = (r != null && r.existing() != null) ? r.existing() : ExistingLessons.KEEP_LOCKED;
		long defaultSeconds = this.properties.defaultTimeLimit().toSeconds();
		int seconds = (r != null && r.timeLimitSeconds() != null) ? r.timeLimitSeconds() : (int) defaultSeconds;
		if (seconds < 1 || seconds > this.properties.maxTimeLimit().toSeconds()) {
			throw ApiException.badRequest("timetable.generator_options_invalid");
		}
		List<Integer> weekdays = (r != null && r.weekdays() != null && !r.weekdays().isEmpty())
				? r.weekdays().stream().distinct().sorted().toList() : DEFAULT_WEEKDAYS;
		long seed = (r != null && r.seed() != null) ? r.seed() : version.id().getMostSignificantBits() ^ version.id().getLeastSignificantBits();
		if (this.jdbc.sql("select exists (select 1 from timetable_generation_jobs where school_id = :s and status in ('QUEUED', 'RUNNING'))")
			.param("s", schoolId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.conflict("timetable.generator_running");
		}
		UUID id = Ids.newId();
		try {
			this.store.insert(id, schoolId, versionId, new StoredOptions(existing, seconds, seed, weekdays), user.userId());
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_timetable_generation_active")) {
				throw ApiException.conflict("timetable.generator_running");
			}
			throw ex;
		}
		this.audit.record(AuditEntry.of("timetable.generation.start", AuditOutcome.SUCCESS)
			.target("timetable_generation_job", id)
			.school(schoolId)
			.metadata("versionId", versionId.toString())
			.metadata("existing", existing.name())
			.metadata("timeLimitSeconds", seconds));
		this.events.publishEvent(new TimetableGenerationRequested(id, schoolId));
		return view(this.store.find(id).orElseThrow());
	}

	@Transactional(readOnly = true)
	public JobView get(UUID schoolId, UUID jobId) {
		return view(this.store.find(schoolId, jobId).orElseThrow(() -> ApiException.notFound("timetable.generation_job_not_found")));
	}

	/** The latest runs on a version, newest first (any status of the version: a published one keeps its history). */
	@Transactional(readOnly = true)
	public List<JobView> list(UUID schoolId, UUID versionId) {
		this.lookups.version(schoolId, versionId, false);
		return this.store.forVersion(schoolId, versionId, RECENT_JOBS).stream().map(this::view).toList();
	}

	/**
	 * Cancels a run. A queued job ends at once; a running one is asked to stop and does so at its next report (nothing is written in
	 * that case). 409 {@code timetable.generation_not_cancellable} once it has ended.
	 */
	public JobView cancel(UUID schoolId, UUID jobId) {
		Job job = this.store.find(schoolId, jobId).orElseThrow(() -> ApiException.notFound("timetable.generation_job_not_found"));
		if (job.status() == JobStatus.QUEUED && this.store.cancelled(jobId)) {
			this.audit.record(AuditEntry.of("timetable.generation.cancel", AuditOutcome.SUCCESS)
				.target("timetable_generation_job", jobId)
				.school(schoolId)
				.metadata("versionId", job.versionId().toString()));
		}
		else if (job.status() == JobStatus.RUNNING || job.status() == JobStatus.QUEUED) {
			if (!this.store.requestCancel(jobId)) {
				throw ApiException.conflict("timetable.generation_not_cancellable");
			}
		}
		else {
			throw ApiException.conflict("timetable.generation_not_cancellable");
		}
		return view(this.store.find(jobId).orElseThrow());
	}

	// --- views --------------------------------------------------------------------------------------

	private JobView view(Job job) {
		StoredOptions o = job.options();
		return new JobView(job.id(), job.versionId(), job.status(), o.existing(), o.timeLimitSeconds(), o.seed(), o.weekdays(), job.phase(),
				job.progress(), (job.summary() != null) ? summary(job.schoolId(), job.summary()) : null, job.failureCode(), job.cancelRequested(),
				job.requestedBy(), job.queuedAt(), job.startedAt(), job.finishedAt());
	}

	/** Names are looked up when read (a renamed class shows its new name); the stored result holds ids. */
	private SummaryView summary(UUID schoolId, StoredSummary s) {
		Map<UUID, String> classes = names("select id, name from classes where school_id = :s and id in (:ids)", schoolId,
				s.unplaced().stream().map(StoredUnplaced::classId).collect(Collectors.toSet()));
		Map<UUID, String> subjects = names("select id, name from subjects where school_id = :s and id in (:ids)", schoolId,
				s.unplaced().stream().map(StoredUnplaced::subjectId).collect(Collectors.toSet()));
		Map<UUID, String> teachers = names("""
				select distinct u.id, u.display_name as name from users u join school_staff st on st.user_id = u.id and st.school_id = :s
				where u.id in (:ids)""", schoolId,
				s.unplaced().stream().map(StoredUnplaced::teacherId).filter((t) -> t != null).collect(Collectors.toSet()));
		List<UnplacedView> unplaced = new ArrayList<>();
		for (StoredUnplaced u : s.unplaced()) {
			unplaced.add(new UnplacedView(u.classId(), classes.get(u.classId()), u.subjectId(), subjects.get(u.subjectId()), u.teacherId(),
					(u.teacherId() != null) ? teachers.get(u.teacherId()) : null, u.lessons(), UnplacedReason.valueOf(u.reason()), u.a(), u.b()));
		}
		return new SummaryView(s.requiredLessons(), s.keptLessons(), s.placedLessons(), s.unplacedLessons(), s.splitDoubles(),
				s.lessonsWithoutTeacher(), s.skippedRequirements(), s.penalty(), s.initialPenalty(), s.elapsedMillis(), s.timeLimitReached(),
				s.seed(), unplaced);
	}

	private Map<UUID, String> names(String sql, UUID schoolId, Set<UUID> ids) {
		Map<UUID, String> out = new HashMap<>();
		if (ids.isEmpty()) {
			return out;
		}
		this.jdbc.sql(sql).param("s", schoolId).param("ids", ids).query((rs) -> {
			out.put(Rows.uuid(rs, "id"), rs.getString("name"));
		});
		return out;
	}

}
