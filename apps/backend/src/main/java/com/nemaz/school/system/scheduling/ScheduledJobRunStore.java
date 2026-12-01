package com.nemaz.school.system.scheduling;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.nemaz.school.system.ScheduledJobs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code scheduled_job_runs}: one row per job name, written in its own short transaction so that neither a job's transaction
 * nor a failure here affects the other. Recording errors are logged (class name only) and swallowed: a job never fails
 * because its bookkeeping did.
 */
@Component
class ScheduledJobRunStore implements ScheduledJobs {

	private static final Logger log = LoggerFactory.getLogger(ScheduledJobRunStore.class);

	static final int MAX_ERROR_CLASS = 200;

	private final JdbcTemplate jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final ScheduledJobRegistry registry;

	ScheduledJobRunStore(JdbcTemplate jdbc, PlatformTransactionManager transactions, Clock clock,
			ScheduledJobRegistry registry) {
		this.jdbc = jdbc;
		this.tx = new TransactionTemplate(transactions);
		this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
		this.registry = registry;
	}

	void started(String name) {
		Timestamp at = Timestamp.from(this.clock.instant());
		write(() -> this.jdbc.update("""
				insert into scheduled_job_runs (name, last_started_at) values (?, ?)
				on conflict (name) do update set last_started_at = excluded.last_started_at""", name, at));
	}

	void finished(String name, Throwable failure, long durationMs) {
		boolean success = failure == null;
		String errorClass = success ? null : truncate(failure.getClass().getName());
		Timestamp at = Timestamp.from(this.clock.instant());
		write(() -> this.jdbc.update("""
				insert into scheduled_job_runs (name, last_started_at, last_finished_at, last_outcome, last_error_class,
				                                last_duration_ms, runs_total, failures_total)
				values (?, ?, ?, ?, ?, ?, 1, ?)
				on conflict (name) do update set last_finished_at = excluded.last_finished_at,
				  last_outcome = excluded.last_outcome, last_error_class = excluded.last_error_class,
				  last_duration_ms = excluded.last_duration_ms, runs_total = scheduled_job_runs.runs_total + 1,
				  failures_total = scheduled_job_runs.failures_total + excluded.failures_total""", name, at, at,
				success ? "SUCCESS" : "FAILURE", errorClass, Math.max(0, durationMs), success ? 0 : 1));
	}

	@Override
	public List<JobRun> all() {
		Map<String, JobRun> recorded = new LinkedHashMap<>();
		this.jdbc.query("""
				select name, last_started_at, last_finished_at, last_outcome, last_error_class, last_duration_ms, runs_total,
				       failures_total
				from scheduled_job_runs""", (rs) -> {
			Instant started = instant(rs.getTimestamp("last_started_at"));
			Instant finished = instant(rs.getTimestamp("last_finished_at"));
			long duration = rs.getLong("last_duration_ms");
			Long lastDuration = rs.wasNull() ? null : duration;
			recorded.put(rs.getString("name"),
					new JobRun(rs.getString("name"), started, finished, rs.getString("last_outcome"),
							rs.getString("last_error_class"), lastDuration, rs.getLong("runs_total"),
							rs.getLong("failures_total"), started != null && (finished == null || finished.isBefore(started))));
		});
		TreeSet<String> names = new TreeSet<>(this.registry.names());
		names.addAll(recorded.keySet());
		List<JobRun> result = new ArrayList<>();
		for (String name : names) {
			result.add(recorded.getOrDefault(name, new JobRun(name, null, null, null, null, null, 0, 0, false)));
		}
		return result;
	}

	private void write(Runnable statement) {
		try {
			this.tx.executeWithoutResult((status) -> statement.run());
		}
		catch (DataAccessException | TransactionException ex) {
			log.warn("Could not record a scheduled job run: {}", ex.getClass().getName());
		}
	}

	private static String truncate(String value) {
		return (value.length() <= MAX_ERROR_CLASS) ? value : value.substring(0, MAX_ERROR_CLASS);
	}

	private static Instant instant(Timestamp value) {
		return (value != null) ? value.toInstant() : null;
	}

}
