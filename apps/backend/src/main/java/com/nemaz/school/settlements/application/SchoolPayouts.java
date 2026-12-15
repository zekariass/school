package com.nemaz.school.settlements.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.settlements.application.SettlementModels.EntryType;
import com.nemaz.school.settlements.application.SettlementModels.LineView;
import com.nemaz.school.settlements.application.SettlementModels.PayoutCreateRequest;
import com.nemaz.school.settlements.application.SettlementModels.PayoutFailReason;
import com.nemaz.school.settlements.application.SettlementModels.PayoutRejectReason;
import com.nemaz.school.settlements.application.SettlementModels.PayoutStatus;
import com.nemaz.school.settlements.application.SettlementModels.PayoutView;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Payouts to schools (D46, the pattern of D60): <b>recorded transfers</b>. Platform finance ({@code platform.school_payouts.manage}) prepares
 * a payout of a school's available balance up to a cut-off, approves it (a second, different finance person above
 * {@code settlements.payout_second_approval_minor}), makes the bank transfer outside the system and records it as PAID with its reference;
 * REJECTED releases what it covered; FAILED after PAID (the money came back) credits it again. No provider payout API is called.
 * <ul>
 * <li><b>The statement.</b> A payout covers the school's ledger entries of the payment side (credits, processing costs and reversals) that are
 * past the hold period at the cut-off and not covered by another live payout ({@code school_payout_lines}; a partial unique index makes an
 * entry coverable once). Its amount is their sum: a reversal after an earlier payout lowers the next one. Nothing to cover, or a sum of 0 or
 * less, is 409 {@code settlement.nothing_to_pay}.</li>
 * <li><b>No double spending.</b> One open payout per school (a partial unique index; the loser of two racing creations is 409
 * {@code settlement.payout_open_exists}). Every decision takes the school's settlement lock first ({@link SettlementLedger#lock}), then the
 * payout's row; a reversal takes the same lock. Creating, approving and the second approval ask that the amount fits the school's available
 * balance now (409 {@code settlement.payout_exceeds_balance}: a reversal came in; finance rejects and prepares a new one).</li>
 * <li><b>A transfer that was made is always recordable</b>: PAID from APPROVED has no balance check (and needs no switch), an APPROVED payout
 * is rejected only with {@code NOT_TRANSFERRED}. The ledger is written only when money moved: {@code PAYOUT} at PAID, {@code PAYOUT_RETURNED}
 * at FAILED, once per payout each. FAILED with WRONG_ACCOUNT or ACCOUNT_CLOSED sends the account back to UNVERIFIED.</li>
 * <li><b>People.</b> Nobody who registered the school's account creates or acts on a payout to it (409 {@code settlement.payout_own}; a CHECK
 * too); the second approver differs from the first (409 {@code settlement.payout_second_person}; a CHECK too).</li>
 * <li><b>States</b> (the trigger refuses any other move): CREATED → UNDER_REVIEW | APPROVED | REJECTED; UNDER_REVIEW → APPROVED | REJECTED;
 * APPROVED → PAID | REJECTED; PAID → FAILED. A first approval of a payout that needs two leaves it UNDER_REVIEW.</li>
 * <li>Payouts are only in the currency of the school's country. Audit rows carry ids and codes (never an amount, a number or a reference);
 * notices are generic.</li>
 * </ul>
 */
@Service
@Transactional
public class SchoolPayouts {

	private static final String RATE_CODE = "settlement.rate_limited";

	private static final Pattern REFERENCE = Pattern.compile("^[A-Za-z0-9 ._/#:-]{1,100}$");

	private final JdbcClient jdbc;

	private final SettlementLedger ledger;

	private final SettlementSettings settings;

	private final SchoolPayoutAccounts accounts;

	private final TenantDirectory directory;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final SettlementNotices notices;

	private final Clock clock;

	SchoolPayouts(JdbcClient jdbc, SettlementLedger ledger, SettlementSettings settings, SchoolPayoutAccounts accounts, TenantDirectory directory,
			RateLimiter limiter, AuditLog audit, SettlementNotices notices, Clock clock) {
		this.jdbc = jdbc;
		this.ledger = ledger;
		this.settings = settings;
		this.accounts = accounts;
		this.directory = directory;
		this.limiter = limiter;
		this.audit = audit;
		this.notices = notices;
		this.clock = clock;
	}

	// --- rows ----------------------------------------------------------------------------------------

	record Row(UUID id, UUID schoolId, String schoolName, UUID accountId, String last4, String bankName, String accountStatus, boolean accountReplaced,
			UUID accountRegisteredBy, String country, String currency, long amount, Instant cutoffAt, int lineCount, boolean secondRequired,
			PayoutStatus status, Instant createdAt, UUID createdBy, UUID approvedBy, Instant approvedAt, UUID secondApprovedBy, Instant secondApprovedAt,
			UUID paidBy, Instant paidAt, String reference, UUID rejectedBy, Instant rejectedAt, String rejectReason, UUID failedBy, Instant failedAt,
			String failReason) {
	}

	private static final String COLUMNS = """
			p.id, p.school_id, s.name as school_name, p.account_id, a.account_last4, a.bank_name, a.status as account_status,
			(a.replaced_at is not null) as account_replaced, p.account_registered_by, p.country_code, p.currency_code, p.amount_minor, p.cutoff_at,
			p.line_count, p.second_approval_required, p.status, p.created_at, p.created_by, p.approved_by, p.approved_at, p.second_approved_by,
			p.second_approved_at, p.paid_by, p.paid_at, p.transfer_reference, p.rejected_by, p.rejected_at, p.reject_reason_code, p.failed_by,
			p.failed_at, p.fail_reason_code
			  from school_payouts p join schools s on s.id = p.school_id join school_payout_accounts a on a.id = p.account_id""";

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("school_name"), Rows.uuid(rs, "account_id"),
				rs.getString("account_last4"), rs.getString("bank_name"), rs.getString("account_status"), rs.getBoolean("account_replaced"),
				Rows.uuid(rs, "account_registered_by"), rs.getString("country_code").trim(), rs.getString("currency_code").trim(), rs.getLong("amount_minor"),
				Rows.instant(rs, "cutoff_at"), rs.getInt("line_count"), rs.getBoolean("second_approval_required"), PayoutStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "created_at"), Rows.uuid(rs, "created_by"), Rows.uuid(rs, "approved_by"), Rows.instant(rs, "approved_at"),
				Rows.uuid(rs, "second_approved_by"), Rows.instant(rs, "second_approved_at"), Rows.uuid(rs, "paid_by"), Rows.instant(rs, "paid_at"),
				rs.getString("transfer_reference"), Rows.uuid(rs, "rejected_by"), Rows.instant(rs, "rejected_at"), rs.getString("reject_reason_code"),
				Rows.uuid(rs, "failed_by"), Rows.instant(rs, "failed_at"), rs.getString("fail_reason_code"));
	}

	/** Platform finance's view: who acted (ids) and, while open, the school's available balance now. */
	private static PayoutView financeView(Row r, Long available) {
		return new PayoutView(r.id(), r.schoolId(), r.schoolName(), r.accountId(), SchoolPayoutAccounts.masked(r.last4()), r.bankName(), r.country(),
				r.currency(), r.amount(), r.cutoffAt(), r.lineCount(), r.secondRequired(), r.status(), r.createdAt(), r.createdBy(), r.approvedBy(),
				r.approvedAt(), r.secondApprovedBy(), r.secondApprovedAt(), r.paidBy(), r.paidAt(), r.reference(), r.rejectedBy(), r.rejectedAt(),
				r.rejectReason(), r.failedBy(), r.failedAt(), r.failReason(), available);
	}

	/** The school's view: the money, the states and when; never who in platform finance acted, never the balance check. */
	static PayoutView schoolView(Row r) {
		return new PayoutView(r.id(), r.schoolId(), r.schoolName(), r.accountId(), SchoolPayoutAccounts.masked(r.last4()), r.bankName(), r.country(),
				r.currency(), r.amount(), r.cutoffAt(), r.lineCount(), r.secondRequired() && r.approvedAt() != null, r.status(), r.createdAt(), null, null,
				r.approvedAt(), null, r.secondApprovedAt(), null, r.paidAt(), r.reference(), null, r.rejectedAt(), r.rejectReason(), null, r.failedAt(),
				r.failReason(), null);
	}

	Row find(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " where p.id = :id").param("id", id).query(SchoolPayouts::row).optional()
			.orElseThrow(() -> ApiException.notFound("settlement.payout_not_found"));
	}

	/** The module's lock order: the school's settlement lock first, then the payout's row. */
	private Row lock(UUID id) {
		UUID school = this.jdbc.sql("select school_id from school_payouts where id = :id")
			.param("id", id)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("settlement.payout_not_found"));
		this.ledger.lock(school);
		this.jdbc.sql("select id from school_payouts where id = :id for update").param("id", id).query(UUID.class).single();
		return find(id);
	}

	private void writeLimit(CurrentUser user) {
		this.limiter.consume("settlement-payout-write", user.userId().toString(), 300, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private static void requireNotOwn(CurrentUser user, UUID accountRegisteredBy) {
		if (user.userId().equals(accountRegisteredBy)) {
			throw ApiException.conflict("settlement.payout_own");
		}
	}

	private void audited(String action, Row r, String reason) {
		AuditEntry entry = AuditEntry.of("settlements.payout." + action, AuditOutcome.SUCCESS).target("school_payout", r.id()).school(r.schoolId());
		if (reason != null) {
			entry = entry.metadata("reason", reason);
		}
		this.audit.record(entry);
	}

	private void move(Row r, String sets, java.util.function.Consumer<JdbcClient.StatementSpec> params) {
		JdbcClient.StatementSpec spec = this.jdbc.sql("update school_payouts set " + sets + ", updated_at = now(), version = version + 1 where id = :id")
			.param("id", r.id());
		params.accept(spec);
		spec.update();
	}

	private void releaseLines(UUID payoutId, Instant now) {
		this.jdbc.sql("update school_payout_lines set released_at = :now where payout_id = :p and released_at is null")
			.param("now", SettlementLedger.ts(now))
			.param("p", payoutId)
			.update();
	}

	// --- platform finance: create and decide ---------------------------------------------------------------

	/** Prepares a payout of the school's available balance up to the cut-off (default now). */
	public PayoutView create(CurrentUser user, PayoutCreateRequest req) {
		UUID schoolId = req.schoolId();
		TenantDirectory.SchoolRef school = this.directory.school(schoolId).orElseThrow(() -> ApiException.notFound("settlement.school_not_found"));
		this.settings.requireEnabled(schoolId);
		writeLimit(user);
		Instant now = this.clock.instant();
		Instant cutoff = (req.cutoffAt() == null) ? now : req.cutoffAt();
		if (cutoff.isAfter(now)) {
			throw ApiException.badRequest("settlement.cutoff_invalid");
		}
		this.ledger.lock(schoolId);
		boolean open = this.jdbc.sql("select exists (select 1 from school_payouts where school_id = :s and status in ('CREATED', 'UNDER_REVIEW', 'APPROVED'))")
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (open) {
			throw ApiException.conflict("settlement.payout_open_exists");
		}
		record Account(UUID id, String status, UUID createdBy) {
		}
		Account account = this.jdbc.sql("select id, status, created_by from school_payout_accounts where school_id = :s and replaced_at is null")
			.param("s", schoolId)
			.query((rs, i) -> new Account(Rows.uuid(rs, "id"), rs.getString("status"), Rows.uuid(rs, "created_by")))
			.optional()
			.filter((a) -> "VERIFIED".equals(a.status()))
			.orElseThrow(() -> ApiException.conflict("settlement.account_unverified"));
		requireNotOwn(user, account.createdBy());
		String currency = this.settings.currencyOf(schoolId);
		UUID id = Ids.newId();
		// One statement, one snapshot: the entries picked, the payout's amount and line count, and its lines can never disagree (a credit
		// committed meanwhile is simply left for the next payout).
		record Written(int payouts, int lines) {
		}
		Written written;
		try {
			written = this.jdbc.sql("""
					with picked as (
					  select e.id, e.amount_minor from school_settlement_entries e
					   where e.school_id = :s and e.currency_code = :c and e.entry_type in (:side) and e.available_at <= :cutoff
					     and not exists (select 1 from school_payout_lines l where l.entry_id = e.id and l.released_at is null)),
					payout as (
					  insert into school_payouts (id, school_id, account_id, account_registered_by, country_code, currency_code, amount_minor, cutoff_at,
					                              line_count, second_approval_required, created_by, created_at)
					  select :id, :s, :a, :reg, :country, :c, sum(amount_minor), :cutoff, count(*), sum(amount_minor) > :threshold, :by, :now from picked
					  having count(*) > 0 and sum(amount_minor) > 0
					  returning id),
					lines as (
					  insert into school_payout_lines (payout_id, entry_id, school_id)
					  select :id, p.id, :s from picked p where exists (select 1 from payout)
					  returning entry_id)
					select (select count(*) from payout) as payouts, (select count(*) from lines) as lines""")
				.param("id", id)
				.param("s", schoolId)
				.param("a", account.id())
				.param("reg", account.createdBy())
				.param("country", school.countryCode())
				.param("c", currency)
				.param("side", SettlementLedger.PAYMENT_SIDE)
				.param("cutoff", SettlementLedger.ts(cutoff))
				.param("threshold", this.settings.secondApprovalMinor(school.countryCode()))
				.param("by", user.userId())
				.param("now", SettlementLedger.ts(now))
				.query((rs, i) -> new Written(rs.getInt("payouts"), rs.getInt("lines")))
				.single();
		}
		catch (DuplicateKeyException ex) {
			// the partial unique indexes: another payout of the school won the race
			throw ApiException.conflict("settlement.payout_open_exists");
		}
		if (written.payouts() == 0) {
			throw ApiException.conflict("settlement.nothing_to_pay");
		}
		Row r = find(id);
		long available = this.ledger.available(schoolId, currency);
		if (r.amount() > available) {
			// a reversal not yet covered (after the cut-off) takes more than the statement gives: nothing is written
			throw ApiException.conflict("settlement.payout_exceeds_balance").with("availableMinor", Math.max(0, available));
		}
		audited("create", r, null);
		return financeView(r, available);
	}

	private void requireFits(Row r) {
		if (!"VERIFIED".equals(r.accountStatus()) || r.accountReplaced()) {
			throw ApiException.conflict("settlement.account_unverified");
		}
		long available = this.ledger.available(r.schoolId(), r.currency());
		if (r.amount() > available) {
			throw ApiException.conflict("settlement.payout_exceeds_balance").with("availableMinor", Math.max(0, available));
		}
	}

	/** The first approval. When the payout needs two, it moves to UNDER_REVIEW until a different person gives the second. */
	public PayoutView approve(CurrentUser user, UUID id) {
		writeLimit(user);
		Row r = lock(id);
		requireNotOwn(user, r.accountRegisteredBy());
		if (r.status() != PayoutStatus.CREATED) {
			throw ApiException.conflict("settlement.payout_invalid_state");
		}
		this.settings.requireEnabled(r.schoolId());
		requireFits(r);
		String next = r.secondRequired() ? "UNDER_REVIEW" : "APPROVED";
		move(r, "status = :st, approved_by = :by, approved_at = :now",
				(s) -> s.param("st", next).param("by", user.userId()).param("now", SettlementLedger.ts(this.clock.instant())));
		audited("approve", r, null);
		return get(id);
	}

	/** The second approval of a payout above the threshold, by a finance person other than the first approver. */
	public PayoutView secondApprove(CurrentUser user, UUID id) {
		writeLimit(user);
		Row r = lock(id);
		requireNotOwn(user, r.accountRegisteredBy());
		if (!r.secondRequired() || r.status() != PayoutStatus.UNDER_REVIEW || r.approvedBy() == null) {
			throw ApiException.conflict("settlement.payout_invalid_state");
		}
		if (Objects.equals(user.userId(), r.approvedBy())) {
			throw ApiException.conflict("settlement.payout_second_person");
		}
		this.settings.requireEnabled(r.schoolId());
		requireFits(r);
		move(r, "status = 'APPROVED', second_approved_by = :by, second_approved_at = :now",
				(s) -> s.param("by", user.userId()).param("now", SettlementLedger.ts(this.clock.instant())));
		audited("second_approve", r, null);
		return get(id);
	}

	/**
	 * Rejected before money moved (from CREATED, UNDER_REVIEW or APPROVED): the entries it covered are released for a later payout. An APPROVED
	 * payout may have been transferred already, so it is rejected only with {@code NOT_TRANSFERRED}. The school is not told (it did not ask).
	 */
	public PayoutView reject(CurrentUser user, UUID id, PayoutRejectReason reason) {
		writeLimit(user);
		Row r = lock(id);
		requireNotOwn(user, r.accountRegisteredBy());
		if (!r.status().open()) {
			throw ApiException.conflict("settlement.payout_invalid_state");
		}
		if (r.status() == PayoutStatus.APPROVED && reason != PayoutRejectReason.NOT_TRANSFERRED) {
			throw ApiException.badRequest("settlement.payout_reject_reason_invalid");
		}
		Instant now = this.clock.instant();
		move(r, "status = 'REJECTED', rejected_by = :by, rejected_at = :now, reject_reason_code = :r",
				(s) -> s.param("by", user.userId()).param("now", SettlementLedger.ts(now)).param("r", reason.name()));
		releaseLines(r.id(), now);
		audited("reject", r, reason.name());
		return get(id);
	}

	/**
	 * The transfer was made outside the system: PAID with its reference and the {@code PAYOUT} ledger entry, in one transaction. Always
	 * recordable from APPROVED: no balance check and no switch here.
	 */
	public PayoutView markPaid(CurrentUser user, UUID id, String transferReference) {
		String reference = (transferReference == null) ? "" : transferReference.strip();
		if (reference.isEmpty() || !REFERENCE.matcher(reference).matches()) {
			throw ApiException.badRequest("settlement.payout_reference_invalid");
		}
		writeLimit(user);
		Row r = lock(id);
		requireNotOwn(user, r.accountRegisteredBy());
		if (r.status() != PayoutStatus.APPROVED) {
			throw ApiException.conflict("settlement.payout_invalid_state");
		}
		Instant now = this.clock.instant();
		move(r, "status = 'PAID', paid_by = :by, paid_at = :now, transfer_reference = :ref",
				(s) -> s.param("by", user.userId()).param("now", SettlementLedger.ts(now)).param("ref", reference));
		this.ledger.payoutEntry(r.schoolId(), r.id(), "PAYOUT", r.amount(), r.currency(), now);
		audited("paid", r, null);
		this.notices.payout(r.schoolId(), r.id(), SettlementNotices.PAID);
		return get(id);
	}

	/** A recorded transfer came back: FAILED, the {@code PAYOUT_RETURNED} entry, and the entries it covered owed again. */
	public PayoutView markFailed(CurrentUser user, UUID id, PayoutFailReason reason) {
		writeLimit(user);
		Row r = lock(id);
		requireNotOwn(user, r.accountRegisteredBy());
		if (r.status() != PayoutStatus.PAID) {
			throw ApiException.conflict("settlement.payout_invalid_state");
		}
		Instant now = this.clock.instant();
		move(r, "status = 'FAILED', failed_by = :by, failed_at = :now, fail_reason_code = :r",
				(s) -> s.param("by", user.userId()).param("now", SettlementLedger.ts(now)).param("r", reason.name()));
		this.ledger.payoutEntry(r.schoolId(), r.id(), "PAYOUT_RETURNED", r.amount(), r.currency(), now);
		releaseLines(r.id(), now);
		if (reason == PayoutFailReason.WRONG_ACCOUNT || reason == PayoutFailReason.ACCOUNT_CLOSED) {
			this.accounts.unverify(r.accountId());
		}
		audited("failed", r, reason.name());
		this.notices.payout(r.schoolId(), r.id(), SettlementNotices.FAILED);
		return get(id);
	}

	// --- reads ---------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public PayoutView get(UUID id) {
		Row r = find(id);
		return financeView(r, r.status().open() ? this.ledger.available(r.schoolId(), r.currency()) : null);
	}

	/** Platform finance's queue: oldest first; or one school's, newest first for the school (its own view). */
	@Transactional(readOnly = true)
	public CursorPage<PayoutView> list(PayoutStatus status, UUID schoolId, String cursor, Integer limit, boolean schoolSide) {
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		String keyset = schoolSide ? "(p.created_at, p.id) < (:at, :after)" : "(p.created_at, p.id) > (:at, :after)";
		String order = schoolSide ? "p.created_at desc, p.id desc" : "p.created_at, p.id";
		List<Row> found = this.jdbc.sql("select " + COLUMNS + " where (cast(:st as text) is null or p.status = :st) "
				+ "and (cast(:s as uuid) is null or p.school_id = :s) and (cast(:at as timestamptz) is null or " + keyset + ") order by " + order
				+ " limit :n")
			.param("st", (status == null) ? null : status.name())
			.param("s", schoolId)
			.param("at", SettlementLedger.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query(SchoolPayouts::row)
			.list();
		List<PayoutView> rows = found.stream()
			.map((r) -> schoolSide ? schoolView(r)
					: financeView(r, r.status().open() ? this.ledger.available(r.schoolId(), r.currency()) : null))
			.toList();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.createdAt().toString(), v.id().toString()));
	}

	/** The statement of a payout: the entries it covers (released lines of a rejected or failed payout included), oldest first. */
	@Transactional(readOnly = true)
	public CursorPage<LineView> lines(UUID payoutId, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		// a text block's first-line indentation is stripped: the separator is an ordinary string
		List<LineView> rows = this.jdbc.sql(LINES + " " + """
				where l.payout_id = :p and (cast(:at as timestamptz) is null or (e.occurred_at, e.id) > (:at, :after))
				 order by e.occurred_at, e.id limit :n""")
			.param("p", payoutId)
			.param("at", SettlementLedger.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query(SchoolPayouts::line)
			.list();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.occurredAt().toString(), v.entryId().toString()));
	}

	/** Every line of a payout (for its CSV), oldest first. */
	List<LineView> allLines(UUID payoutId) {
		return this.jdbc.sql(LINES + " where l.payout_id = :p order by e.occurred_at, e.id").param("p", payoutId).query(SchoolPayouts::line).list();
	}

	/** Receipt numbers are the school's own (fees): read here, never copied into the ledger. */
	private static final String LINES = """
			select e.id, e.entry_type, e.amount_minor, e.currency_code, e.payment_id, e.occurred_at, e.available_at,
			       (select r.receipt_no from receipts r where r.payment_id = e.payment_id) as receipt_no
			  from school_payout_lines l join school_settlement_entries e on e.id = l.entry_id""";

	private static LineView line(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new LineView(Rows.uuid(rs, "id"), EntryType.valueOf(rs.getString("entry_type")), rs.getLong("amount_minor"),
				rs.getString("currency_code").trim(), Rows.uuid(rs, "payment_id"), rs.getString("receipt_no"), Rows.instant(rs, "occurred_at"),
				Rows.instant(rs, "available_at"));
	}

}
