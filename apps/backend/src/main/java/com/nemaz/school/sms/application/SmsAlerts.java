package com.nemaz.school.sms.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Alerts of SMS delivery: a budget used up, a provider circuit opened, no provider for a country, a limiter outage, a deployment
 * without a ready country. One open alert per kind, country, provider and window; a repeat only counts. The platform health
 * overview shows the open ones; an administrator acknowledges them. An alert holds codes and times, never a number or a text.
 */
@Component
public class SmsAlerts {

	private static final Logger log = LoggerFactory.getLogger(SmsAlerts.class);

	/** What an alert is about. */
	public enum Kind {

		BUDGET_HOURLY, BUDGET_DAILY, PROVIDER_CIRCUIT_OPEN, NO_PROVIDER, LIMITER_UNAVAILABLE, NOT_CONFIGURED, DEFERRAL_STILL_SET

	}

	public record Alert(UUID id, String kind, String countryCode, String providerId, Instant windowStart, Instant firstSeenAt,
			Instant lastSeenAt, int occurrences, Instant acknowledgedAt) {
	}

	private final JdbcClient jdbc;

	private final Clock clock;

	SmsAlerts(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Raises or repeats an alert. Never throws: an alert that cannot be written must not stop the sender that raised it. */
	public void raise(Kind kind, String countryCode, String providerId, Instant windowStart) {
		try {
			Timestamp now = Timestamp.from(this.clock.instant());
			this.jdbc.sql("""
					insert into sms_alerts (kind, country_code, provider_id, window_start, first_seen_at, last_seen_at)
					values (:kind, :country, :provider, :window, :now, :now)
					on conflict (kind, coalesce(country_code, ''), coalesce(provider_id, ''), coalesce(window_start, 'epoch'::timestamptz))
					  where acknowledged_at is null
					do update set last_seen_at = :now, occurrences = sms_alerts.occurrences + 1""")
				.param("kind", kind.name())
				.param("country", countryCode)
				.param("provider", providerId)
				.param("window", (windowStart != null) ? Timestamp.from(windowStart) : null)
				.param("now", now)
				.update();
		}
		catch (RuntimeException ex) {
			log.warn("An SMS alert ({}) could not be recorded: {}", kind, ex.getClass().getSimpleName());
		}
	}

	public List<Alert> list(boolean openOnly, int limit) {
		return this.jdbc.sql("""
				select id, kind, country_code, provider_id, window_start, first_seen_at, last_seen_at, occurrences, acknowledged_at
				from sms_alerts where (:all or acknowledged_at is null) order by last_seen_at desc, id desc limit :n""")
			.param("all", !openOnly)
			.param("n", limit)
			.query((rs, i) -> new Alert(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("country_code"),
					rs.getString("provider_id"), instant(rs.getTimestamp("window_start")),
					rs.getTimestamp("first_seen_at").toInstant(), rs.getTimestamp("last_seen_at").toInstant(),
					rs.getInt("occurrences"), instant(rs.getTimestamp("acknowledged_at"))))
			.list();
	}

	/** Closes every open alert of a kind the system itself can see is over (no person acknowledged it). */
	public int resolve(Kind kind) {
		try {
			return this.jdbc.sql("update sms_alerts set acknowledged_at = :now where kind = :kind and acknowledged_at is null")
				.param("now", Timestamp.from(this.clock.instant()))
				.param("kind", kind.name())
				.update();
		}
		catch (RuntimeException ex) {
			log.warn("An SMS alert ({}) could not be resolved: {}", kind, ex.getClass().getSimpleName());
			return 0;
		}
	}

	/** True when the alert existed and was open. */
	public boolean acknowledge(UUID id, UUID actorId) {
		return this.jdbc.sql("update sms_alerts set acknowledged_at = :now, acknowledged_by = :actor where id = :id and acknowledged_at is null")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("actor", actorId)
			.param("id", id)
			.update() == 1;
	}

	public Optional<Alert> find(UUID id) {
		return this.jdbc.sql("""
				select id, kind, country_code, provider_id, window_start, first_seen_at, last_seen_at, occurrences, acknowledged_at
				from sms_alerts where id = :id""")
			.param("id", id)
			.query((rs, i) -> new Alert(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("country_code"),
					rs.getString("provider_id"), instant(rs.getTimestamp("window_start")),
					rs.getTimestamp("first_seen_at").toInstant(), rs.getTimestamp("last_seen_at").toInstant(),
					rs.getInt("occurrences"), instant(rs.getTimestamp("acknowledged_at"))))
			.optional();
	}

	private static Instant instant(Timestamp ts) {
		return (ts != null) ? ts.toInstant() : null;
	}

}
