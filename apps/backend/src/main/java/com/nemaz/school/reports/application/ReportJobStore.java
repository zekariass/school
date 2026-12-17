package com.nemaz.school.reports.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.application.ReportJobModels.Job;
import com.nemaz.school.reports.application.ReportJobModels.Status;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL of {@code report_jobs}. Every state change is a conditional update (on the status and, for the worker, the lease owner), so a
 * redelivered event, a second instance or a person's click at the wrong moment can never move a job twice.
 */
@Repository
class ReportJobStore {

	private static final TypeReference<Map<String, String>> STRINGS = new TypeReference<>() {
	};

	private static final String JOB = """
			select id, scope, school_id, requested_by, report_type, parameters::text as parameters, locale, status, rows_written, rows_total,
			       cancel_requested, attempts, result_media_id, file_name, size_bytes, failure_code, created_at, started_at, finished_at,
			       expires_at
			from report_jobs\s""";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final Clock clock;

	ReportJobStore(JdbcClient jdbc, JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.json = json;
		this.clock = clock;
	}

	private Job map(ResultSet rs, int i) throws SQLException {
		long total = rs.getLong("rows_total");
		Long rowsTotal = rs.wasNull() ? null : total;
		long size = rs.getLong("size_bytes");
		Long sizeBytes = rs.wasNull() ? null : size;
		return new Job(Rows.uuid(rs, "id"), ReportScope.valueOf(rs.getString("scope")), Rows.uuid(rs, "school_id"),
				Rows.uuid(rs, "requested_by"), rs.getString("report_type"),
				this.json.readValue(rs.getString("parameters"), STRINGS), rs.getString("locale"), Status.valueOf(rs.getString("status")),
				rs.getLong("rows_written"), rowsTotal, rs.getBoolean("cancel_requested"), rs.getInt("attempts"),
				Rows.uuid(rs, "result_media_id"), rs.getString("file_name"), sizeBytes, rs.getString("failure_code"),
				Rows.instant(rs, "created_at"), Rows.instant(rs, "started_at"), Rows.instant(rs, "finished_at"),
				Rows.instant(rs, "expires_at"));
	}

	private static Timestamp ts(Instant instant) {
		return (instant != null) ? Timestamp.from(instant) : null;
	}

	// --- reading -------------------------------------------------------------------------

	Optional<Job> find(UUID id) {
		return this.jdbc.sql(JOB + " where id = :id").param("id", id).query(this::map).optional();
	}

	/** The job when it belongs to {@code userId}; every other job does not exist for them. */
	Optional<Job> findOwned(UUID id, UUID userId) {
		return this.jdbc.sql(JOB + " where id = :id and requested_by = :u").param("id", id).param("u", userId).query(this::map).optional();
	}

	/** The job that holds this file (the media policy asks), whoever asks. */
	Optional<Job> findByMedia(UUID mediaId) {
		return this.jdbc.sql(JOB + " where result_media_id = :m").param("m", mediaId).query(this::map).optional();
	}

	/** The person's jobs of one school (or of the platform when {@code schoolId} is null), newest first, keyset on (created_at, id). */
	List<Job> list(UUID userId, UUID schoolId, Instant afterCreated, UUID afterId, int limit) {
		return this.jdbc.sql(JOB + """
				 where requested_by = :u and (cast(:s as uuid) is null and scope = 'PLATFORM' or school_id = :s)
				   and (cast(:at as timestamptz) is null or (created_at, id) < (cast(:at as timestamptz), cast(:aid as uuid)))
				 order by created_at desc, id desc limit :n""")
			.param("u", userId)
			.param("s", schoolId)
			.param("at", ts(afterCreated))
			.param("aid", afterId)
			.param("n", limit)
			.query(this::map)
			.list();
	}

	// --- creating and the person's own changes -------------------------------------------

	/** Inserts a QUEUED job; the unique index on (person, type) while active makes a second one a DuplicateKeyException. */
	UUID insert(ReportScope scope, UUID schoolId, UUID userId, String type, Map<String, String> parameters, String locale) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into report_jobs (id, scope, school_id, requested_by, report_type, parameters, locale, status, created_at, updated_at)
				values (:id, :scope, :s, :u, :type, cast(:params as jsonb), :locale, 'QUEUED', :now, :now)""")
			.param("id", id)
			.param("scope", scope.name())
			.param("s", schoolId)
			.param("u", userId)
			.param("type", type)
			.param("params", this.json.writeValueAsString(parameters))
			.param("locale", locale)
			.param("now", ts(this.clock.instant()))
			.update();
		return id;
	}

	/** QUEUED becomes CANCELLED at once; true when it did. */
	boolean cancelQueued(UUID id, UUID userId) {
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				update report_jobs set status = 'CANCELLED', finished_at = :now, updated_at = :now
				where id = :id and requested_by = :u and status = 'QUEUED'""")
			.param("id", id)
			.param("u", userId)
			.param("now", ts(now))
			.update() == 1;
	}

	/** Asks the worker of a RUNNING job to stop at its next check; true when the job was running. */
	boolean requestCancel(UUID id, UUID userId) {
		return this.jdbc.sql("""
				update report_jobs set cancel_requested = true, updated_at = :now
				where id = :id and requested_by = :u and status = 'RUNNING'""")
			.param("id", id)
			.param("u", userId)
			.param("now", ts(this.clock.instant()))
			.update() == 1;
	}

	/** Removes the row of a job that is over (failed, cancelled or expired); true when it was deleted. */
	boolean deleteFinished(UUID id, UUID userId) {
		return this.jdbc.sql("""
				delete from report_jobs where id = :id and requested_by = :u and status in ('FAILED', 'CANCELLED', 'EXPIRED')""")
			.param("id", id)
			.param("u", userId)
			.update() == 1;
	}

	// --- the worker ----------------------------------------------------------------------

	/**
	 * Takes the job for {@code owner}: it is QUEUED, or RUNNING with a lease that ran out (its worker is gone), and nobody asked to
	 * cancel it. Starts the count of its rows again.
	 */
	boolean claim(UUID id, String owner, Duration lease, int maxAttempts) {
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				update report_jobs set status = 'RUNNING', lease_owner = :owner, lease_until = :until, attempts = attempts + 1,
				       started_at = :now, rows_written = 0, rows_total = null, failure_code = null, updated_at = :now
				where id = :id and cancel_requested = false and attempts < :max
				  and (status = 'QUEUED' or (status = 'RUNNING' and lease_until < :now))""")
			.param("id", id)
			.param("owner", owner)
			.param("until", ts(now.plus(lease)))
			.param("now", ts(now))
			.param("max", maxAttempts)
			.update() == 1;
	}

	/** What a worker sees at a heartbeat. */
	enum Beat {

		/** The lease is renewed and nobody asked to stop. */
		OK,
		/** The person asked to cancel. */
		CANCEL,
		/** Another worker took over, or the job was ended: stop and write nothing. */
		LOST

	}

	Beat heartbeat(UUID id, String owner, Duration lease, long rowsWritten, Long rowsTotal) {
		Instant now = this.clock.instant();
		List<Boolean> cancel = this.jdbc.sql("""
				update report_jobs set lease_until = :until, rows_written = :rows, rows_total = coalesce(:total, rows_total), updated_at = :now
				where id = :id and status = 'RUNNING' and lease_owner = :owner
				returning cancel_requested""")
			.param("id", id)
			.param("owner", owner)
			.param("until", ts(now.plus(lease)))
			.param("now", ts(now))
			.param("rows", rowsWritten)
			.param("total", rowsTotal)
			.query(Boolean.class)
			.list();
		if (cancel.isEmpty()) {
			return Beat.LOST;
		}
		return cancel.getFirst() ? Beat.CANCEL : Beat.OK;
	}

	/** RUNNING becomes COMPLETED with its file, only for the worker that still owns the lease and was not told to cancel. */
	boolean complete(UUID id, String owner, UUID mediaId, String fileName, long sizeBytes, long rows, Instant expiresAt) {
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				update report_jobs set status = 'COMPLETED', result_media_id = :media, file_name = :name, size_bytes = :size,
				       rows_written = :rows, rows_total = :rows, finished_at = :now, expires_at = :expires, lease_owner = null,
				       lease_until = null, updated_at = :now
				where id = :id and status = 'RUNNING' and lease_owner = :owner and cancel_requested = false""")
			.param("id", id)
			.param("owner", owner)
			.param("media", mediaId)
			.param("name", fileName)
			.param("size", sizeBytes)
			.param("rows", rows)
			.param("now", ts(now))
			.param("expires", ts(expiresAt))
			.update() == 1;
	}

	/** RUNNING becomes FAILED with a stable code; owner null is the sweeper ending a job whose worker is gone. */
	boolean fail(UUID id, String owner, String code) {
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				update report_jobs set status = 'FAILED', failure_code = :code, finished_at = :now, lease_owner = null, lease_until = null,
				       updated_at = :now
				where id = :id and status in ('QUEUED', 'RUNNING') and (cast(:owner as text) is null or lease_owner = :owner)""")
			.param("id", id)
			.param("owner", owner)
			.param("code", code)
			.param("now", ts(now))
			.update() == 1;
	}

	/** The worker saw the cancellation: RUNNING becomes CANCELLED. */
	boolean cancelled(UUID id, String owner) {
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				update report_jobs set status = 'CANCELLED', finished_at = :now, lease_owner = null, lease_until = null, updated_at = :now
				where id = :id and status = 'RUNNING' and (cast(:owner as text) is null or lease_owner = :owner)""")
			.param("id", id)
			.param("owner", owner)
			.param("now", ts(now))
			.update() == 1;
	}

	// --- housekeeping --------------------------------------------------------------------

	/** Queued jobs untouched for {@code idle}, and running ones whose lease ran out: their event is published again. */
	List<UUID> stuck(Duration idle, int limit) {
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				select id from report_jobs
				where (status = 'QUEUED' and updated_at < :idle) or (status = 'RUNNING' and lease_until < :now)
				order by created_at, id limit :n""")
			.param("idle", ts(now.minus(idle)))
			.param("now", ts(now))
			.param("n", limit)
			.query(UUID.class)
			.list();
	}

	/** COMPLETED jobs whose file is due for deletion. */
	List<UUID> dueExpiry(int limit) {
		return this.jdbc.sql("select id from report_jobs where status = 'COMPLETED' and expires_at <= :now order by expires_at, id limit :n")
			.param("now", ts(this.clock.instant()))
			.param("n", limit)
			.query(UUID.class)
			.list();
	}

	/** The file left: COMPLETED becomes EXPIRED (the row stays for the list) and no longer points at the media row. */
	Optional<UUID> expire(UUID id) {
		Instant now = this.clock.instant();
		List<UUID> media = this.jdbc.sql("""
				with old as (select id, result_media_id from report_jobs where id = :id and status = 'COMPLETED' for update)
				update report_jobs j set status = 'EXPIRED', result_media_id = null, updated_at = :now
				from old where j.id = old.id
				returning old.result_media_id""")
			.param("id", id)
			.param("now", ts(now))
			.query((rs, i) -> Rows.uuid(rs, "result_media_id"))
			.list();
		return media.stream().findFirst();
	}

	/** The expired, failed and cancelled rows older than {@code before}: only counts and codes, kept for the list. */
	int purgeHistory(Instant before) {
		return this.jdbc.sql("""
				delete from report_jobs where status in ('FAILED', 'CANCELLED', 'EXPIRED') and finished_at < :before""")
			.param("before", ts(before))
			.update();
	}

	/** Every job of the person (governance export and erasure). */
	List<Job> ofUser(UUID userId) {
		return this.jdbc.sql(JOB + " where requested_by = :u order by created_at, id").param("u", userId).query(this::map).list();
	}

	/** The person's jobs, locked, for an erasure. */
	List<Job> ofUserForUpdate(UUID userId) {
		return this.jdbc.sql(JOB + " where requested_by = :u order by id for update").param("u", userId).query(this::map).list();
	}

	void delete(UUID id) {
		this.jdbc.sql("delete from report_jobs where id = :id").param("id", id).update();
	}

}
