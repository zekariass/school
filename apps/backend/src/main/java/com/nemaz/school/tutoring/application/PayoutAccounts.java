package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.PayoutModels.AccountRejectReason;
import com.nemaz.school.tutoring.application.PayoutModels.AccountStatus;
import com.nemaz.school.tutoring.application.PayoutModels.MethodKind;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountCreateRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountNumberView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutMethodRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutMethodView;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where a tutor's payouts go (M49, docs/Tutor_Marketplace.md 4.6; D60): the banks and wallets of a country are <b>data</b>
 * ({@code tutor_payout_methods}, kept by platform finance, never a list in code), and a tutor's accounts are checked by finance before any
 * payout may go to them.
 * <ul>
 * <li><b>The number is sealed</b> ({@link HomeAddressCipher}, the tutoring keys, bound to {@code payout-account:<id>:number}); only the last
 * four characters are kept in the clear, so every answer carries {@code ****1234}. It is read in full only by finance, once per call, while
 * the account is UNVERIFIED ({@link #revealNumber}: audited, rate limited, no-store), and never written to a log, an audit row, an event,
 * a notification or the idempotency store (the create endpoint is not idempotent: its body would be hashed there).</li>
 * <li><b>Nobody verifies their own account</b> (409 {@code tutoring.payout_own}; a CHECK too). Removing an account erases the holder's name
 * and the sealed number and keeps the method and last four for the payouts that went to it; an account with an open payout cannot be
 * removed (409 {@code tutoring.payout_account_in_use}). At most {@value #MAX_ACCOUNTS} live accounts per tutor.</li>
 * <li>Audit rows carry ids, the method code and the status: never the number, the last four or the name.</li>
 * </ul>
 */
@Service
@Transactional
public class PayoutAccounts {

	static final int MAX_ACCOUNTS = 3;

	private static final String RATE_CODE = "tutoring.rate_limited";

	private static final Pattern DEFAULT_ACCOUNT = Pattern.compile("^[A-Za-z0-9]{4,34}$");

	/** Whatever a method's pattern says, an account number is upper-case letters and digits only (after normalising). */
	private static final Pattern ACCOUNT_CHARS = Pattern.compile("^[A-Z0-9]+$");

	private static final Pattern METHOD_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	private final JdbcClient jdbc;

	private final HomeAddressCipher cipher;

	private final TutorContacts tutors;

	private final GroupClassOffering offering;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final PayoutNotices notices;

	private final Clock clock;

	PayoutAccounts(JdbcClient jdbc, HomeAddressCipher cipher, TutorContacts tutors, GroupClassOffering offering, RateLimiter limiter, AuditLog audit,
			PayoutNotices notices, Clock clock) {
		this.jdbc = jdbc;
		this.cipher = cipher;
		this.tutors = tutors;
		this.offering = offering;
		this.limiter = limiter;
		this.audit = audit;
		this.notices = notices;
		this.clock = clock;
	}

	static String contextOf(UUID accountId) {
		return "payout-account:" + accountId + ":number";
	}

	static String masked(String last4) {
		return "****" + last4;
	}

	// --- methods -------------------------------------------------------------------------------------

	private static PayoutMethodView methodRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new PayoutMethodView(rs.getString("code"), rs.getString("country_code").trim(), MethodKind.valueOf(rs.getString("kind")), rs.getString("name"),
				rs.getString("account_pattern"), rs.getBoolean("is_enabled"), rs.getInt("sort_order"));
	}

	/** The enabled methods of the tutor's own country. */
	@Transactional(readOnly = true)
	public List<PayoutMethodView> methodsForTutor(CurrentUser user) {
		String country = requireTutorCountry(user);
		return this.jdbc.sql("""
				select code, country_code, kind, name, account_pattern, is_enabled, sort_order from tutor_payout_methods
				 where country_code = :c and is_enabled order by sort_order, code""")
			.param("c", country)
			.query(PayoutAccounts::methodRow)
			.list();
	}

	/** Every method (finance), optionally of one country. */
	@Transactional(readOnly = true)
	public List<PayoutMethodView> methods(String countryCode) {
		return this.jdbc.sql("""
				select code, country_code, kind, name, account_pattern, is_enabled, sort_order from tutor_payout_methods
				 where (cast(:c as text) is null or country_code = :c) order by country_code, sort_order, code""")
			.param("c", countryCode)
			.query(PayoutAccounts::methodRow)
			.list();
	}

	/** Adds or changes one method (finance). A pattern that is not a valid regular expression is 400. */
	public PayoutMethodView putMethod(CurrentUser user, String code, PayoutMethodRequest r) {
		if (!METHOD_CODE.matcher(code).matches()) {
			throw ApiException.badRequest("tutoring.payout_method_invalid");
		}
		String pattern = (r.accountPattern() == null || r.accountPattern().isBlank()) ? null : r.accountPattern().strip();
		if (pattern != null && !BoundedRegex.acceptable(pattern)) {
			// it must compile and must not backtrack catastrophically (checked on adversarial inputs within a step budget)
			throw ApiException.badRequest("tutoring.payout_method_invalid");
		}
		boolean known = this.jdbc.sql("select exists (select 1 from countries where code = :c)").param("c", r.countryCode()).query(Boolean.class).single();
		if (!known) {
			throw ApiException.badRequest("tutoring.payout_method_invalid");
		}
		String name = PlainText.clean(r.name());
		if (name == null || PlainText.length(name) < 2 || PlainText.length(name) > 80) {
			throw ApiException.badRequest("tutoring.payout_method_invalid");
		}
		String existingCountry = this.jdbc.sql("select country_code from tutor_payout_methods where code = :code for update")
			.param("code", code)
			.query(String.class)
			.optional()
			.map(String::trim)
			.orElse(null);
		if (existingCountry != null && !existingCountry.equals(r.countryCode())) {
			// a method belongs to one country for good: accounts point at it
			throw ApiException.conflict("tutoring.payout_method_country_fixed");
		}
		this.jdbc.sql("""
				insert into tutor_payout_methods (code, country_code, kind, name, account_pattern, is_enabled, sort_order)
				values (:code, :c, :k, :n, :p, :e, :s)
				on conflict (code) do update set kind = excluded.kind, name = excluded.name, account_pattern = excluded.account_pattern,
				       is_enabled = excluded.is_enabled, sort_order = excluded.sort_order, updated_at = now(), version = tutor_payout_methods.version + 1""")
			.param("code", code)
			.param("c", r.countryCode())
			.param("k", r.kind().name())
			.param("n", name)
			.param("p", pattern)
			.param("e", r.enabled() == null || r.enabled())
			.param("s", (r.sortOrder() == null) ? 0 : r.sortOrder())
			.update();
		this.audit.record(AuditEntry.of("tutoring.payout_method.put", AuditOutcome.SUCCESS)
			.metadata("method", code)
			.metadata("country", r.countryCode())
			.metadata("enabled", r.enabled() == null || r.enabled()));
		return this.jdbc.sql("select code, country_code, kind, name, account_pattern, is_enabled, sort_order from tutor_payout_methods where code = :code")
			.param("code", code)
			.query(PayoutAccounts::methodRow)
			.single();
	}

	// --- accounts: the tutor -------------------------------------------------------------------------

	private static final String ACCOUNT_COLUMNS = """
			a.id, a.tutor_id, a.method_code, m.name as method_name, m.kind, a.country_code, a.holder_name, a.account_last4, a.status,
			a.reject_reason_code, a.verified_at, a.created_at, a.removed_at
			  from tutor_payout_accounts a join tutor_payout_methods m on m.code = a.method_code""";

	private static PayoutAccountView accountRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new PayoutAccountView(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getString("method_code"), rs.getString("method_name"),
				MethodKind.valueOf(rs.getString("kind")), rs.getString("country_code").trim(), rs.getString("holder_name"), masked(rs.getString("account_last4")),
				AccountStatus.valueOf(rs.getString("status")), rs.getString("reject_reason_code"), Rows.instant(rs, "verified_at"), Rows.instant(rs, "created_at"),
				rs.getTimestamp("removed_at") != null);
	}

	private String requireTutorCountry(CurrentUser user) {
		if (!this.tutors.isTutor(user.userId())) {
			throw ApiException.notFound("tutor.profile_not_found");
		}
		return this.offering.basics(user.userId()).map(GroupClassOffering.TutorBasics::countryCode)
			.orElseThrow(() -> ApiException.notFound("tutor.profile_not_found"));
	}

	private void writeLimit(CurrentUser user) {
		this.limiter.consume("tutoring-payout-write", user.userId().toString(), 30, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	@Transactional(readOnly = true)
	public List<PayoutAccountView> mine(CurrentUser user) {
		requireTutorCountry(user);
		return this.jdbc.sql("select " + ACCOUNT_COLUMNS + " where a.tutor_id = :t and a.removed_at is null order by a.created_at desc, a.id desc")
			.param("t", user.userId())
			.query(PayoutAccounts::accountRow)
			.list();
	}

	/** Adds an account of a method of the tutor's country: UNVERIFIED until finance checks it. */
	public PayoutAccountView add(CurrentUser user, PayoutAccountCreateRequest r) {
		String country = requireTutorCountry(user);
		writeLimit(user);
		if (!this.cipher.available()) {
			throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "tutoring.encryption_unavailable");
		}
		record Method(String country, String pattern, boolean enabled) {
		}
		Method method = this.jdbc.sql("select country_code, account_pattern, is_enabled from tutor_payout_methods where code = :code")
			.param("code", r.methodCode())
			.query((rs, i) -> new Method(rs.getString("country_code").trim(), rs.getString("account_pattern"), rs.getBoolean("is_enabled")))
			.optional()
			.filter((m) -> m.enabled() && m.country().equals(country))
			.orElseThrow(() -> ApiException.badRequest("tutoring.payout_method_invalid"));
		String number = normalizedNumber(r.accountNumber());
		Pattern pattern = DEFAULT_ACCOUNT;
		if (method.pattern() != null) {
			try {
				pattern = Pattern.compile(method.pattern());
			}
			catch (PatternSyntaxException ex) {
				throw ApiException.badRequest("tutoring.payout_method_invalid");
			}
		}
		if (number == null || number.length() < 4 || number.length() > 34 || !ACCOUNT_CHARS.matcher(number).matches()) {
			throw ApiException.badRequest("tutoring.payout_account_number_invalid");
		}
		boolean fits;
		try {
			fits = BoundedRegex.matches(pattern, number);
		}
		catch (BoundedRegex.BudgetExceeded ex) {
			fits = false;
		}
		if (!fits) {
			throw ApiException.badRequest("tutoring.payout_account_number_invalid");
		}
		String holder = PlainText.clean(r.holderName());
		if (holder == null || PlainText.length(holder) < 2 || PlainText.length(holder) > 100) {
			throw ApiException.badRequest("tutoring.payout_holder_invalid");
		}
		// the tutor's row lock (no tutor changes their accounts twice at the same time): the count and the duplicate check hold
		this.jdbc.sql("select id from users where id = :t for no key update").param("t", user.userId()).query(UUID.class).single();
		String last4 = number.substring(number.length() - 4);
		record Live(UUID id, String envelope) {
		}
		List<Live> live = this.jdbc.sql("""
				select a.id, a.account_envelope from tutor_payout_accounts a where a.tutor_id = :t and a.removed_at is null and a.method_code = :m
				   and a.account_last4 = :l""")
			.param("t", user.userId())
			.param("m", r.methodCode())
			.param("l", last4)
			.query((rs, i) -> new Live(Rows.uuid(rs, "id"), rs.getString("account_envelope")))
			.list();
		for (Live other : live) {
			// the same number twice is refused; another number with the same last four is not
			if (number.equals(this.cipher.decrypt(other.envelope(), contextOf(other.id())))) {
				throw ApiException.conflict("tutoring.payout_account_exists");
			}
		}
		long count = this.jdbc.sql("select count(*) from tutor_payout_accounts where tutor_id = :t and removed_at is null")
			.param("t", user.userId())
			.query(Long.class)
			.single();
		if (count >= MAX_ACCOUNTS) {
			throw ApiException.conflict("tutoring.payout_account_limit");
		}
		UUID id = com.nemaz.school.common.id.Ids.newId();
		this.jdbc.sql("""
				insert into tutor_payout_accounts (id, tutor_id, method_code, country_code, holder_name, account_envelope, account_last4)
				values (:id, :t, :m, :c, :h, :e, :l)""")
			.param("id", id)
			.param("t", user.userId())
			.param("m", r.methodCode())
			.param("c", country)
			.param("h", holder)
			.param("e", this.cipher.encrypt(number, contextOf(id)))
			.param("l", last4)
			.update();
		this.audit.record(AuditEntry.of("tutoring.payout_account.add", AuditOutcome.SUCCESS)
			.target("tutor_payout_account", id)
			.metadata("method", r.methodCode()));
		return account(id);
	}

	/** Spaces and dashes removed, upper case; null when nothing is left. */
	static String normalizedNumber(String raw) {
		if (raw == null) {
			return null;
		}
		String n = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
		return n.isEmpty() ? null : n;
	}

	/** Removes one of the tutor's accounts: the name and the sealed number are erased, the row stays for the payouts made to it. */
	public void remove(CurrentUser user, UUID accountId) {
		requireTutorCountry(user);
		writeLimit(user);
		UUID owner = this.jdbc.sql("select tutor_id from tutor_payout_accounts where id = :id and removed_at is null for update")
			.param("id", accountId)
			.query(UUID.class)
			.optional()
			.filter(user.userId()::equals)
			.orElseThrow(() -> ApiException.notFound("tutoring.payout_account_not_found"));
		boolean inUse = this.jdbc.sql("""
				select exists (select 1 from tutor_payout_requests where account_id = :id and status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED'))""")
			.param("id", accountId)
			.query(Boolean.class)
			.single();
		if (inUse) {
			throw ApiException.conflict("tutoring.payout_account_in_use");
		}
		erase(accountId, this.clock.instant());
		this.audit.record(AuditEntry.of("tutoring.payout_account.remove", AuditOutcome.SUCCESS).target("tutor_payout_account", accountId)
			.metadata("tutor", owner.toString()));
	}

	/** Erases an account's name and sealed number (removal, the tutor's erasure). */
	int erase(UUID accountId, Instant now) {
		return this.jdbc.sql("""
				update tutor_payout_accounts set holder_name = null, account_envelope = null, removed_at = :now, updated_at = now(), version = version + 1
				 where id = :id and removed_at is null""")
			.param("id", accountId)
			.param("now", BookingStore.ts(now))
			.update();
	}

	/** A recorded transfer came back because the account was wrong or closed: finance must check the account again. */
	void unverify(UUID accountId) {
		this.jdbc.sql("""
				update tutor_payout_accounts set status = 'UNVERIFIED', verified_by = null, verified_at = null, updated_at = now(), version = version + 1
				 where id = :id and status = 'VERIFIED' and removed_at is null""")
			.param("id", accountId)
			.update();
	}

	PayoutAccountView account(UUID accountId) {
		return this.jdbc.sql("select " + ACCOUNT_COLUMNS + " where a.id = :id")
			.param("id", accountId)
			.query(PayoutAccounts::accountRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.payout_account_not_found"));
	}

	// --- accounts: finance ---------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<PayoutAccountView> list(AccountStatus status, UUID tutorId, String cursor, Integer limit) {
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
		List<PayoutAccountView> rows = this.jdbc.sql("select " + ACCOUNT_COLUMNS + " " + """
				 where a.removed_at is null and (cast(:st as text) is null or a.status = :st) and (cast(:t as uuid) is null or a.tutor_id = :t)
				   and (cast(:at as timestamptz) is null or (a.created_at, a.id) > (:at, :after))
				 order by a.created_at, a.id limit :n""")
			.param("st", (status == null) ? null : status.name())
			.param("t", tutorId)
			.param("at", BookingStore.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query(PayoutAccounts::accountRow)
			.list();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.createdAt().toString(), v.id().toString()));
	}

	private UUID lockAccount(UUID accountId) {
		return this.jdbc.sql("select tutor_id from tutor_payout_accounts where id = :id and removed_at is null for update")
			.param("id", accountId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.payout_account_not_found"));
	}

	private static void requireNotOwn(CurrentUser user, UUID tutorId) {
		if (user.userId().equals(tutorId)) {
			throw ApiException.conflict("tutoring.payout_own");
		}
	}

	/**
	 * The full number of an account waiting for verification, for the finance person checking it with the bank or wallet: audited in
	 * the same transaction, rate limited (fails closed), never for one's own account, never once it was decided.
	 */
	public PayoutAccountNumberView revealNumber(CurrentUser user, UUID accountId) {
		this.limiter.consume("tutoring-payout-number-read", user.userId().toString(), 60, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		UUID tutorId = lockAccount(accountId);
		requireNotOwn(user, tutorId);
		record Sealed(String status, String holder, String envelope) {
		}
		Sealed s = this.jdbc.sql("select status, holder_name, account_envelope from tutor_payout_accounts where id = :id")
			.param("id", accountId)
			.query((rs, i) -> new Sealed(rs.getString("status"), rs.getString("holder_name"), rs.getString("account_envelope")))
			.single();
		if (!AccountStatus.UNVERIFIED.name().equals(s.status())) {
			throw ApiException.conflict("tutoring.payout_account_decided");
		}
		this.audit.record(AuditEntry.of("tutoring.payout_account.number_read", AuditOutcome.SUCCESS).target("tutor_payout_account", accountId)
			.metadata("tutor", tutorId.toString()));
		return new PayoutAccountNumberView(accountId, s.holder(), this.cipher.decrypt(s.envelope(), contextOf(accountId)));
	}

	public PayoutAccountView verify(CurrentUser user, UUID accountId) {
		UUID tutorId = lockAccount(accountId);
		requireNotOwn(user, tutorId);
		int n = this.jdbc.sql("""
				update tutor_payout_accounts set status = 'VERIFIED', verified_by = :by, verified_at = :now, updated_at = now(), version = version + 1
				 where id = :id and status = 'UNVERIFIED'""")
			.param("by", user.userId())
			.param("now", BookingStore.ts(this.clock.instant()))
			.param("id", accountId)
			.update();
		if (n != 1) {
			throw ApiException.conflict("tutoring.payout_account_decided");
		}
		this.audit.record(AuditEntry.of("tutoring.payout_account.verify", AuditOutcome.SUCCESS).target("tutor_payout_account", accountId)
			.metadata("tutor", tutorId.toString()));
		this.notices.accountDecided(tutorId, accountId, true);
		return account(accountId);
	}

	public PayoutAccountView reject(CurrentUser user, UUID accountId, AccountRejectReason reason) {
		UUID tutorId = lockAccount(accountId);
		requireNotOwn(user, tutorId);
		boolean inUse = this.jdbc.sql("""
				select exists (select 1 from tutor_payout_requests where account_id = :id and status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED'))""")
			.param("id", accountId)
			.query(Boolean.class)
			.single();
		if (inUse) {
			throw ApiException.conflict("tutoring.payout_account_in_use");
		}
		int n = this.jdbc.sql("""
				update tutor_payout_accounts set status = 'REJECTED', rejected_by = :by, rejected_at = :now, reject_reason_code = :r,
				       verified_by = null, verified_at = null, updated_at = now(), version = version + 1
				 where id = :id and status in ('UNVERIFIED', 'VERIFIED')""")
			.param("by", user.userId())
			.param("now", BookingStore.ts(this.clock.instant()))
			.param("r", reason.name())
			.param("id", accountId)
			.update();
		if (n != 1) {
			throw ApiException.conflict("tutoring.payout_account_decided");
		}
		this.audit.record(AuditEntry.of("tutoring.payout_account.reject", AuditOutcome.SUCCESS).target("tutor_payout_account", accountId)
			.metadata("tutor", tutorId.toString())
			.metadata("reason", reason.name()));
		this.notices.accountDecided(tutorId, accountId, false);
		return account(accountId);
	}

}
