package com.nemaz.school.platformadmin.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.nemaz.school.media.StorageHealth;
import com.nemaz.school.system.ScheduledJobs;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The platform health overview (M13d, docs/Safeguarding_Rules.md S7.5): counts and statuses only, never a person, an id, a
 * host or an error message. Readiness is UP or DOWN per dependency; scheduled jobs come from {@link ScheduledJobs} (the
 * exception CLASS of a failure, never its message); the outbox, failed deliveries and failed imports are counts.
 */
@Service
public class PlatformHealthService {

	private static final Logger log = LoggerFactory.getLogger(PlatformHealthService.class);

	static final List<String> CHANNELS = List.of("PUSH", "EMAIL", "SMS", "VOICE");

	private final JdbcClient jdbc;

	private final StringRedisTemplate redis;

	private final StorageHealth storage;

	private final ScheduledJobs jobs;

	private final Clock clock;

	PlatformHealthService(JdbcClient jdbc, StringRedisTemplate redis, StorageHealth storage, ScheduledJobs jobs, Clock clock) {
		this.jdbc = jdbc;
		this.redis = redis;
		this.storage = storage;
		this.jobs = jobs;
		this.clock = clock;
	}

	@Schema(name = "PlatformHealthOverview", description = "Statuses and counts only: no personal data, no ids, no hosts")
	public record HealthOverview(@NotNull Instant generatedAt, @NotNull Readiness readiness, @NotNull List<JobStatus> jobs,
			@NotNull EventPublications eventPublications, @NotNull List<DeliveryFailures> failedDeliveries,
			@NotNull ImportFailures imports) {
	}

	@Schema(name = "PlatformReadiness")
	public record Readiness(@NotNull @Schema(allowableValues = { "UP", "DOWN" }) String database,
			@NotNull @Schema(allowableValues = { "UP", "DOWN" }) String redis,
			@NotNull @Schema(allowableValues = { "UP", "DOWN" }) String objectStorage) {
	}

	@Schema(name = "PlatformJobStatus", description = "The last recorded run of one scheduled job; lastErrorClass is an exception class name, never a message")
	public record JobStatus(@NotNull String name, Instant lastStartedAt, Instant lastFinishedAt,
			@Schema(allowableValues = { "SUCCESS", "FAILURE" }) String lastOutcome, String lastErrorClass, Long lastDurationMs,
			@NotNull long runsTotal, @NotNull long failuresTotal, @NotNull boolean running) {
	}

	@Schema(name = "PlatformEventPublications", description = "Domain events whose listener has not completed (the transactional outbox)")
	public record EventPublications(@NotNull long incomplete, Instant oldestIncompleteAt) {
	}

	@Schema(name = "PlatformDeliveryFailures", description = "Notification deliveries that failed, by channel")
	public record DeliveryFailures(@NotNull @Schema(allowableValues = { "PUSH", "EMAIL", "SMS", "VOICE" }) String channel,
			@NotNull long last24Hours, @NotNull long last7Days) {
	}

	@Schema(name = "PlatformImportFailures")
	public record ImportFailures(@NotNull long failedLast7Days) {
	}

	public HealthOverview overview() {
		Instant now = this.clock.instant();
		Readiness readiness = new Readiness(status(this::databaseUp), status(this::redisUp), status(this.storage::reachable));
		List<JobStatus> jobs = this.jobs.all()
			.stream()
			.map((j) -> new JobStatus(j.name(), j.lastStartedAt(), j.lastFinishedAt(), j.lastOutcome(), j.lastErrorClass(),
					j.lastDurationMs(), j.runsTotal(), j.failuresTotal(), j.running()))
			.toList();
		EventPublications events = this.jdbc
			.sql("select count(*) as n, min(publication_date) as oldest from event_publication where completion_date is null")
			.query((rs, i) -> new EventPublications(rs.getLong("n"),
					(rs.getTimestamp("oldest") != null) ? rs.getTimestamp("oldest").toInstant() : null))
			.single();
		Map<String, long[]> failures = new LinkedHashMap<>();
		CHANNELS.forEach((c) -> failures.put(c, new long[2]));
		this.jdbc.sql("""
				select channel, count(*) filter (where last_attempt_at >= :day) as day, count(*) as week
				from notification_deliveries
				where status = 'FAILED' and last_attempt_at >= :week group by channel""")
			.param("day", Timestamp.from(now.minus(Duration.ofHours(24))))
			.param("week", Timestamp.from(now.minus(Duration.ofDays(7))))
			.query((rs) -> {
				long[] counts = failures.computeIfAbsent(rs.getString("channel"), (k) -> new long[2]);
				counts[0] = rs.getLong("day");
				counts[1] = rs.getLong("week");
			});
		List<DeliveryFailures> deliveries = new ArrayList<>();
		failures.forEach((channel, counts) -> deliveries.add(new DeliveryFailures(channel, counts[0], counts[1])));
		long failedImports = this.jdbc
			.sql("select count(*) from import_jobs where status = 'FAILED' and updated_at >= :week")
			.param("week", Timestamp.from(now.minus(Duration.ofDays(7))))
			.query(Long.class)
			.single();
		return new HealthOverview(now, readiness, jobs, events, deliveries, new ImportFailures(failedImports));
	}

	private boolean databaseUp() {
		return Integer.valueOf(1).equals(this.jdbc.sql("select 1").query(Integer.class).single());
	}

	private boolean redisUp() {
		String pong = this.redis.execute((org.springframework.data.redis.core.RedisCallback<String>) (c) -> c.ping());
		return pong != null;
	}

	private static String status(java.util.function.BooleanSupplier check) {
		try {
			return check.getAsBoolean() ? "UP" : "DOWN";
		}
		catch (RuntimeException ex) {
			log.warn("Health check failed: {}", ex.getClass().getName());
			return "DOWN";
		}
	}

}
