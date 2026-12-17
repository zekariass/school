package com.nemaz.school.payments.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyKind;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyStatus;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyView;
import com.nemaz.school.payments.application.ReconciliationModels.PaymentSummary;
import com.nemaz.school.payments.application.ReconciliationModels.ReversalReason;
import com.nemaz.school.payments.application.ReconciliationModels.ReversalView;
import com.nemaz.school.payments.application.ReconciliationModels.RunStatus;
import com.nemaz.school.payments.application.ReconciliationModels.RunTrigger;
import com.nemaz.school.payments.application.ReconciliationModels.RunView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL of the reconciliation (M29): discrepancies, runs, reversals and finance's view of a payment. Callers own the transactions. */
@Component
class ReconciliationStore {

	private static final String DISCREPANCY_COLUMNS = """
			id, payment_id, provider_code, school_id, kind, source, our_status, our_verification, our_amount_minor, our_currency_code,
			provider_status, provider_amount_minor, provider_currency_code, run_id, detected_at, last_seen_at, seen_count, status,
			resolution_code, resolution_reference, resolved_by, resolved_at""";

	private static final String RUN_COLUMNS = """
			id, run_trigger, requested_by, window_from, window_to, status, failure_code, checked, applied, discrepancies, provider_errors,
			deferred, requested_at, started_at, finished_at""";

	private final JdbcClient jdbc;

	ReconciliationStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	static Timestamp ts(Instant instant) {
		return (instant == null) ? null : Timestamp.from(instant);
	}

	// --- discrepancies -------------------------------------------------------------------------------

	/** What a check observed: our row then, and the provider's answer (null fields where it reported none). */
	record Observation(UUID paymentId, String providerCode, UUID schoolId, String ourStatus, String ourVerification, long ourAmountMinor,
			String ourCurrencyCode, String providerStatus, Long providerAmountMinor, String providerCurrencyCode) {

		@Override
		public String toString() {
			return "Observation[" + this.paymentId + "]";
		}

	}

	/**
	 * Records an OPEN discrepancy unless the same one is open already (then it only counts the sighting) or a person already decided the
	 * same observation (same kind and same provider answer). True when a new row was written.
	 */
	boolean recordOpen(Observation o, DiscrepancyKind kind, UUID runId, Instant now) {
		int seen = this.jdbc.sql("""
				update payment_discrepancies set last_seen_at = :now, seen_count = seen_count + 1, version = version + 1
				 where payment_id = :p and kind = :k and status = 'OPEN'""")
			.param("now", ts(now))
			.param("p", o.paymentId())
			.param("k", kind.name())
			.update();
		if (seen > 0) {
			return false;
		}
		boolean decided = this.jdbc.sql("""
				select exists (select 1 from payment_discrepancies
				                where payment_id = :p and kind = :k and status <> 'OPEN'
				                  and provider_status is not distinct from :ps and provider_amount_minor is not distinct from cast(:pa as bigint)
				                  and provider_currency_code is not distinct from cast(:pc as char(3)))""")
			.param("p", o.paymentId())
			.param("k", kind.name())
			.param("ps", o.providerStatus())
			.param("pa", o.providerAmountMinor())
			.param("pc", o.providerCurrencyCode())
			.query(Boolean.class)
			.single();
		if (decided) {
			return false;
		}
		return insert(o, kind, runId, now, "OPEN", null) == 1;
	}

	/** Records a MISSED_SUCCESS the core applied through its verified path: RESOLVED by the system (AUTO_APPLIED). */
	void recordAutoApplied(Observation o, UUID runId, Instant now) {
		insert(o, DiscrepancyKind.MISSED_SUCCESS, runId, now, "RESOLVED", "AUTO_APPLIED");
	}

	private int insert(Observation o, DiscrepancyKind kind, UUID runId, Instant now, String status, String resolution) {
		return this.jdbc.sql("""
				insert into payment_discrepancies (payment_id, provider_code, school_id, kind, source, our_status, our_verification, our_amount_minor,
				                                   our_currency_code, provider_status, provider_amount_minor, provider_currency_code, run_id,
				                                   detected_at, last_seen_at, status, resolution_code, resolved_at)
				values (:p, :provider, :school, :kind, 'STATUS_QUERY', :os, :ov, :oa, :oc, :ps, :pa, :pc, :run, :now, :now, :status, :res,
				        case when :status = 'OPEN' then null else cast(:now as timestamptz) end)
				on conflict (payment_id, kind) where status = 'OPEN' do nothing""")
			.param("p", o.paymentId())
			.param("provider", o.providerCode())
			.param("school", o.schoolId())
			.param("kind", kind.name())
			.param("os", o.ourStatus())
			.param("ov", o.ourVerification())
			.param("oa", o.ourAmountMinor())
			.param("oc", o.ourCurrencyCode())
			.param("ps", o.providerStatus())
			.param("pa", o.providerAmountMinor())
			.param("pc", (o.providerCurrencyCode() != null && o.providerCurrencyCode().length() == 3) ? o.providerCurrencyCode() : null)
			.param("run", runId)
			.param("now", ts(now))
			.param("status", status)
			.param("res", resolution)
			.update();
	}

	Optional<DiscrepancyView> discrepancy(UUID id, boolean lock) {
		return this.jdbc.sql("select " + DISCREPANCY_COLUMNS + " from payment_discrepancies where id = :id" + (lock ? " for update" : ""))
			.param("id", id)
			.query(ReconciliationStore::discrepancyRow)
			.optional();
	}

	List<DiscrepancyView> discrepanciesOf(UUID paymentId) {
		return this.jdbc.sql("select " + DISCREPANCY_COLUMNS + " from payment_discrepancies where payment_id = :p order by detected_at desc, id desc limit 100")
			.param("p", paymentId)
			.query(ReconciliationStore::discrepancyRow)
			.list();
	}

	CursorPage<DiscrepancyView> discrepancies(DiscrepancyStatus status, DiscrepancyKind kind, String providerCode, UUID schoolId, UUID paymentId,
			String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> after = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("select " + DISCREPANCY_COLUMNS + " " + """
				 from payment_discrepancies
				 where (cast(:status as text) is null or status = :status)
				   and (cast(:kind as text) is null or kind = :kind)
				   and (cast(:provider as text) is null or provider_code = :provider)
				   and (cast(:school as uuid) is null or school_id = :school)
				   and (cast(:payment as uuid) is null or payment_id = :payment)""" + ((after != null)
				? " and (detected_at, id) < (cast(:at as timestamptz), cast(:id as uuid))" : "") + " order by detected_at desc, id desc limit :limit")
			.param("status", (status != null) ? status.name() : null)
			.param("kind", (kind != null) ? kind.name() : null)
			.param("provider", providerCode)
			.param("school", schoolId)
			.param("payment", paymentId)
			.param("limit", size + 1);
		if (after != null) {
			sql = sql.param("at", ts(parseInstant(after.get(0)))).param("id", parseId(after.get(1)));
		}
		return CursorPage.fromOverfetch(sql.query(ReconciliationStore::discrepancyRow).list(), size,
				(d) -> Cursors.encode(d.detectedAt().toString(), d.id().toString()));
	}

	/** Decides an OPEN discrepancy; false when it is not OPEN any more. */
	boolean decide(UUID id, DiscrepancyStatus status, String code, String reference, UUID by, Instant now) {
		return this.jdbc.sql("""
				update payment_discrepancies set status = :status, resolution_code = :code, resolution_reference = :ref, resolved_by = :by,
				       resolved_at = :now, version = version + 1
				 where id = :id and status = 'OPEN'""")
			.param("status", status.name())
			.param("code", code)
			.param("ref", reference)
			.param("by", by)
			.param("now", ts(now))
			.param("id", id)
			.update() == 1;
	}

	/** Resolves every OPEN discrepancy of a payment with {@code code}; how many. */
	int resolveAllOf(UUID paymentId, String code, UUID by, Instant now) {
		return this.jdbc.sql("""
				update payment_discrepancies set status = 'RESOLVED', resolution_code = :code, resolved_by = :by, resolved_at = :now, version = version + 1
				 where payment_id = :p and status = 'OPEN'""")
			.param("code", code)
			.param("by", by)
			.param("now", ts(now))
			.param("p", paymentId)
			.update();
	}

	List<ReconciliationModels.KindCount> openByKind() {
		return this.jdbc.sql("select kind, count(*) as n from payment_discrepancies where status = 'OPEN' group by kind order by kind")
			.query((rs, i) -> new ReconciliationModels.KindCount(DiscrepancyKind.valueOf(rs.getString("kind")), rs.getLong("n")))
			.list();
	}

	private static DiscrepancyView discrepancyRow(ResultSet rs, int i) throws SQLException {
		long providerAmount = rs.getLong("provider_amount_minor");
		Long pa = rs.wasNull() ? null : providerAmount;
		String pc = rs.getString("provider_currency_code");
		return new DiscrepancyView(Rows.uuid(rs, "id"), Rows.uuid(rs, "payment_id"), rs.getString("provider_code"), Rows.uuid(rs, "school_id"),
				DiscrepancyKind.valueOf(rs.getString("kind")), rs.getString("source"), rs.getString("our_status"), rs.getString("our_verification"),
				rs.getLong("our_amount_minor"), rs.getString("our_currency_code").trim(), rs.getString("provider_status"), pa,
				(pc != null) ? pc.trim() : null, Rows.uuid(rs, "run_id"), Rows.instant(rs, "detected_at"), Rows.instant(rs, "last_seen_at"),
				rs.getInt("seen_count"), DiscrepancyStatus.valueOf(rs.getString("status")), rs.getString("resolution_code"),
				rs.getString("resolution_reference"), Rows.uuid(rs, "resolved_by"), Rows.instant(rs, "resolved_at"));
	}

	// --- payments as finance sees them ---------------------------------------------------------------

	Optional<PaymentSummary> payment(UUID id) {
		return this.jdbc.sql("""
				select id, payable_type, payable_id, school_id, country_code, provider_code, status, verification_status, amount_minor, currency_code,
				       merchant_reference, provider_reference, failure_reason, initiated_at, completed_at, reconciled_at
				  from payments where id = :id""")
			.param("id", id)
			.query((rs, i) -> new PaymentSummary(Rows.uuid(rs, "id"), rs.getString("payable_type"), Rows.uuid(rs, "payable_id"),
					Rows.uuid(rs, "school_id"), rs.getString("country_code").trim(), rs.getString("provider_code"), rs.getString("status"),
					rs.getString("verification_status"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					rs.getString("merchant_reference"), rs.getString("provider_reference"), rs.getString("failure_reason"),
					Rows.instant(rs, "initiated_at"), Rows.instant(rs, "completed_at"), Rows.instant(rs, "reconciled_at"), null))
			.optional()
			.map((p) -> new PaymentSummary(p.id(), p.payableType(), p.payableId(), p.schoolId(), p.countryCode(), p.providerCode(), p.status(),
					p.verificationStatus(), p.amountMinor(), p.currencyCode(), p.merchantReference(), p.providerReference(), p.failureReason(),
					p.initiatedAt(), p.completedAt(), p.reconciledAt(), reversalOf(p.id()).orElse(null)));
	}

	/** A payment by our merchant reference or the provider's reference (exact). */
	Optional<UUID> paymentByReference(String reference) {
		return this.jdbc.sql("select id from payments where merchant_reference = :r or provider_reference = :r order by initiated_at desc limit 1")
			.param("r", reference)
			.query(UUID.class)
			.optional();
	}

	// --- reversals -----------------------------------------------------------------------------------

	void insertReversal(UUID id, UUID paymentId, UUID schoolId, String payableType, ReversalReason reason, String providerReference, long amount,
			String currency, UUID discrepancyId, UUID by, Instant now) {
		this.jdbc.sql("""
				insert into payment_reversals (id, payment_id, school_id, payable_type, reason_code, provider_reference, amount_minor, currency_code,
				                               discrepancy_id, reversed_by, reversed_at)
				values (:id, :p, :s, :type, :reason, :ref, :amount, :currency, :d, :by, :now)""")
			.param("id", id)
			.param("p", paymentId)
			.param("s", schoolId)
			.param("type", payableType)
			.param("reason", reason.name())
			.param("ref", providerReference)
			.param("amount", amount)
			.param("currency", currency)
			.param("d", discrepancyId)
			.param("by", by)
			.param("now", ts(now))
			.update();
	}

	Optional<ReversalView> reversalOf(UUID paymentId) {
		return this.jdbc.sql("""
				select id, payment_id, reason_code, provider_reference, amount_minor, currency_code, discrepancy_id, reversed_by, reversed_at
				  from payment_reversals where payment_id = :p""")
			.param("p", paymentId)
			.query((rs, i) -> new ReversalView(Rows.uuid(rs, "id"), Rows.uuid(rs, "payment_id"), ReversalReason.valueOf(rs.getString("reason_code")),
					rs.getString("provider_reference"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					Rows.uuid(rs, "discrepancy_id"), Rows.uuid(rs, "reversed_by"), Rows.instant(rs, "reversed_at")))
			.optional();
	}

	// --- runs ----------------------------------------------------------------------------------------

	/** A new REQUESTED run, or empty when one waits or runs already (the partial unique index). */
	Optional<UUID> requestRun(RunTrigger trigger, UUID requestedBy, Instant from, Instant to, Instant now) {
		return this.jdbc.sql("""
				insert into payment_reconciliation_runs (run_trigger, requested_by, window_from, window_to, requested_at)
				values (:t, :by, :from, :to, :now)
				on conflict do nothing returning id""")
			.param("t", trigger.name())
			.param("by", requestedBy)
			.param("from", ts(from))
			.param("to", ts(to))
			.param("now", ts(now))
			.query(UUID.class)
			.optional();
	}

	Optional<RunView> run(UUID id) {
		return this.jdbc.sql("select " + RUN_COLUMNS + " from payment_reconciliation_runs where id = :id")
			.param("id", id)
			.query(ReconciliationStore::runRow)
			.optional();
	}

	Optional<RunView> openRun() {
		return this.jdbc.sql("select " + RUN_COLUMNS + " from payment_reconciliation_runs where status in ('REQUESTED', 'RUNNING')")
			.query(ReconciliationStore::runRow)
			.optional();
	}

	Optional<RunView> lastFinishedRun() {
		return this.jdbc.sql("select " + RUN_COLUMNS + " " + """
				 from payment_reconciliation_runs where status in ('COMPLETED', 'FAILED') order by finished_at desc, id desc limit 1""")
			.query(ReconciliationStore::runRow)
			.optional();
	}

	boolean scheduledSince(Instant since) {
		return this.jdbc.sql("select exists (select 1 from payment_reconciliation_runs where run_trigger = 'SCHEDULED' and requested_at >= :since)")
			.param("since", ts(since))
			.query(Boolean.class)
			.single();
	}

	CursorPage<RunView> runs(String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> after = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("select " + RUN_COLUMNS + " from payment_reconciliation_runs" + ((after != null)
				? " where (requested_at, id) < (cast(:at as timestamptz), cast(:id as uuid))" : "") + " order by requested_at desc, id desc limit :limit")
			.param("limit", size + 1);
		if (after != null) {
			sql = sql.param("at", ts(parseInstant(after.get(0)))).param("id", parseId(after.get(1)));
		}
		return CursorPage.fromOverfetch(sql.query(ReconciliationStore::runRow).list(), size,
				(r) -> Cursors.encode(r.requestedAt().toString(), r.id().toString()));
	}

	/** Claims a REQUESTED run (RUNNING); false when another instance took it or it is gone. */
	boolean start(UUID id, Instant now) {
		return this.jdbc.sql("update payment_reconciliation_runs set status = 'RUNNING', started_at = :now where id = :id and status = 'REQUESTED'")
			.param("id", id)
			.param("now", ts(now))
			.update() == 1;
	}

	Optional<UUID> nextRequested() {
		return this.jdbc.sql("select id from payment_reconciliation_runs where status = 'REQUESTED' order by requested_at limit 1")
			.query(UUID.class)
			.optional();
	}

	void finish(UUID id, RunStatus status, String failureCode, Counts c, Instant now) {
		this.jdbc.sql("""
				update payment_reconciliation_runs set status = :status, failure_code = :code, checked = :checked, applied = :applied,
				       discrepancies = :disc, provider_errors = :errors, deferred = :deferred, finished_at = :now
				 where id = :id and status = 'RUNNING'""")
			.param("status", status.name())
			.param("code", failureCode)
			.param("checked", c.checked)
			.param("applied", c.applied)
			.param("disc", c.discrepancies)
			.param("errors", c.providerErrors)
			.param("deferred", c.deferred)
			.param("now", ts(now))
			.param("id", id)
			.update();
	}

	/** Runs left RUNNING by a crashed instance (started before {@code before}) become FAILED. */
	int failStale(Instant before, Instant now) {
		return this.jdbc.sql("""
				update payment_reconciliation_runs set status = 'FAILED', failure_code = 'ABANDONED', finished_at = :now
				 where status = 'RUNNING' and started_at < :before""")
			.param("before", ts(before))
			.param("now", ts(now))
			.update();
	}

	/** What one run counted. */
	static final class Counts {

		int checked;

		int applied;

		int discrepancies;

		int providerErrors;

		int deferred;

	}

	private static RunView runRow(ResultSet rs, int i) throws SQLException {
		return new RunView(Rows.uuid(rs, "id"), RunTrigger.valueOf(rs.getString("run_trigger")), Rows.uuid(rs, "requested_by"),
				Rows.instant(rs, "window_from"), Rows.instant(rs, "window_to"), RunStatus.valueOf(rs.getString("status")), rs.getString("failure_code"),
				rs.getInt("checked"), rs.getInt("applied"), rs.getInt("discrepancies"), rs.getInt("provider_errors"), rs.getInt("deferred"),
				Rows.instant(rs, "requested_at"), Rows.instant(rs, "started_at"), Rows.instant(rs, "finished_at"));
	}

	static Instant parseInstant(String value) {
		try {
			return Instant.parse(value);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	static UUID parseId(String value) {
		try {
			return UUID.fromString(value);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
