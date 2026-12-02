package com.nemaz.school.payments.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.payments.application.PaymentVerifier.Trigger;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The status-polling fallback (M22 step 2): providers whose webhooks are late, lost or never sent. Every minute it claims the
 * open payments whose next check is due ({@code FOR UPDATE SKIP LOCKED}, then moves their next check a lease ahead, so two
 * instances never ask about the same payment at once) and asks the provider about each one outside any transaction
 * ({@link PaymentVerifier}). A payment that stays unpaid past its checkout time and the grace is CANCELLED (EXPIRED). A provider
 * outage changes nothing: the payment is asked about again after the lease. Failures are logged by exception class only.
 */
@Component
public class PaymentStatusPoller {

	private static final Logger log = LoggerFactory.getLogger(PaymentStatusPoller.class);

	/** How long a claimed payment is left alone by other runs (a crashed run frees it after this). */
	static final Duration LEASE = Duration.ofMinutes(5);

	private final PaymentVerifier verifier;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final PaymentProperties props;

	PaymentStatusPoller(PaymentVerifier verifier, JdbcClient jdbc, TransactionTemplate tx, Clock clock, PaymentProperties props) {
		this.verifier = verifier;
		this.jdbc = jdbc;
		this.tx = tx;
		this.clock = clock;
		this.props = props;
	}

	/** @return the number of payments checked (an Integer: ShedLock refuses primitive return types) */
	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
	@SchedulerLock(name = "payments.status-poll", lockAtMostFor = "PT10M")
	public Integer pollOpenPayments() {
		return poll();
	}

	/** One run; also what tests and operators call directly. */
	public Integer poll() {
		Instant now = this.clock.instant();
		List<UUID> due = this.tx.execute((status) -> {
			List<UUID> ids = this.jdbc.sql("""
					select id from payments
					where status in ('INITIATED', 'PENDING') and verification_status = 'PENDING' and next_check_at <= :now
					order by next_check_at
					limit :n
					for update skip locked""")
				.param("now", Timestamp.from(now))
				.param("n", this.props.pollBatch())
				.query(UUID.class)
				.list();
			if (!ids.isEmpty()) {
				this.jdbc.sql("update payments set next_check_at = :lease where id in (:ids)")
					.param("lease", Timestamp.from(now.plus(LEASE)))
					.param("ids", ids)
					.update();
			}
			return ids;
		});
		List<UUID> claimed = (due != null) ? due : List.of();
		int checked = 0;
		int unavailable = 0;
		for (UUID id : claimed) {
			try {
				this.verifier.verify(id, Trigger.POLL);
				checked++;
			}
			catch (ProviderUnavailableException ex) {
				unavailable++;
			}
			catch (RuntimeException ex) {
				log.warn("Payment status check failed: {}", ex.getClass().getName());
			}
		}
		if (!claimed.isEmpty()) {
			log.info("Payment status poll checked {} payments ({} with the provider unavailable)", checked, unavailable);
		}
		return checked;
	}

}
