package com.nemaz.school.sms.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention job of the SMS ledger: delivery attempts older than {@code school.sms.ledger-retention} (180 days by default) are
 * deleted in batches, each batch in its own transaction that opens the append-only escape hatch for that transaction only
 * (never a session setting, never on a request path); acknowledged alerts older than 90 days go too. Idempotent, safe on several instances (ShedLock), logs counts only. Returns {@code Integer}: ShedLock refuses
 * primitive return types.
 */
@Component
public class SmsRetention {

	private static final Logger log = LoggerFactory.getLogger(SmsRetention.class);

	private static final int BATCH = 5000;

	private static final Duration ALERT_RETENTION = Duration.ofDays(90);

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final SmsProperties props;

	SmsRetention(JdbcClient jdbc, TransactionTemplate tx, Clock clock, SmsProperties props) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.clock = clock;
		this.props = props;
	}

	@Scheduled(cron = "0 30 3 * * *", zone = "UTC")
	@SchedulerLock(name = "sms.retention", lockAtMostFor = "PT30M")
	public Integer purgeJob() {
		return purgeExpired();
	}

	/** One pass; returns how many ledger rows were deleted. */
	public Integer purgeExpired() {
		Instant oldest = this.clock.instant().minus(this.props.ledgerRetention());
		int total = 0;
		int deleted;
		do {
			Integer n = this.tx.execute((status) -> {
				this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query().listOfRows();
				return this.jdbc.sql("""
						delete from sms_delivery_attempts where id in (
						  select id from sms_delivery_attempts where occurred_at < :oldest order by occurred_at limit :n)""")
					.param("oldest", Timestamp.from(oldest))
					.param("n", BATCH)
					.update();
			});
			deleted = (n != null) ? n : 0;
			total += deleted;
		}
		while (deleted == BATCH);
		this.jdbc.sql("delete from sms_alerts where acknowledged_at is not null and acknowledged_at < :oldest")
			.param("oldest", Timestamp.from(this.clock.instant().minus(ALERT_RETENTION)))
			.update();
		if (total > 0) {
			log.info("Retention purge: {} SMS delivery attempt(s) removed", total);
		}
		return total;
	}

}
