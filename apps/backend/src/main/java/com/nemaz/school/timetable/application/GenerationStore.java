package com.nemaz.school.timetable.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.GeneratorModels.ExistingLessons;
import com.nemaz.school.timetable.application.GeneratorModels.JobStatus;
import com.nemaz.school.timetable.application.GeneratorModels.PenaltyView;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The SQL of {@code timetable_generation_jobs}: every state change is a compare-and-set on the status, so a repeated event or a stale worker does no harm. */
@Component
class GenerationStore {

	/** The options of a run, as stored. */
	record StoredOptions(ExistingLessons existing, int timeLimitSeconds, long seed, List<Integer> weekdays) {
	}

	/** One group of lessons that could not be placed: ids and numbers only (names are looked up when the job is read). */
	record StoredUnplaced(UUID classId, UUID subjectId, UUID teacherId, int lessons, String reason, int a, int b) {
	}

	/** The result of a run, as stored. */
	record StoredSummary(int requiredLessons, int keptLessons, int placedLessons, int unplacedLessons, int splitDoubles,
			int lessonsWithoutTeacher, int skippedRequirements, PenaltyView penalty, long initialPenalty, long elapsedMillis,
			boolean timeLimitReached, long seed, List<StoredUnplaced> unplaced) {
	}

	record Job(UUID id, UUID schoolId, UUID versionId, JobStatus status, StoredOptions options, String phase, int progress,
			boolean cancelRequested, StoredSummary summary, String failureCode, UUID requestedBy, Instant queuedAt, Instant startedAt,
			Instant finishedAt) {
	}

	private static final String SELECT = """
			select id, school_id, timetable_version_id, status, options::text as options, phase, progress, cancel_requested,
			       summary::text as summary, failure_code, requested_by, queued_at, started_at, finished_at
			from timetable_generation_jobs""";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	GenerationStore(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	void insert(UUID id, UUID schoolId, UUID versionId, StoredOptions options, UUID requestedBy) {
		this.jdbc.sql("""
				insert into timetable_generation_jobs (id, school_id, timetable_version_id, status, options, requested_by)
				values (:id, :school, :version, 'QUEUED', cast(:options as jsonb), :by)""")
			.param("id", id)
			.param("school", schoolId)
			.param("version", versionId)
			.param("options", this.json.writeValueAsString(options))
			.param("by", requestedBy)
			.update();
	}

	Optional<Job> find(UUID jobId) {
		return this.jdbc.sql(SELECT + " where id = :id").param("id", jobId).query(this::row).optional();
	}

	Optional<Job> find(UUID schoolId, UUID jobId) {
		return this.jdbc.sql(SELECT + " where id = :id and school_id = :school").param("id", jobId).param("school", schoolId).query(this::row).optional();
	}

	List<Job> forVersion(UUID schoolId, UUID versionId, int limit) {
		return this.jdbc.sql(SELECT + " where school_id = :school and timetable_version_id = :version order by queued_at desc, id desc limit :limit")
			.param("school", schoolId)
			.param("version", versionId)
			.param("limit", limit)
			.query(this::row)
			.list();
	}

	/** QUEUED to RUNNING; false when somebody else took it or it was cancelled. */
	boolean claim(UUID jobId, Duration lease) {
		return this.jdbc.sql("""
				update timetable_generation_jobs set status = 'RUNNING', started_at = now(), phase = 'load', progress = 0,
				       lease_until = now() + make_interval(secs => :lease), updated_at = now(), version = version + 1
				where id = :id and status = 'QUEUED' and not cancel_requested""")
			.param("id", jobId)
			.param("lease", lease.toSeconds())
			.update() == 1;
	}

	/** Records the progress of a RUNNING job and renews its lease; answers whether a cancel was requested. */
	boolean progress(UUID jobId, String phase, int percent, Duration lease) {
		return this.jdbc.sql("""
				update timetable_generation_jobs set phase = :phase, progress = :percent, lease_until = now() + make_interval(secs => :lease),
				       updated_at = now(), version = version + 1
				where id = :id and status = 'RUNNING' returning cancel_requested""")
			.param("id", jobId)
			.param("phase", phase)
			.param("percent", Math.max(0, Math.min(100, percent)))
			.param("lease", lease.toSeconds())
			.query(Boolean.class)
			.optional()
			.orElse(true);
	}

	boolean complete(UUID jobId, StoredSummary summary) {
		return this.jdbc.sql("""
				update timetable_generation_jobs set status = 'COMPLETED', phase = null, progress = 100, summary = cast(:summary as jsonb),
				       lease_until = null, finished_at = now(), updated_at = now(), version = version + 1
				where id = :id and status = 'RUNNING'""")
			.param("id", jobId)
			.param("summary", this.json.writeValueAsString(summary))
			.update() == 1;
	}

	boolean fail(UUID jobId, String code) {
		return this.jdbc.sql("""
				update timetable_generation_jobs set status = 'FAILED', phase = null, failure_code = :code, lease_until = null,
				       finished_at = now(), updated_at = now(), version = version + 1
				where id = :id and status in ('QUEUED', 'RUNNING')""")
			.param("id", jobId)
			.param("code", code)
			.update() == 1;
	}

	boolean cancelled(UUID jobId) {
		return this.jdbc.sql("""
				update timetable_generation_jobs set status = 'CANCELLED', phase = null, lease_until = null, finished_at = now(),
				       updated_at = now(), version = version + 1
				where id = :id and status in ('QUEUED', 'RUNNING')""")
			.param("id", jobId)
			.update() == 1;
	}

	/** Marks a cancel request on a QUEUED or RUNNING job; false when it already ended. */
	boolean requestCancel(UUID jobId) {
		return this.jdbc.sql("""
				update timetable_generation_jobs set cancel_requested = true, updated_at = now(), version = version + 1
				where id = :id and status in ('QUEUED', 'RUNNING')""")
			.param("id", jobId)
			.update() == 1;
	}

	/** RUNNING jobs whose worker's lease passed. */
	List<UUID> lostWorkers() {
		return this.jdbc.sql("select id from timetable_generation_jobs where status = 'RUNNING' and lease_until < now() order by id")
			.query(UUID.class)
			.list();
	}

	/** QUEUED jobs older than the given age (their event never ran); the database's clock decides, like the leases. */
	List<UUID[]> staleQueued(Duration age) {
		return this.jdbc.sql("""
				select id, school_id from timetable_generation_jobs
				where status = 'QUEUED' and queued_at < now() - make_interval(secs => :age) order by queued_at""")
			.param("age", age.toSeconds())
			.query((rs, i) -> new UUID[] { Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id") })
			.list();
	}

	private Job row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		String summary = rs.getString("summary");
		java.sql.Timestamp started = rs.getTimestamp("started_at");
		java.sql.Timestamp finished = rs.getTimestamp("finished_at");
		return new Job(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "timetable_version_id"),
				JobStatus.valueOf(rs.getString("status")), this.json.readValue(rs.getString("options"), StoredOptions.class), rs.getString("phase"),
				rs.getInt("progress"), rs.getBoolean("cancel_requested"),
				(summary != null) ? this.json.readValue(summary, StoredSummary.class) : null, rs.getString("failure_code"),
				Rows.uuid(rs, "requested_by"), rs.getTimestamp("queued_at").toInstant(), (started != null) ? started.toInstant() : null,
				(finished != null) ? finished.toInstant() : null);
	}

}
