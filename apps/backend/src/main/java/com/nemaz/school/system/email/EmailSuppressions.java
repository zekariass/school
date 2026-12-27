package com.nemaz.school.system.email;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code email_suppressions}: the addresses nobody should mail again (a hard bounce or a complaint the provider reported, or an
 * address it refused as invalid). Addresses are lower case. The queue and the notification channel check it before sending.
 */
@Component
class EmailSuppressions {

	enum Reason {

		HARD_BOUNCE, COMPLAINT, INVALID_ADDRESS

	}

	enum Source {

		WEBHOOK, SEND

	}

	private final JdbcClient jdbc;

	private final Clock clock;

	EmailSuppressions(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Records the event; a plausible address only (anything else is ignored). Idempotent: a repeat only counts. */
	void record(String address, Reason reason, Source source) {
		String normalized = EmailAddresses.normalize(address).orElse(null);
		if (normalized == null) {
			return;
		}
		Timestamp now = Timestamp.from(this.clock.instant().truncatedTo(ChronoUnit.MICROS));
		this.jdbc.sql("""
				insert into email_suppressions (address, reason, source, created_at, last_event_at)
				values (:a, :r, :s, :now, :now)
				on conflict (address) do update
				  set event_count = email_suppressions.event_count + 1, last_event_at = :now, reason = excluded.reason""")
			.param("a", normalized)
			.param("r", reason.name())
			.param("s", source.name())
			.param("now", now)
			.update();
	}

	boolean contains(String address) {
		String normalized = EmailAddresses.normalize(address).orElse(null);
		if (normalized == null) {
			return false;
		}
		return this.jdbc.sql("select count(*) from email_suppressions where address = :a")
			.param("a", normalized)
			.query(Integer.class)
			.single() > 0;
	}

	/** Forgets addresses whose last event is older than {@code olderThan} (a mailbox may have been fixed since). */
	int purgeOlderThan(Instant olderThan) {
		return this.jdbc.sql("delete from email_suppressions where last_event_at < :t")
			.param("t", Timestamp.from(olderThan))
			.update();
	}

}
