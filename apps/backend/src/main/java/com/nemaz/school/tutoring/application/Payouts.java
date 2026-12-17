package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutCreateRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutFailReason;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutRejectReason;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutStatus;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutView;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tutor payouts (M49, docs/Tutor_Marketplace.md 5, 6.5; D60): <b>recorded transfers</b>. The tutor asks; platform finance
 * ({@code platform.tutoring.finance}) reviews, approves (a second, different finance person above
 * {@code tutoring.payout_second_approval_minor}), makes the transfer outside the system and records it as PAID with its reference;
 * REJECTED releases the amount; FAILED after PAID (the money came back) credits it again. No provider payout API is called.
 * <ul>
 * <li><b>No double spending.</b> The available balance is the ledger's sum ({@link TutorWallet#available}) <b>less the open requests</b>
 * (computed, nothing is reserved in the ledger), read under the tutor's wallet lock ({@link TutorWallet#lock}), which every debit of the
 * available balance also takes (a refund after release, a payout). There is at most one open request per tutor (a partial unique index:
 * the loser of two racing requests is 409). The ledger is written only when money moved: {@code PAYOUT} at PAID, {@code PAYOUT_RETURNED} at
 * FAILED, once per request each.</li>
 * <li><b>Re-checked when money is committed:</b> approving and marking PAID ask again that the amount fits the available balance (a
 * refund after release may have taken it meanwhile: 409 {@code tutoring.payout_exceeds_balance}; finance rejects it). A negative available
 * balance blocks new requests until it is earned back.</li>
 * <li><b>People.</b> Nobody acts on their own payout (409 {@code tutoring.payout_own}; CHECK too); the second approver differs from the
 * first (409 {@code tutoring.payout_second_person}; CHECK too). The tutor's account must be VERIFIED when asking, approving and paying.</li>
 * <li><b>States</b> (the trigger refuses any other move): REQUESTED → UNDER_REVIEW | APPROVED | REJECTED; UNDER_REVIEW → APPROVED |
 * REJECTED; APPROVED → PAID | REJECTED; PAID → FAILED; REQUESTED → WITHDRAWN (the tutor takes their own request back, only while nobody at
 * finance has acted on it: {@link #withdraw}). A first approval of a request that needs two leaves it UNDER_REVIEW.</li>
 * <li>Audit rows carry ids, codes and amounts (never an account number or a transfer reference); notices are generic (no amount).</li>
 * </ul>
 */
@Service
@Transactional
public class Payouts {

	private static final String RATE_CODE = "tutoring.rate_limited";

	private static final java.util.regex.Pattern REFERENCE = java.util.regex.Pattern.compile("^[A-Za-z0-9 ._/#:-]{1,100}$");

	private final JdbcClient jdbc;

	private final TutorWallet wallet;

	private final TutorContacts tutors;

	private final GroupClassOffering offering;

	private final SettingsService settings;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final PayoutNotices notices;

	private final Clock clock;

	private final PayoutAccounts accounts;

	Payouts(JdbcClient jdbc, TutorWallet wallet, TutorContacts tutors, GroupClassOffering offering, SettingsService settings, RateLimiter limiter,
			AuditLog audit, PayoutNotices notices, Clock clock, PayoutAccounts accounts) {
		this.accounts = accounts;
		this.jdbc = jdbc;
		this.wallet = wallet;
		this.tutors = tutors;
		this.offering = offering;
		this.settings = settings;
		this.limiter = limiter;
		this.audit = audit;
		this.notices = notices;
		this.clock = clock;
	}

	// --- settings ------------------------------------------------------------------------------------

	long minimumMinor(String country) {
		return this.settings.getObject("tutoring.payout_min_minor", SettingScope.country(country), Long.class).orElse(0L);
	}

	long secondApprovalMinor(String country) {
		return this.settings.getObject("tutoring.payout_second_approval_minor", SettingScope.country(country), Long.class).orElse(0L);
	}

	// --- rows ----------------------------------------------------------------------------------------

	record Row(UUID id, UUID tutorId, UUID accountId, String last4, String methodName, String accountStatus, boolean accountRemoved, String country,
			long amount, String currency, PayoutStatus status, boolean secondRequired, Instant requestedAt, UUID reviewedBy, Instant reviewedAt,
			UUID approvedBy, Instant approvedAt, UUID secondApprovedBy, Instant secondApprovedAt, UUID paidBy, Instant paidAt, String reference,
			UUID rejectedBy, Instant rejectedAt, String rejectReason, UUID failedBy, Instant failedAt, String failReason, Instant withdrawnAt) {
	}

	private static final String COLUMNS = """
			r.id, r.tutor_id, r.account_id, a.account_last4, m.name as method_name, a.status as account_status, (a.removed_at is not null) as account_removed,
			r.country_code, r.amount_minor, r.currency_code, r.status, r.second_approval_required, r.requested_at, r.reviewed_by, r.reviewed_at,
			r.approved_by, r.approved_at, r.second_approved_by, r.second_approved_at, r.paid_by, r.paid_at, r.transfer_reference, r.rejected_by,
			r.rejected_at, r.reject_reason_code, r.failed_by, r.failed_at, r.fail_reason_code, r.withdrawn_at
			  from tutor_payout_requests r join tutor_payout_accounts a on a.id = r.account_id join tutor_payout_methods m on m.code = a.method_code""";

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "account_id"), rs.getString("account_last4"), rs.getString("method_name"),
				rs.getString("account_status"), rs.getBoolean("account_removed"), rs.getString("country_code").trim(), rs.getLong("amount_minor"),
				rs.getString("currency_code").trim(), PayoutStatus.valueOf(rs.getString("status")), rs.getBoolean("second_approval_required"),
				Rows.instant(rs, "requested_at"), Rows.uuid(rs, "reviewed_by"), Rows.instant(rs, "reviewed_at"), Rows.uuid(rs, "approved_by"),
				Rows.instant(rs, "approved_at"), Rows.uuid(rs, "second_approved_by"), Rows.instant(rs, "second_approved_at"), Rows.uuid(rs, "paid_by"),
				Rows.instant(rs, "paid_at"), rs.getString("transfer_reference"), Rows.uuid(rs, "rejected_by"), Rows.instant(rs, "rejected_at"),
				rs.getString("reject_reason_code"), Rows.uuid(rs, "failed_by"), Rows.instant(rs, "failed_at"), rs.getString("fail_reason_code"),
				Rows.instant(rs, "withdrawn_at"));
	}

	/**
	 * The tutor's own view: the money and the states, never who in platform finance acted (staff ids are left out). The second-approval flag
	 * is shown only once a first approval was given (before that it would tell a tutor, by asking and withdrawing, where the threshold is).
	 */
	private static PayoutView tutorView(Row r) {
		return new PayoutView(r.id(), r.tutorId(), r.accountId(), PayoutAccounts.masked(r.last4()), r.methodName(), r.country(), r.amount(), r.currency(),
				r.status(), r.secondRequired() && r.approvedAt() != null, r.requestedAt(), null, r.reviewedAt(), null, r.approvedAt(), null, r.secondApprovedAt(), null, r.paidAt(),
				r.reference(), null, r.rejectedAt(), r.rejectReason(), null, r.failedAt(), r.failReason(), r.withdrawnAt(), null);
	}

	private static PayoutView view(Row r, Long available) {
		return new PayoutView(r.id(), r.tutorId(), r.accountId(), PayoutAccounts.masked(r.last4()), r.methodName(), r.country(), r.amount(), r.currency(),
				r.status(), r.secondRequired(), r.requestedAt(), r.reviewedBy(), r.reviewedAt(), r.approvedBy(), r.approvedAt(), r.secondApprovedBy(),
				r.secondApprovedAt(), r.paidBy(), r.paidAt(), r.reference(), r.rejectedBy(), r.rejectedAt(), r.rejectReason(), r.failedBy(), r.failedAt(),
				r.failReason(), r.withdrawnAt(), available);
	}

	private Row find(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " where r.id = :id").param("id", id).query(Payouts::row).optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.payout_not_found"));
	}

	/** Locks the request row, then the tutor's wallet (the module's order: the row first, the wallet last). */
	private Row lock(UUID id) {
		UUID tutor = this.jdbc.sql("select tutor_id from tutor_payout_requests where id = :id for update")
			.param("id", id)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.payout_not_found"));
		this.wallet.lock(tutor);
		return find(id);
	}

	/** Open requests of the tutor in the currency, except {@code except}. */
	private long openAmount(UUID tutorId, String currency, UUID except) {
		return this.jdbc.sql("""
				select coalesce(sum(amount_minor), 0) from tutor_payout_requests
				 where tutor_id = :t and currency_code = :c and status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED')
				   and (cast(:x as uuid) is null or id <> :x)""")
			.param("t", tutorId)
			.param("c", currency)
			.param("x", except)
			.query(Long.class)
			.single();
	}

	/** What may still be paid out in the currency: the ledger's available balance less the open requests (other than {@code except}). */
	private long spendable(UUID tutorId, String currency, UUID except) {
		return this.wallet.available(tutorId, currency) - openAmount(tutorId, currency, except);
	}

	// --- the tutor -----------------------------------------------------------------------------------

	private String requireTutorCountry(CurrentUser user) {
		if (!this.tutors.isTutor(user.userId())) {
			throw ApiException.notFound("tutor.profile_not_found");
		}
		return this.offering.basics(user.userId()).map(GroupClassOffering.TutorBasics::countryCode)
			.orElseThrow(() -> ApiException.notFound("tutor.profile_not_found"));
	}

	@Transactional(readOnly = true)
	public CursorPage<PayoutView> mine(CurrentUser user, String cursor, Integer limit) {
		requireTutorCountry(user);
		return page(null, user.userId(), null, cursor, limit, false, true);
	}

	@Transactional(readOnly = true)
	public PayoutView mineOne(CurrentUser user, UUID id) {
		requireTutorCountry(user);
		Row r = find(id);
		if (!r.tutorId().equals(user.userId())) {
			throw ApiException.notFound("tutoring.payout_not_found");
		}
		return tutorView(r);
	}

	/** The currency, the minimum and what may be asked for now, so the tutor's screen need not learn them from a refusal. */
	@Transactional(readOnly = true)
	public PayoutModels.PayoutTermsView terms(CurrentUser user) {
		String country = requireTutorCountry(user);
		this.limiter.consume("tutoring-payout-read", user.userId().toString(), 120, Duration.ofMinutes(10), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		String currency = this.offering.basics(user.userId()).map(GroupClassOffering.TutorBasics::currencyCode).orElseThrow(() -> ApiException.notFound("tutor.profile_not_found"));
		return new PayoutModels.PayoutTermsView(country, currency, minimumMinor(country), Math.max(0, spendable(user.userId(), currency, null)));
	}

	/** The tutor asks for a payout (one open at a time, to a verified account, at least the minimum, at most what may be paid out). */
	public PayoutView request(CurrentUser user, PayoutCreateRequest req) {
		String country = requireTutorCountry(user);
		// the minimum and the second-approval amount are per country, in its currency: a payout is only in that currency
		String currency = this.offering.basics(user.userId()).map(GroupClassOffering.TutorBasics::currencyCode).orElse(null);
		if (!req.currencyCode().equals(currency)) {
			throw ApiException.unprocessable("tutoring.payout_currency_invalid");
		}
		this.limiter.consume("tutoring-payout-write", user.userId().toString(), 30, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		UUID tutorId = user.userId();
		record Account(UUID tutorId, String status, boolean removed) {
		}
		Account account = this.jdbc.sql("select tutor_id, status, removed_at is not null as removed from tutor_payout_accounts where id = :id for share")
			.param("id", req.accountId())
			.query((rs, i) -> new Account(Rows.uuid(rs, "tutor_id"), rs.getString("status"), rs.getBoolean("removed")))
			.optional()
			.filter((a) -> a.tutorId().equals(tutorId) && !a.removed())
			.orElseThrow(() -> ApiException.notFound("tutoring.payout_account_not_found"));
		if (!"VERIFIED".equals(account.status())) {
			throw ApiException.conflict("tutoring.payout_account_unverified");
		}
		if (req.amountMinor() < minimumMinor(country)) {
			throw ApiException.unprocessable("tutoring.payout_below_minimum").with("minimumMinor", minimumMinor(country));
		}
		this.wallet.lock(tutorId);
		boolean open = this.jdbc.sql("select exists (select 1 from tutor_payout_requests where tutor_id = :t and status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED'))")
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
		if (open) {
			throw ApiException.conflict("tutoring.payout_open_exists");
		}
		long available = spendable(tutorId, req.currencyCode(), null);
		if (req.amountMinor() > available) {
			throw ApiException.conflict("tutoring.payout_exceeds_balance").with("availableMinor", Math.max(0, available));
		}
		UUID id = com.nemaz.school.common.id.Ids.newId();
		try {
			this.jdbc.sql("""
					insert into tutor_payout_requests (id, tutor_id, account_id, country_code, amount_minor, currency_code, second_approval_required, requested_at)
					values (:id, :t, :a, :c, :amount, :cur, :second, :now)""")
				.param("id", id)
				.param("t", tutorId)
				.param("a", req.accountId())
				.param("c", country)
				.param("amount", req.amountMinor())
				.param("cur", req.currencyCode())
				.param("second", req.amountMinor() > secondApprovalMinor(country))
				.param("now", BookingStore.ts(this.clock.instant()))
				.update();
		}
		catch (DuplicateKeyException ex) {
			// the partial unique index: another request of the tutor won the race
			throw ApiException.conflict("tutoring.payout_open_exists");
		}
		this.audit.record(AuditEntry.of("tutoring.payout.request", AuditOutcome.SUCCESS)
			.target("tutor_payout_request", id)
			.metadata("amountMinor", req.amountMinor())
			.metadata("currency", req.currencyCode()));
		return tutorView(find(id));
	}

	/**
	 * The tutor takes their own request back, only while it is REQUESTED (once a finance person has taken it into review or approved it, the tutor
	 * asks finance to reject it). Under the request's row lock and the tutor's wallet lock, so against finance's approval exactly one wins (the
	 * loser is 409 {@code tutoring.payout_invalid_state}). No ledger effect (the ledger is written only at PAID and FAILED): the amount is simply
	 * no longer open. Someone else's request is 404 like an unknown one. A repeated call on a withdrawn request answers it unchanged (the answer
	 * to the first call may have been lost). Nobody is notified (the tutor acted); the audit row carries ids, the amount and the currency.
	 */
	public PayoutView withdraw(CurrentUser user, UUID id) {
		requireTutorCountry(user);
		if (!find(id).tutorId().equals(user.userId())) {
			throw ApiException.notFound("tutoring.payout_not_found");
		}
		this.limiter.consume("tutoring-payout-write", user.userId().toString(), 30, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Row r = lock(id);
		if (r.status() == PayoutStatus.WITHDRAWN) {
			return tutorView(r);
		}
		if (r.status() != PayoutStatus.REQUESTED) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		move(r, "status = 'WITHDRAWN', withdrawn_at = :now", (s) -> s.param("now", BookingStore.ts(this.clock.instant())));
		audited("withdraw", r, null);
		return tutorView(find(id));
	}

	// --- finance -------------------------------------------------------------------------------------

	private CursorPage<PayoutView> page(PayoutStatus status, UUID tutorId, String currency, String cursor, Integer limit, boolean withAvailable,
			boolean newestFirst) {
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
		String keyset = newestFirst ? "(r.requested_at, r.id) < (:at, :after)" : "(r.requested_at, r.id) > (:at, :after)";
		String order = newestFirst ? "r.requested_at desc, r.id desc" : "r.requested_at, r.id";
		List<Row> found = this.jdbc.sql("select " + COLUMNS + " where (cast(:st as text) is null or r.status = :st) "
				+ "and (cast(:t as uuid) is null or r.tutor_id = :t) and (cast(:cur as text) is null or r.currency_code = :cur) "
				+ "and (cast(:at as timestamptz) is null or " + keyset + ") order by " + order + " limit :n")
			.param("st", (status == null) ? null : status.name())
			.param("t", tutorId)
			.param("cur", currency)
			.param("at", BookingStore.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query(Payouts::row)
			.list();
		List<PayoutView> rows;
		if (!withAvailable) {
			rows = found.stream().map(Payouts::tutorView).toList();
		}
		else {
			java.util.Map<String, Long> spendable = spendableOf(found.stream().filter((r) -> r.status().open()).map(Row::tutorId).distinct().toList());
			rows = found.stream()
				.map((r) -> view(r, r.status().open()
						? spendable.getOrDefault(r.tutorId() + "/" + r.currency(), 0L) + r.amount() : null))
				.toList();
		}
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.requestedAt().toString(), v.id().toString()));
	}

	/**
	 * For a page of the queue, in one query: per tutor and currency, the ledger's available balance less <b>all</b> open requests (the
	 * caller adds back the row's own amount, so each open row shows what may be paid besides the others).
	 */
	private java.util.Map<String, Long> spendableOf(List<UUID> tutors) {
		java.util.Map<String, Long> out = new java.util.HashMap<>();
		if (tutors.isEmpty()) {
			return out;
		}
		this.jdbc.sql("""
				select t.tutor_id, t.currency_code, sum(t.amount) as spendable from (
				  select tutor_id, currency_code,
				         case entry_type when 'EARNING_RELEASED' then amount_minor when 'PAYOUT_RETURNED' then amount_minor
				                         when 'PAYOUT' then -amount_minor when 'REVERSAL' then case when from_released then -amount_minor else 0 end
				                         else 0 end as amount
				    from tutor_wallet_entries where tutor_id in (:t)
				  union all
				  select tutor_id, currency_code, -amount_minor from tutor_payout_requests
				   where tutor_id in (:t) and status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED')) t
				 group by t.tutor_id, t.currency_code""")
			.param("t", tutors)
			.query((rs, i) -> out.put(Rows.uuid(rs, "tutor_id") + "/" + rs.getString("currency_code").trim(), rs.getLong("spendable")))
			.list();
		return out;
	}

	/** The queue for finance: oldest first, with what each tutor may still be paid out beside each open request. */
	@Transactional(readOnly = true)
	public CursorPage<PayoutView> list(PayoutStatus status, UUID tutorId, String currency, String cursor, Integer limit) {
		return page(status, tutorId, currency, cursor, limit, true, false);
	}

	@Transactional(readOnly = true)
	public PayoutView get(UUID id) {
		Row r = find(id);
		return view(r, r.status().open() ? spendable(r.tutorId(), r.currency(), r.id()) : null);
	}

	private static void requireNotOwn(CurrentUser user, Row r) {
		if (user.userId().equals(r.tutorId())) {
			throw ApiException.conflict("tutoring.payout_own");
		}
	}

	private void requireFits(Row r) {
		if (!"VERIFIED".equals(r.accountStatus()) || r.accountRemoved()) {
			throw ApiException.conflict("tutoring.payout_account_unverified");
		}
		long available = spendable(r.tutorId(), r.currency(), r.id());
		if (r.amount() > available) {
			throw ApiException.conflict("tutoring.payout_exceeds_balance").with("availableMinor", Math.max(0, available));
		}
	}

	private void move(Row r, String sets, java.util.function.Consumer<JdbcClient.StatementSpec> params) {
		JdbcClient.StatementSpec spec = this.jdbc.sql("update tutor_payout_requests set " + sets + ", version = version + 1 where id = :id").param("id", r.id());
		params.accept(spec);
		spec.update();
	}

	private void audited(String action, Row r, String reason) {
		AuditEntry entry = AuditEntry.of("tutoring.payout." + action, AuditOutcome.SUCCESS)
			.target("tutor_payout_request", r.id())
			.metadata("tutor", r.tutorId().toString())
			.metadata("amountMinor", r.amount())
			.metadata("currency", r.currency());
		if (reason != null) {
			entry = entry.metadata("reason", reason);
		}
		this.audit.record(entry);
	}

	/** A finance person takes a REQUESTED payout into review. */
	public PayoutView review(CurrentUser user, UUID id) {
		Row r = lock(id);
		requireNotOwn(user, r);
		if (r.status() != PayoutStatus.REQUESTED) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		move(r, "status = 'UNDER_REVIEW', reviewed_by = :by, reviewed_at = :now",
				(s) -> s.param("by", user.userId()).param("now", BookingStore.ts(this.clock.instant())));
		audited("review", r, null);
		return get(id);
	}

	/**
	 * The first approval. When the request needs two, it stays UNDER_REVIEW until a different finance person gives the second
	 * ({@link #secondApprove}); otherwise it is APPROVED.
	 */
	public PayoutView approve(CurrentUser user, UUID id) {
		Row r = lock(id);
		requireNotOwn(user, r);
		if ((r.status() != PayoutStatus.REQUESTED && r.status() != PayoutStatus.UNDER_REVIEW) || r.approvedBy() != null) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		requireFits(r);
		Instant now = this.clock.instant();
		String next = r.secondRequired() ? "UNDER_REVIEW" : "APPROVED";
		move(r, "status = :st, approved_by = :by, approved_at = :now, reviewed_by = coalesce(reviewed_by, :by), reviewed_at = coalesce(reviewed_at, :now)",
				(s) -> s.param("st", next).param("by", user.userId()).param("now", BookingStore.ts(now)));
		audited("approve", r, null);
		return get(id);
	}

	/** The second approval of a request above the threshold, by a finance person other than the first approver. */
	public PayoutView secondApprove(CurrentUser user, UUID id) {
		Row r = lock(id);
		requireNotOwn(user, r);
		if (!r.secondRequired() || r.status() != PayoutStatus.UNDER_REVIEW || r.approvedBy() == null) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		if (Objects.equals(user.userId(), r.approvedBy())) {
			throw ApiException.conflict("tutoring.payout_second_person");
		}
		requireFits(r);
		move(r, "status = 'APPROVED', second_approved_by = :by, second_approved_at = :now",
				(s) -> s.param("by", user.userId()).param("now", BookingStore.ts(this.clock.instant())));
		audited("second_approve", r, null);
		return get(id);
	}

	/**
	 * Rejected before money moved (from REQUESTED, UNDER_REVIEW or APPROVED): the amount is available again. An APPROVED request may have
	 * been transferred already, so it is rejected only with {@code NOT_TRANSFERRED} (400 {@code tutoring.payout_reject_reason_invalid}).
	 */
	public PayoutView reject(CurrentUser user, UUID id, PayoutRejectReason reason) {
		Row r = lock(id);
		requireNotOwn(user, r);
		if (!r.status().open()) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		if (r.status() == PayoutStatus.APPROVED && reason != PayoutRejectReason.NOT_TRANSFERRED) {
			throw ApiException.badRequest("tutoring.payout_reject_reason_invalid");
		}
		move(r, "status = 'REJECTED', rejected_by = :by, rejected_at = :now, reject_reason_code = :r",
				(s) -> s.param("by", user.userId()).param("now", BookingStore.ts(this.clock.instant())).param("r", reason.name()));
		audited("reject", r, reason.name());
		this.notices.payout(r.tutorId(), r.id(), PayoutNotices.REJECTED);
		return get(id);
	}

	/**
	 * The transfer was made outside the system: PAID with its reference and the {@code PAYOUT} ledger entry, in one transaction. A transfer
	 * that was made is <b>always</b> recordable from APPROVED: there is no balance check here (the balance was checked at the approvals; a
	 * refund after release since then makes the available balance negative, which blocks new requests until it is earned back).
	 */
	public PayoutView markPaid(CurrentUser user, UUID id, String transferReference) {
		String reference = (transferReference == null) ? "" : transferReference.strip();
		if (reference.isEmpty() || !REFERENCE.matcher(reference).matches()) {
			throw ApiException.badRequest("tutoring.payout_reference_invalid");
		}
		Row r = lock(id);
		requireNotOwn(user, r);
		if (r.status() != PayoutStatus.APPROVED) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		Instant now = this.clock.instant();
		move(r, "status = 'PAID', paid_by = :by, paid_at = :now, transfer_reference = :ref",
				(s) -> s.param("by", user.userId()).param("now", BookingStore.ts(now)).param("ref", reference));
		this.wallet.paidOut(r.tutorId(), r.id(), r.amount(), r.currency(), now);
		audited("paid", r, null);
		this.notices.payout(r.tutorId(), r.id(), PayoutNotices.PAID);
		return get(id);
	}

	/** A recorded transfer came back: FAILED and the {@code PAYOUT_RETURNED} entry (the amount is available again). */
	public PayoutView markFailed(CurrentUser user, UUID id, PayoutFailReason reason) {
		Row r = lock(id);
		requireNotOwn(user, r);
		if (r.status() != PayoutStatus.PAID) {
			throw ApiException.conflict("tutoring.payout_invalid_state");
		}
		Instant now = this.clock.instant();
		move(r, "status = 'FAILED', failed_by = :by, failed_at = :now, fail_reason_code = :r",
				(s) -> s.param("by", user.userId()).param("now", BookingStore.ts(now)).param("r", reason.name()));
		this.wallet.payoutReturned(r.tutorId(), r.id(), r.amount(), r.currency(), now);
		if (reason == PayoutFailReason.WRONG_ACCOUNT || reason == PayoutFailReason.ACCOUNT_CLOSED) {
			// the account cannot take money: finance checks it again before another payout goes to it
			this.accounts.unverify(r.accountId());
		}
		audited("failed", r, reason.name());
		this.notices.payout(r.tutorId(), r.id(), PayoutNotices.FAILED);
		return get(id);
	}

}
