package com.nemaz.school.settlements;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.settlements.application.SettlementLedger;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * A school whose money the platform collected (D46): school payouts switched on for the platform, two finance managers of the school
 * ({@code school.fees.manage}), platform finance people (fresh platform administrators, so two different people can approve), verified in-app
 * payments written straight into {@code payments} and credited through the ledger, and helpers for the account and the payout flow.
 */
abstract class SettlementTestSupport extends SchoolApiTestSupport {

	static final String PLATFORM = "/api/v1/platform/school-payouts";

	/** An account number that must never appear outside its sealed column but in platform finance's audited read. */
	static final String NUMBER = "1000283746551234";

	@Autowired
	protected SettingsService settings;

	@Autowired
	protected SettlementLedger ledger;

	@Autowired
	protected ControllableRateLimitStore rateLimits;

	@BeforeEach
	void switchOn() {
		set("settlements.enabled", true);
	}

	@AfterEach
	void switchOff() {
		for (String key : List.of("settlements.enabled", "settlements.hold_days", "settlements.processing_cost_bps")) {
			try {
				this.settings.clear(key, SettingScope.platform(), this.personas.platformAdmin().userId());
			}
			catch (RuntimeException ex) {
				// nothing to clear
			}
		}
		this.clock.reset();
		this.rateLimits.restore();
	}

	protected void set(String key, Object value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	/** A school and its two finance managers. */
	protected record Sx(UUID schoolId, Persona manager, Persona manager2, String currency) {

		String api() {
			return "/api/v1/schools/" + this.schoolId + "/payouts";
		}

	}

	protected Sx school(String label) {
		UUID school = this.personas.newSchool(label);
		Persona manager = this.personas.withRole(label + "-fm1", "SCHOOL_FINANCE_MANAGER", AccessScope.school(school));
		Persona manager2 = this.personas.withRole(label + "-fm2", "SCHOOL_FINANCE_MANAGER", AccessScope.school(school));
		String currency = this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code where s.id = ?",
				String.class, school).trim();
		return new Sx(school, manager, manager2, currency);
	}

	/** A platform finance person (a fresh platform administrator). */
	protected Persona finance(String label) {
		return this.personas.withRole(label, "PLATFORM_ADMIN", AccessScope.platform());
	}

	/** A verified in-app payment of a school payable, completed at {@code completedAt}, not credited yet. */
	protected UUID payment(Sx s, long amount, Instant completedAt) {
		UUID payer = this.personas.createUser("settlement-payer", "ACTIVE");
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TEST_CHARGE', ?, ?, (select country_code from schools where id = ?), ?, 'SIMULATED', ?, ?, 'SUCCEEDED', 'VERIFIED', ?, ?, ?, ?, ?)""",
				id, Ids.newId(), s.schoolId(), s.schoolId(), payer, amount, s.currency(), "settle_" + id.toString().replace("-", ""), "settle-" + id,
				Timestamp.from(completedAt.minusSeconds(120)), Timestamp.from(completedAt.plusSeconds(3600)), Timestamp.from(completedAt));
		return id;
	}

	/** A payment credited through the ledger (as the listener does). */
	protected UUID credited(Sx s, long amount, Instant completedAt) {
		UUID id = payment(s, amount, completedAt);
		this.tx.executeWithoutResult((status) -> invokeCredit(id));
		return id;
	}

	/** A payment past the hold period (completed 30 days ago). */
	protected UUID available(Sx s, long amount) {
		return credited(s, amount, this.clock.instant().minus(Duration.ofDays(30)));
	}

	protected void invokeCredit(UUID paymentId) {
		this.ledger.credit(paymentId);
	}

	/** The payment core reversed a payment (finance, M29): the sweep writes the reversal. */
	protected void reversePayment(UUID paymentId) {
		markReversed(paymentId);
		this.ledger.sweep();
	}

	/**
	 * Marks a payment REVERSED in the database as the payment core does (M29): its {@code payment_reversals} row first (a REVERSED payment
	 * needs one, a deferred constraint trigger), then the status. No event: the sweep or the test writes the ledger's reversal.
	 */
	protected void markReversed(UUID paymentId) {
		this.jdbc.update("""
				insert into payment_reversals (payment_id, school_id, payable_type, reason_code, provider_reference, amount_minor, currency_code,
				                               reversed_by, reversed_at)
				select id, school_id, payable_type, 'CHARGEBACK', 'TEST-REVERSAL', amount_minor, currency_code, ?, now() from payments where id = ?
				on conflict (payment_id) do nothing""",
				this.personas.platformAdmin().userId(), paymentId);
		this.jdbc.update("update payments set status = 'REVERSED' where id = ?", paymentId);
	}

	protected JsonNode registerAccount(Sx s, Persona as, String number, int status) throws Exception {
		return call(HttpMethod.POST, s.api() + "/account", as, Map.of("bankName", "Test Bank", "holderName", "Test School PLC", "accountNumber", number),
				status);
	}

	protected UUID verifiedAccount(Sx s) throws Exception {
		UUID account = uuid(registerAccount(s, s.manager(), NUMBER, 201), "id");
		call(HttpMethod.POST, PLATFORM + "/accounts/" + account + "/verify", finance("verifier"), null, 200);
		return account;
	}

	protected JsonNode overview(Sx s) throws Exception {
		return get(s.api() + "/overview", s.manager());
	}

	protected JsonNode createPayout(Sx s, Persona as, int status) throws Exception {
		return call(HttpMethod.POST, PLATFORM + "/payouts", as, Map.of("schoolId", s.schoolId()), status);
	}

	protected long sum(String sql, Object... args) {
		Long v = this.jdbc.queryForObject(sql, Long.class, args);
		return (v == null) ? 0 : v;
	}

	protected int count(String sql, Object... args) {
		Integer v = this.jdbc.queryForObject(sql, Integer.class, args);
		return (v == null) ? 0 : v;
	}

}
