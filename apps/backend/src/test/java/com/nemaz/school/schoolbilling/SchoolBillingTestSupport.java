package com.nemaz.school.schoolbilling;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.payments.infrastructure.SimulatedPaymentProvider;
import com.nemaz.school.schoolbilling.application.SchoolBillingMaintenance;
import com.nemaz.school.subscriptions.SubscriptionService;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The school billing tests (M31): a fresh school of the default test country per test with a known number of ACTIVE students and its
 * administrator, the simulated payment provider enabled for that country, school billing switched on at platform scope, and prices
 * set through the platform API as a billing person would. Everything the tests write in shared tables (prices, invoices, payments,
 * runs, discounts, settings) is removed before and after each test; the accounting tables refuse deletes except like this.
 */
abstract class SchoolBillingTestSupport extends SchoolApiTestSupport {

	static final String COUNTRY = "ET";

	static final String CURRENCY = "ETB";

	/** Priced by size bands in the tests. */
	static final String BAND_PLAN = "SCHOOL_BASIC";

	/** Priced per student in the tests. */
	static final String PER_STUDENT_PLAN = "SCHOOL_STANDARD";

	static final String PLATFORM_BILLING = "/api/v1/platform/billing";

	static final List<String> SETTING_KEYS = List.of("school_billing.enabled", "school_billing.trial_days", "school_billing.grace_days",
			"school_billing.renewal_reminder_days", "school_billing.grace_reminder_days", "school_billing.invoice_valid_days");

	@Autowired
	protected SettingsService settings;

	@Autowired
	protected SimulatedPaymentProvider provider;

	@Autowired
	protected ControllableRateLimitStore rateLimits;

	@Autowired
	protected CacheManager caches;

	@Autowired
	protected SchoolBillingMaintenance job;

	@Autowired
	protected SubscriptionService subscriptionService;

	protected UUID school;

	protected Persona admin;

	@BeforeEach
	void billingWorld() {
		wipe();
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""", COUNTRY);
		setting("school_billing.enabled", true);
		this.school = this.personas.newSchool("m31-school");
		this.admin = this.personas.schoolAdmin(this.school, "m31-admin");
	}

	@AfterEach
	void billingCleanUp() {
		this.provider.reset();
		this.clock.reset();
		this.rateLimits.restore();
		wipe();
	}

	protected void wipe() {
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			String schoolInvoices = "select id from platform_invoices where subscriber_type = 'SCHOOL'";
			this.jdbc.update("delete from platform_invoice_payments where invoice_id in (" + schoolInvoices + ")");
			String payments = "select id from payments where platform_invoice_id in (" + schoolInvoices + ")";
			this.jdbc.update("delete from payment_transactions where payment_id in (" + payments + ")");
			this.jdbc.update("delete from payment_webhook_events where payment_id in (" + payments + ")");
			this.jdbc.update("delete from payments where platform_invoice_id in (" + schoolInvoices + ")");
			this.jdbc.update("delete from platform_invoices where subscriber_type = 'SCHOOL'");
			this.jdbc.update("delete from school_billing_discounts");
			this.jdbc.update("delete from subscriptions where subscriber_type = 'SCHOOL' and billing_managed");
			String testPrices = "select x.id from plan_prices x join subscription_plans p on p.id = x.plan_id where p.audience = 'SCHOOL' and x.created_by is not null";
			this.jdbc.update("delete from plan_price_tiers where price_id in (" + testPrices + ")");
			this.jdbc.update("delete from plan_prices where id in (" + testPrices + ")");
		});
		for (String key : SETTING_KEYS) {
			for (SettingScope scope : List.of(SettingScope.platform(), SettingScope.country(COUNTRY))) {
				try {
					this.settings.clear(key, scope, this.personas.platformAdmin().userId());
				}
				catch (com.nemaz.school.common.error.ApiException ex) {
					// nothing to clear
				}
			}
		}
		this.caches.getCache("school-configuration").clear();
	}

	protected void setting(String key, Object value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	/** Adds {@code n} ACTIVE students to the school (rows only: the count is what billing reads). */
	protected void addStudents(UUID schoolId, int n) {
		this.jdbc.update("""
				with u as (insert into users (id, account_type, given_name, display_name, status)
				           select uuidv7(), 'MANAGED', 'M31', 'M31', 'ACTIVE' from generate_series(1, ?) returning id),
				     p as (insert into student_profiles (user_id) select id from u returning user_id)
				insert into school_students (id, school_id, student_id, status, admission_on) select uuidv7(), ?, user_id, 'ACTIVE', current_date from p""",
				n, schoolId);
	}

	protected Persona platformAdmin() {
		return this.personas.platformAdmin();
	}

	// --- prices (through the platform API) ------------------------------------------------------------------------------

	/** SCHOOL_BASIC by bands: 0-100 for 50 000.00, 101-500 for 150 000.00 with 5 % off, 501 and more for 400 000.00 with 10 % off. */
	protected JsonNode bandPrice() throws Exception {
		return call(HttpMethod.POST, PLATFORM_BILLING + "/plans/" + BAND_PLAN + "/prices", platformAdmin(),
				Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD", "pricingMode", "BAND", "tiers",
						List.of(tier(0, 100, 5_000_000L, 0), tier(101, 500, 15_000_000L, 500), tier(501, null, 40_000_000L, 1000))),
				201);
	}

	/** SCHOOL_STANDARD per student: 250.00 a student; 201-1000 at 10 % off, above 1000 at 25 % off. */
	protected JsonNode perStudentPrice() throws Exception {
		return call(HttpMethod.POST, PLATFORM_BILLING + "/plans/" + PER_STUDENT_PLAN + "/prices", platformAdmin(),
				Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD", "pricingMode", "PER_STUDENT", "amountMinor", 25_000,
						"tiers", List.of(tier(0, 200, null, 0), tier(201, 1000, null, 1000), tier(1001, null, null, 2500))),
				201);
	}

	protected static Map<String, Object> tier(int min, Integer max, Long amount, int bp) {
		Map<String, Object> t = new java.util.HashMap<>();
		t.put("minStudents", min);
		t.put("maxStudents", max);
		t.put("amountMinor", amount);
		t.put("discountBasisPoints", bp);
		return t;
	}

	// --- the school's side ----------------------------------------------------------------------------------------------

	protected String billing(UUID schoolId) {
		return school(schoolId) + "/billing";
	}

	protected JsonNode view(Persona who) throws Exception {
		return call(HttpMethod.GET, billing(this.school), who, null, 200);
	}

	protected JsonNode quotes(Persona who) throws Exception {
		return call(HttpMethod.GET, billing(this.school) + "/quotes", who, null, 200);
	}

	protected JsonNode quoteOf(String plan) throws Exception {
		for (JsonNode q : quotes(this.admin).get("plans")) {
			if (plan.equals(q.get("planCode").asString())) {
				return q;
			}
		}
		throw new AssertionError("No quote for " + plan);
	}

	protected JsonNode trial(String plan, int status) throws Exception {
		return call(HttpMethod.POST, billing(this.school) + "/trial", this.admin, Map.of("planCode", plan), status);
	}

	protected JsonNode invoice(String plan, int status) throws Exception {
		return call(HttpMethod.POST, billing(this.school) + "/invoices", this.admin, Map.of("planCode", plan), status);
	}

	protected String state() throws Exception {
		return view(this.admin).get("state").asString();
	}

	/** The plan whose entitlements the school has now (read uncached from the subscriptions module). */
	protected String entitledPlan() {
		return this.subscriptionService.entitlementsFor(this.school).planCode();
	}

	// --- paying ---------------------------------------------------------------------------------------------------------

	protected JsonNode startPayment(Persona payer, UUID invoiceId, int status) throws Exception {
		return call(HttpMethod.POST, "/api/v1/payments", payer, Map.of("payableType", "PLATFORM_INVOICE", "payableId", invoiceId), status);
	}

	protected String reference(UUID paymentId) {
		return this.jdbc.queryForObject("select merchant_reference from payments where id = ?", String.class, paymentId);
	}

	protected String invoiceStatus(UUID invoiceId) {
		return this.jdbc.queryForObject("select status from platform_invoices where id = ?", String.class, invoiceId);
	}

	protected void awaitInvoice(UUID invoiceId, String status) {
		await().atMost(Duration.ofSeconds(30)).until(() -> status.equals(invoiceStatus(invoiceId)));
	}

	/** Pays the invoice through the simulated provider as the school's administrator and waits until it is settled. */
	protected UUID pay(UUID invoiceId) throws Exception {
		UUID payment = uuid(startPayment(this.admin, invoiceId, 201), "id");
		this.provider.succeed(reference(payment));
		JsonNode confirmed = call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", this.admin, null, 200);
		assertThat(confirmed.get("status").asString()).isEqualTo("SUCCEEDED");
		awaitInvoice(invoiceId, "PAID");
		return payment;
	}

	/** Asks for the plan's invoice and pays it; answers the invoice. */
	protected JsonNode buy(String plan) throws Exception {
		JsonNode invoice = invoice(plan, 201);
		pay(uuid(invoice, "id"));
		return call(HttpMethod.GET, billing(this.school) + "/invoices/" + invoice.get("id").asString(), this.admin, null, 200);
	}

	protected int notices(Persona who, String type) {
		Integer n = this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = ?", Integer.class, who.userId(), type);
		return (n != null) ? n : 0;
	}

}
