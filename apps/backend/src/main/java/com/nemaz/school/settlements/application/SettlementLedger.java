package com.nemaz.school.settlements.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.payments.PaymentSucceeded;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The settlement ledger of each school (D46): what the platform's merchant account holds for the school. <b>Append-only</b> (a database
 * trigger refuses UPDATE, DELETE and TRUNCATE); every write here is idempotent per payment or payout (unique indexes).
 * <ul>
 * <li><b>Credits</b> come only from a verified in-app payment of a school payable: {@link PaymentSucceeded} (at least once) re-reads the
 * payment row and credits it once ({@code PAYMENT}, available after {@code settlements.hold_days} of the school's country from the moment
 * the payment core recorded the success), with the platform's processing cost ({@code PROCESSING_COST}, {@code settlements.processing_cost_bps}
 * in force then, rounded down, the same availability) when the rate is above 0. A payment whose event was missed (or that succeeded before
 * this module existed) is credited by the sweep. Cash and other manual payments never enter.</li>
 * <li><b>Reversals</b>: finance marks a payment REVERSED in the payment core (M29) and {@code PaymentReversed} follows
 * ({@link SettlementReversals} reverses at once); the sweep, the safety net, writes {@code REVERSAL} (and {@code PROCESSING_COST_REVERSAL} when a cost was taken) once, under the school's lock, available
 * with what it reverses (at once when that was available already): a reversal during the hold period nets the pending balance to zero; one
 * after a payout makes the available balance smaller (negative when it was paid out), so the next payout pays less.</li>
 * <li><b>Payouts</b> write {@code PAYOUT} at PAID and {@code PAYOUT_RETURNED} at FAILED ({@link SchoolPayouts}).</li>
 * <li><b>Lock</b>: every debit of the available balance and every payout decision takes the school's transaction-scoped advisory lock
 * ({@link #lock}); credits take none (a credit only adds, and a payout covers what was committed when it was created).</li>
 * </ul>
 */
@Component
public class SettlementLedger {

	private static final Logger log = LoggerFactory.getLogger(SettlementLedger.class);

	static final List<String> PAYMENT_SIDE = List.of("PAYMENT", "PROCESSING_COST", "REVERSAL", "PROCESSING_COST_REVERSAL");

	private static final int SWEEP_BATCH = 200;

	private final JdbcClient jdbc;

	private final SettlementSettings settings;

	private final AuditLog audit;

	private final Clock clock;

	private final TransactionTemplate tx;

	SettlementLedger(JdbcClient jdbc, SettlementSettings settings, AuditLog audit, Clock clock, TransactionTemplate tx) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.audit = audit;
		this.clock = clock;
		this.tx = tx;
	}

	static Timestamp ts(Instant instant) {
		return (instant == null) ? null : Timestamp.from(instant);
	}

	/** The school's settlement lock (transaction-scoped): reversals, payout creation and every payout decision take it. */
	void lock(UUID schoolId) {
		AdvisoryLocks.acquire(this.jdbc, "settlement:" + schoolId);
	}

	// --- credits -------------------------------------------------------------------------------------

	/**
	 * Credits a verified in-app payment of a school payable, once. A failure is logged (payment id and exception class only) and rethrown, so
	 * the event stays incomplete and the outbox delivers it again; the sweep would credit it too.
	 */
	@ApplicationModuleListener
	void on(PaymentSucceeded event) {
		if (event.schoolId() == null) {
			return;
		}
		try {
			credit(event.paymentId());
		}
		catch (RuntimeException ex) {
			log.error("Payment {} could not be credited to its school's settlement ledger ({}); the event will be delivered again", event.paymentId(),
					ex.getClass().getName());
			throw ex;
		}
	}

	private record Paid(UUID id, UUID schoolId, long amount, String currency, String status, String verification, Instant completedAt) {
	}

	/** Credits the payment when it is a verified success of a school payable and not credited yet; true when this call wrote the credit. */
	public boolean credit(UUID paymentId) {
		Paid paid = this.jdbc.sql("""
				select id, school_id, amount_minor, currency_code, status, verification_status, completed_at from payments where id = :id""")
			.param("id", paymentId)
			.query((rs, i) -> new Paid(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					rs.getString("status"), rs.getString("verification_status"), Rows.instant(rs, "completed_at")))
			.optional()
			.orElse(null);
		// SUCCEEDED, or REVERSED already (then the sweep writes the reversal right after): money that reached the merchant account
		if (paid == null || paid.schoolId() == null || !"VERIFIED".equals(paid.verification()) || paid.completedAt() == null
				|| !("SUCCEEDED".equals(paid.status()) || "REVERSED".equals(paid.status()))) {
			return false;
		}
		Instant availableAt = paid.completedAt().plus(Duration.ofDays(this.settings.holdDays(paid.schoolId())));
		int written = this.jdbc.sql("""
				insert into school_settlement_entries (school_id, entry_type, amount_minor, currency_code, payment_id, occurred_at, available_at)
				values (:s, 'PAYMENT', :a, :c, :p, :at, :avail)
				on conflict (payment_id, entry_type) where payment_id is not null do nothing""")
			.param("s", paid.schoolId())
			.param("a", paid.amount())
			.param("c", paid.currency())
			.param("p", paid.id())
			.param("at", ts(paid.completedAt()))
			.param("avail", ts(availableAt))
			.update();
		if (written == 0) {
			return false;
		}
		int bps = this.settings.costBps();
		long cost = Math.multiplyExact(paid.amount(), (long) bps) / 10_000L;
		if (cost > 0) {
			this.jdbc.sql("""
					insert into school_settlement_entries (school_id, entry_type, amount_minor, currency_code, payment_id, cost_bps, occurred_at, available_at)
					values (:s, 'PROCESSING_COST', :a, :c, :p, :bps, :at, :avail)""")
				.param("s", paid.schoolId())
				.param("a", -cost)
				.param("c", paid.currency())
				.param("p", paid.id())
				.param("bps", bps)
				.param("at", ts(paid.completedAt()))
				.param("avail", ts(availableAt))
				.update();
		}
		this.audit.record(AuditEntry.of("settlements.entry.credit", AuditOutcome.SUCCESS)
			.target("payment", paid.id())
			.school(paid.schoolId())
			.metadata("cost", cost > 0));
		return true;
	}

	// --- reversals -----------------------------------------------------------------------------------

	/**
	 * Writes the reversal of a credited payment that the payment core marked REVERSED, once, under the school's lock; true when this call wrote
	 * it. The reversal is available with what it reverses (at once when that was available already).
	 */
	public boolean reverse(UUID paymentId) {
		UUID schoolId = this.jdbc.sql("select school_id from school_settlement_entries where payment_id = :p and entry_type = 'PAYMENT'")
			.param("p", paymentId)
			.query(UUID.class)
			.optional()
			.orElse(null);
		String status = this.jdbc.sql("select status from payments where id = :p").param("p", paymentId).query(String.class).optional().orElse(null);
		if (schoolId == null || !"REVERSED".equals(status)) {
			return false;
		}
		lock(schoolId);
		record Credit(String type, long amount, String currency, Instant availableAt) {
		}
		List<Credit> credits = this.jdbc.sql("""
				select entry_type, amount_minor, currency_code, available_at from school_settlement_entries
				 where payment_id = :p and entry_type in ('PAYMENT', 'PROCESSING_COST', 'REVERSAL')""")
			.param("p", paymentId)
			.query((rs, i) -> new Credit(rs.getString("entry_type"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					Rows.instant(rs, "available_at")))
			.list();
		if (credits.stream().anyMatch((c) -> "REVERSAL".equals(c.type()))) {
			return false;
		}
		Instant now = this.clock.instant();
		for (Credit c : credits) {
			String type = "PAYMENT".equals(c.type()) ? "REVERSAL" : "PROCESSING_COST_REVERSAL";
			Instant availableAt = c.availableAt().isAfter(now) ? c.availableAt() : now;
			this.jdbc.sql("""
					insert into school_settlement_entries (school_id, entry_type, amount_minor, currency_code, payment_id, occurred_at, available_at)
					values (:s, :t, :a, :c, :p, :now, :avail)
					on conflict (payment_id, entry_type) where payment_id is not null do nothing""")
				.param("s", schoolId)
				.param("t", type)
				.param("a", -c.amount())
				.param("c", c.currency())
				.param("p", paymentId)
				.param("now", ts(now))
				.param("avail", ts(availableAt))
				.update();
		}
		this.audit.record(AuditEntry.of("settlements.entry.reverse", AuditOutcome.SUCCESS).target("payment", paymentId).school(schoolId));
		return true;
	}

	// --- the sweep -----------------------------------------------------------------------------------

	/**
	 * Every five minutes: credits verified school payments the ledger has not seen (a missed event, or a payment older than this module) and
	 * reverses credited payments the payment core marked REVERSED. Each payment in its own transaction; how many entries were written.
	 */
	@Scheduled(cron = "20 */5 * * * *", zone = "UTC")
	@SchedulerLock(name = "settlements.sweep", lockAtMostFor = "PT10M")
	public Integer sweepJob() {
		return sweep();
	}

	/** One pass of the sweep (also what tests call). */
	public int sweep() {
		int done = 0;
		List<UUID> uncredited = this.jdbc.sql("""
				select p.id from payments p
				 where p.school_id is not null and p.status in ('SUCCEEDED', 'REVERSED') and p.verification_status = 'VERIFIED'
				   and not exists (select 1 from school_settlement_entries e where e.payment_id = p.id and e.entry_type = 'PAYMENT')
				 order by p.completed_at limit :n""")
			.param("n", SWEEP_BATCH)
			.query(UUID.class)
			.list();
		for (UUID payment : uncredited) {
			done += Boolean.TRUE.equals(this.tx.execute((s) -> credit(payment))) ? 1 : 0;
		}
		List<UUID> reversed = this.jdbc.sql("""
				select e.payment_id from school_settlement_entries e join payments p on p.id = e.payment_id
				 where e.entry_type = 'PAYMENT' and p.status = 'REVERSED'
				   and not exists (select 1 from school_settlement_entries r where r.payment_id = e.payment_id and r.entry_type = 'REVERSAL')
				 order by e.created_at limit :n""")
			.param("n", SWEEP_BATCH)
			.query(UUID.class)
			.list();
		for (UUID payment : reversed) {
			done += Boolean.TRUE.equals(this.tx.execute((s) -> reverse(payment))) ? 1 : 0;
		}
		return done;
	}

	// --- balances ------------------------------------------------------------------------------------

	/** A school's figures in one currency at {@code now}. */
	record Balance(long pending, long available, long payableNow, long paidOut) {
	}

	Balance balance(UUID schoolId, String currency, Instant now) {
		return this.jdbc.sql("""
				select coalesce(sum(e.amount_minor) filter (where e.available_at > :now), 0) as pending,
				       coalesce(sum(e.amount_minor) filter (where e.available_at <= :now), 0) as available,
				       coalesce(sum(e.amount_minor) filter (where e.available_at <= :now and e.entry_type in (:side)
				                 and not exists (select 1 from school_payout_lines l where l.entry_id = e.id and l.released_at is null)), 0) as payable,
				       coalesce(-sum(e.amount_minor) filter (where e.entry_type in ('PAYOUT', 'PAYOUT_RETURNED')), 0) as paid_out
				  from school_settlement_entries e where e.school_id = :s and e.currency_code = :c""")
			.param("now", ts(now))
			.param("side", PAYMENT_SIDE)
			.param("s", schoolId)
			.param("c", currency)
			.query((rs, i) -> new Balance(rs.getLong("pending"), rs.getLong("available"), rs.getLong("payable"), rs.getLong("paid_out")))
			.single();
	}

	/** The available balance of the school in the currency now (read under the school's lock by the payout decisions). */
	long available(UUID schoolId, String currency) {
		return balance(schoolId, currency, this.clock.instant()).available();
	}

	/** Writes PAYOUT (negative) or PAYOUT_RETURNED (positive) of a payout, once. */
	void payoutEntry(UUID schoolId, UUID payoutId, String type, long amount, String currency, Instant now) {
		this.jdbc.sql("""
				insert into school_settlement_entries (school_id, entry_type, amount_minor, currency_code, payout_id, occurred_at, available_at)
				values (:s, :t, :a, :c, :p, :now, :now)
				on conflict (payout_id, entry_type) where payout_id is not null do nothing""")
			.param("s", schoolId)
			.param("t", type)
			.param("a", "PAYOUT".equals(type) ? -amount : amount)
			.param("c", currency)
			.param("p", payoutId)
			.param("now", ts(now))
			.update();
	}

}
