package com.nemaz.school.tutors;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.payments.infrastructure.SimulatedPaymentProvider;
import com.nemaz.school.support.DomainEventRecorder;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutors.application.TutorListingMaintenance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The listing subscription tests (M27 part B): the simulated payment provider enabled for the tutor country, the TUTOR_PRO prices set
 * through the platform API (as an administrator does), and a clean slate of everything the subscription writes (runs, invoices,
 * payments of invoices, prices) before and after every test, because the database and the clock are shared by every test class.
 */
abstract class TutorListingTestSupport extends TutorTestSupport {

	static final String PLAN = "TUTOR_PRO";

	static final String CURRENCY = "ETB";

	static final String SUBSCRIPTION = TUTORS + "/me/listing-subscription";

	static final String BILLING = "/api/v1/platform/billing";

	static final List<String> SETTING_KEYS = List.of("tutor_listing.trial_days", "tutor_listing.grace_days", "tutor_listing.renewal_reminder_days",
			"tutor_listing.grace_reminder_days", "tutor_listing.invoice_valid_days", "tutor_directory.search_per_hour", "tutor_directory.search_per_day",
			"tutor_directory.profile_reads_per_hour");

	@Autowired
	protected SimulatedPaymentProvider provider;

	@Autowired
	protected ControllableRateLimitStore rateLimits;

	@Autowired
	protected DomainEventRecorder events;

	@Autowired
	protected CacheManager caches;

	@Autowired
	protected TutorListingMaintenance job;

	@Autowired
	protected TutorListingStatus listingStatus;

	@BeforeEach
	void billingWorld() {
		wipe();
		resetListingSettings();
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""", COUNTRY);
	}

	@AfterEach
	void billingCleanUp() {
		this.provider.reset();
		this.clock.reset();
		this.rateLimits.restore();
		resetListingSettings();
		wipe();
	}

	/** Removes everything the subscription tests write (the accounting tables refuse deletes except like this, in a test's own transaction). */
	protected void wipe() {
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from platform_invoice_payments");
			this.jdbc.update("delete from payment_transactions where payment_id in (select id from payments where payable_type = 'PLATFORM_INVOICE')");
			this.jdbc.update("delete from payment_webhook_events where payment_id in (select id from payments where payable_type = 'PLATFORM_INVOICE')");
			this.jdbc.update("delete from payments where payable_type = 'PLATFORM_INVOICE'");
			this.jdbc.update("delete from platform_invoices");
			this.jdbc.update("delete from subscriptions where subscriber_type = 'TUTOR'");
			this.jdbc.update("delete from plan_prices where plan_id = (select id from subscription_plans where code = 'TUTOR_PRO')");
			this.jdbc.update("update subscription_plans set billing_period = 'MONTHLY', is_active = true where code = 'TUTOR_PRO'");
		});
	}

	protected void resetListingSettings() {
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

	// --- prices (through the platform API, as an administrator) -------------------------------------------------------

	protected Persona admin() {
		return this.personas.platformAdmin();
	}

	/** Sets the standard TUTOR_PRO price of the tutor country from now on; answers the price version. */
	protected JsonNode price(long amountMinor) throws Exception {
		return call(HttpMethod.POST, BILLING + "/plans/" + PLAN + "/prices", admin(),
				map("countryCode", COUNTRY, "currencyCode", CURRENCY, "amountMinor", amountMinor, "kind", "STANDARD"), 201);
	}

	// --- the tutor's side ---------------------------------------------------------------------------------------------

	protected JsonNode subscription(Persona tutor) throws Exception {
		return call(HttpMethod.GET, SUBSCRIPTION, tutor, null, 200);
	}

	protected JsonNode startTrial(Persona tutor) throws Exception {
		return call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 200);
	}

	protected JsonNode invoice(Persona tutor, int status) throws Exception {
		return call(HttpMethod.POST, SUBSCRIPTION + "/invoices", tutor, null, status);
	}

	protected String state(Persona tutor) throws Exception {
		return subscription(tutor).get("state").asString();
	}

	/** Whether a verified adult finds the tutor's profile in the directory (the profile read is the same rule as the search). */
	protected boolean visible(Persona family, Persona tutor) throws Exception {
		int status = perform(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.userId(), family, null).andReturn().getResponse().getStatus();
		assertThat(status).isIn(200, 404);
		return status == 200;
	}

	// --- paying -------------------------------------------------------------------------------------------------------

	protected JsonNode startPayment(Persona payer, UUID invoiceId, int status) throws Exception {
		return call(HttpMethod.POST, "/api/v1/payments", payer, map("payableType", "PLATFORM_INVOICE", "payableId", invoiceId), status);
	}

	protected String reference(UUID paymentId) {
		return this.jdbc.queryForObject("select merchant_reference from payments where id = ?", String.class, paymentId);
	}

	protected JsonNode confirm(Persona payer, UUID paymentId) throws Exception {
		return call(HttpMethod.POST, "/api/v1/payments/" + paymentId + "/confirm", payer, null, 200);
	}

	protected String invoiceStatus(UUID invoiceId) {
		return this.jdbc.queryForObject("select status from platform_invoices where id = ?", String.class, invoiceId);
	}

	protected void awaitInvoice(UUID invoiceId, String status) {
		await().atMost(Duration.ofSeconds(30)).until(() -> status.equals(invoiceStatus(invoiceId)));
	}

	/** Asks for the invoice, pays it through the simulated provider (the server verifies with the provider) and waits until it is paid. */
	protected UUID pay(Persona tutor) throws Exception {
		JsonNode invoice = invoice(tutor, 201);
		UUID invoiceId = id(invoice, "id");
		return payInvoice(tutor, invoiceId);
	}

	/** Pays the invoice; answers the payment id. */
	protected UUID payInvoice(Persona tutor, UUID invoiceId) throws Exception {
		UUID payment = id(startPayment(tutor, invoiceId, 201), "id");
		this.provider.succeed(reference(payment));
		JsonNode confirmed = confirm(tutor, payment);
		assertThat(confirmed.get("status").asString()).isEqualTo("SUCCEEDED");
		awaitInvoice(invoiceId, "PAID");
		return payment;
	}

	protected int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

	protected int notices(Persona tutor, String type) {
		return count("select count(*) from notifications where user_id = ? and type_code = ?", tutor.userId(), type);
	}

	protected void tutorsListingJob() {
		this.job.run();
	}

}
