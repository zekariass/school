package com.nemaz.school.settlements.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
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
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.settlements.application.SettlementModels.AccountNumberView;
import com.nemaz.school.settlements.application.SettlementModels.AccountRejectReason;
import com.nemaz.school.settlements.application.SettlementModels.AccountRequest;
import com.nemaz.school.settlements.application.SettlementModels.AccountStatus;
import com.nemaz.school.settlements.application.SettlementModels.AccountView;
import com.nemaz.school.system.RateLimiter;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where a school's payouts go (D46): one live bank account per school, registered by the school's finance people
 * ({@code school.fees.manage}) and checked by platform finance ({@code platform.school_payouts.manage}) before any payout may go to it.
 * <ul>
 * <li><b>The number is sealed</b> ({@link AccountNumberCipher}, bound to {@code school-payout-account:<id>:number}); only the last four
 * characters are kept in the clear, so every answer carries {@code ****1234}. It is read in full only by platform finance, once per call,
 * while the account is UNVERIFIED ({@link #revealNumber}: audited, rate limited, no-store), and never written to a log, an audit row, an
 * event, a notification or the idempotency store (registering is not idempotent: the store would keep the body).</li>
 * <li><b>A change is a new account</b>: registering replaces the live one (its holder and sealed number are erased; the bank and the last
 * four stay for the payouts made to it), starts UNVERIFIED and tells every finance person of the school (generic text). Refused while a
 * payout to the live account is open (409 {@code settlement.account_in_use}); the same number again is 409
 * {@code settlement.account_exists}.</li>
 * <li><b>Nobody checks an account they registered</b> (409 {@code settlement.account_own}; a CHECK too). A payout that came back with
 * WRONG_ACCOUNT or ACCOUNT_CLOSED sends the account back to UNVERIFIED.</li>
 * <li>Audit rows carry ids and codes: never the number, the last four, the bank or the holder.</li>
 * </ul>
 */
@Service
@Transactional
public class SchoolPayoutAccounts {

	private static final String RATE_CODE = "settlement.rate_limited";

	/** After normalising (spaces and dashes removed, upper case), a number is 4 to 34 letters and digits. */
	private static final Pattern ACCOUNT = Pattern.compile("^[A-Z0-9]{4,34}$");

	private final JdbcClient jdbc;

	private final AccountNumberCipher cipher;

	private final SchoolGate gate;

	private final SettlementSettings settings;

	private final SettlementLedger ledger;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final SettlementNotices notices;

	private final Clock clock;

	SchoolPayoutAccounts(JdbcClient jdbc, AccountNumberCipher cipher, SchoolGate gate, SettlementSettings settings, SettlementLedger ledger,
			RateLimiter limiter, AuditLog audit, SettlementNotices notices, Clock clock) {
		this.jdbc = jdbc;
		this.cipher = cipher;
		this.gate = gate;
		this.settings = settings;
		this.ledger = ledger;
		this.limiter = limiter;
		this.audit = audit;
		this.notices = notices;
		this.clock = clock;
	}

	static String masked(String last4) {
		return "****" + last4;
	}

	/** Spaces and dashes removed, upper case; null when nothing is left. */
	static String normalizedNumber(String raw) {
		if (raw == null) {
			return null;
		}
		String n = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
		return n.isEmpty() ? null : n;
	}

	static final String COLUMNS = """
			a.id, a.school_id, s.name as school_name, a.bank_name, a.holder_name, a.account_last4, a.status, a.reject_reason_code, a.verified_at,
			a.created_at from school_payout_accounts a join schools s on s.id = a.school_id""";

	static AccountView row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new AccountView(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("school_name"), rs.getString("bank_name"),
				rs.getString("holder_name"), masked(rs.getString("account_last4")), AccountStatus.valueOf(rs.getString("status")),
				rs.getString("reject_reason_code"), Rows.instant(rs, "verified_at"), Rows.instant(rs, "created_at"));
	}

	AccountView account(UUID accountId) {
		return this.jdbc.sql("select " + COLUMNS + " where a.id = :id")
			.param("id", accountId)
			.query(SchoolPayoutAccounts::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("settlement.account_not_found"));
	}

	/** The school's live account, if any. */
	java.util.Optional<AccountView> liveOf(UUID schoolId) {
		return this.jdbc.sql("select " + COLUMNS + " where a.school_id = :s and a.replaced_at is null")
			.param("s", schoolId)
			.query(SchoolPayoutAccounts::row)
			.optional();
	}

	// --- the school ----------------------------------------------------------------------------------

	/** Registers (or replaces) the school's payout account: UNVERIFIED until platform finance checks it. */
	public AccountView register(CurrentUser user, UUID schoolId, AccountRequest r) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_FEES_MANAGE);
		this.settings.requireEnabled(schoolId);
		this.limiter.consume("settlement-account-write", user.userId().toString(), 10, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		if (!this.cipher.available()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "settlement.encryption_unavailable");
		}
		String number = normalizedNumber(r.accountNumber());
		if (number == null || !ACCOUNT.matcher(number).matches()) {
			throw ApiException.badRequest("settlement.account_number_invalid");
		}
		String holder = PlainText.clean(r.holderName());
		if (holder == null || PlainText.length(holder) < 2 || PlainText.length(holder) > 100) {
			throw ApiException.badRequest("settlement.holder_invalid");
		}
		String bank = PlainText.clean(r.bankName());
		if (bank == null || PlainText.length(bank) < 2 || PlainText.length(bank) > 80) {
			throw ApiException.badRequest("settlement.bank_invalid");
		}
		// the school's settlement lock: an account change and a payout decision never interleave
		this.ledger.lock(schoolId);
		record Live(UUID id, String envelope) {
		}
		Live live = this.jdbc.sql("select id, account_envelope from school_payout_accounts where school_id = :s and replaced_at is null for update")
			.param("s", schoolId)
			.query((rs, i) -> new Live(Rows.uuid(rs, "id"), rs.getString("account_envelope")))
			.optional()
			.orElse(null);
		Instant now = this.clock.instant();
		if (live != null) {
			boolean inUse = this.jdbc.sql("""
					select exists (select 1 from school_payouts where account_id = :a and status in ('CREATED', 'UNDER_REVIEW', 'APPROVED'))""")
				.param("a", live.id())
				.query(Boolean.class)
				.single();
			if (inUse) {
				throw ApiException.conflict("settlement.account_in_use");
			}
			if (number.equals(this.cipher.decrypt(live.envelope(), AccountNumberCipher.contextOf(live.id())))) {
				throw ApiException.conflict("settlement.account_exists");
			}
			this.jdbc.sql("""
					update school_payout_accounts set holder_name = null, account_envelope = null, replaced_at = :now, updated_at = now(),
					       version = version + 1 where id = :id""")
				.param("now", SettlementLedger.ts(now))
				.param("id", live.id())
				.update();
		}
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into school_payout_accounts (id, school_id, bank_name, holder_name, account_envelope, account_last4, created_by, created_at)
					values (:id, :s, :b, :h, :e, :l, :by, :now)""")
				.param("id", id)
				.param("s", schoolId)
				.param("b", bank)
				.param("h", holder)
				.param("e", this.cipher.encrypt(number, AccountNumberCipher.contextOf(id)))
				.param("l", number.substring(number.length() - 4))
				.param("by", user.userId())
				.param("now", SettlementLedger.ts(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("settlement.account_in_use");
		}
		AuditEntry entry = AuditEntry.of("settlements.account.register", AuditOutcome.SUCCESS).target("school_payout_account", id).school(schoolId);
		if (live != null) {
			entry = entry.metadata("replaces", live.id().toString());
		}
		this.audit.record(entry);
		this.notices.accountChanged(schoolId, id, user.userId());
		return account(id);
	}

	// --- platform finance ----------------------------------------------------------------------------

	/** Live accounts by status (oldest first, keyset), for platform finance. */
	@Transactional(readOnly = true)
	public CursorPage<AccountView> list(AccountStatus status, UUID schoolId, String cursor, Integer limit) {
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
		List<AccountView> rows = this.jdbc.sql("select " + COLUMNS + " " + """
				 where a.replaced_at is null and (cast(:st as text) is null or a.status = :st) and (cast(:s as uuid) is null or a.school_id = :s)
				   and (cast(:at as timestamptz) is null or (a.created_at, a.id) > (:at, :after))
				 order by a.created_at, a.id limit :n""")
			.param("st", (status == null) ? null : status.name())
			.param("s", schoolId)
			.param("at", SettlementLedger.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query(SchoolPayoutAccounts::row)
			.list();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.createdAt().toString(), v.id().toString()));
	}

	private record Locked(UUID schoolId, UUID createdBy, String status, String holder, String envelope) {
	}

	private Locked lockLive(UUID accountId) {
		return this.jdbc.sql("""
				select school_id, created_by, status, holder_name, account_envelope from school_payout_accounts
				 where id = :id and replaced_at is null for update""")
			.param("id", accountId)
			.query((rs, i) -> new Locked(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "created_by"), rs.getString("status"), rs.getString("holder_name"),
					rs.getString("account_envelope")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("settlement.account_not_found"));
	}

	private static void requireNotOwn(CurrentUser user, Locked account) {
		if (user.userId().equals(account.createdBy())) {
			throw ApiException.conflict("settlement.account_own");
		}
	}

	/**
	 * The full number of an account waiting for verification, for the finance person checking it with the bank: audited in the same
	 * transaction, rate limited (fails closed), never for an account one registered, never once it was decided.
	 */
	public AccountNumberView revealNumber(CurrentUser user, UUID accountId) {
		this.limiter.consume("settlement-number-read", user.userId().toString(), 60, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Locked a = lockLive(accountId);
		requireNotOwn(user, a);
		if (!AccountStatus.UNVERIFIED.name().equals(a.status())) {
			throw ApiException.conflict("settlement.account_decided");
		}
		this.audit.record(AuditEntry.of("settlements.account.number_read", AuditOutcome.SUCCESS).target("school_payout_account", accountId)
			.school(a.schoolId()));
		return new AccountNumberView(accountId, a.holder(), this.cipher.decrypt(a.envelope(), AccountNumberCipher.contextOf(accountId)));
	}

	public AccountView verify(CurrentUser user, UUID accountId) {
		this.limiter.consume("settlement-payout-write", user.userId().toString(), 300, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Locked a = lockLive(accountId);
		requireNotOwn(user, a);
		if (!AccountStatus.UNVERIFIED.name().equals(a.status())) {
			throw ApiException.conflict("settlement.account_decided");
		}
		this.jdbc.sql("""
				update school_payout_accounts set status = 'VERIFIED', verified_by = :by, verified_at = :now, updated_at = now(), version = version + 1
				 where id = :id""")
			.param("by", user.userId())
			.param("now", SettlementLedger.ts(this.clock.instant()))
			.param("id", accountId)
			.update();
		this.audit.record(AuditEntry.of("settlements.account.verify", AuditOutcome.SUCCESS).target("school_payout_account", accountId).school(a.schoolId()));
		this.notices.accountDecided(a.schoolId(), accountId, true);
		return account(accountId);
	}

	/** Refuses an account (also a VERIFIED one that turned out wrong, unless a payout to it is open). */
	public AccountView reject(CurrentUser user, UUID accountId, AccountRejectReason reason) {
		this.limiter.consume("settlement-payout-write", user.userId().toString(), 300, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		// the module's lock order: the school's settlement lock first, then rows
		UUID school = this.jdbc.sql("select school_id from school_payout_accounts where id = :id")
			.param("id", accountId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("settlement.account_not_found"));
		this.ledger.lock(school);
		Locked a = lockLive(accountId);
		requireNotOwn(user, a);
		if (AccountStatus.REJECTED.name().equals(a.status())) {
			throw ApiException.conflict("settlement.account_decided");
		}
		boolean inUse = this.jdbc.sql("""
				select exists (select 1 from school_payouts where account_id = :a and status in ('CREATED', 'UNDER_REVIEW', 'APPROVED'))""")
			.param("a", accountId)
			.query(Boolean.class)
			.single();
		if (inUse) {
			throw ApiException.conflict("settlement.account_in_use");
		}
		this.jdbc.sql("""
				update school_payout_accounts set status = 'REJECTED', rejected_by = :by, rejected_at = :now, reject_reason_code = :r,
				       verified_by = null, verified_at = null, updated_at = now(), version = version + 1
				 where id = :id""")
			.param("by", user.userId())
			.param("now", SettlementLedger.ts(this.clock.instant()))
			.param("r", reason.name())
			.param("id", accountId)
			.update();
		this.audit.record(AuditEntry.of("settlements.account.reject", AuditOutcome.SUCCESS).target("school_payout_account", accountId)
			.school(a.schoolId())
			.metadata("reason", reason.name()));
		this.notices.accountDecided(a.schoolId(), accountId, false);
		return account(accountId);
	}

	/** A recorded transfer came back because the account was wrong or closed: platform finance must check the account again. */
	void unverify(UUID accountId) {
		this.jdbc.sql("""
				update school_payout_accounts set status = 'UNVERIFIED', verified_by = null, verified_at = null, updated_at = now(), version = version + 1
				 where id = :id and status = 'VERIFIED' and replaced_at is null""")
			.param("id", accountId)
			.update();
	}

}
