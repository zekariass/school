package com.nemaz.school.payments;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.payments.application.PaymentStatusPoller;
import com.nemaz.school.payments.infrastructure.SimulatedPaymentProvider;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.DomainEventRecorder;
import com.nemaz.school.support.FakePayableSource;
import com.nemaz.school.support.MutableClock;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Shared set-up of the payment tests: the simulated provider enabled for one country (a row of {@code country_payment_providers},
 * as an operator would add it), a payable of the test-only type {@link FakePayableSource#TYPE} per test, and helpers to call
 * the endpoints and post signed or forged webhooks. Every payer is a fresh account, so per-payer limits never carry over.
 */
abstract class PaymentTestSupport {

	static final String COUNTRY = "ET";

	static final String CURRENCY = "ETB";

	static final String WEBHOOK = "/api/v1/payments/webhooks/SIMULATED";

	@Autowired
	MockMvc mvc;

	@Autowired
	JsonMapper json;

	@Autowired
	JdbcTemplate jdbc;

	/** The owner (U-52): the append-only triggers also stop it, which is what these tests prove. */
	@Autowired
	com.nemaz.school.support.DatabaseAdmin databaseAdmin;

	@Autowired
	Personas personas;

	@Autowired
	MutableClock clock;

	@Autowired
	SimulatedPaymentProvider provider;

	@Autowired
	FakePayableSource payables;

	@Autowired
	DomainEventRecorder events;

	@Autowired
	PaymentStatusPoller poller;

	@Autowired
	CacheManager caches;

	@Autowired
	ControllableRateLimitStore rateLimits;

	@BeforeEach
	void enableTheSimulatedProvider() {
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""", COUNTRY);
	}

	@AfterEach
	void resetPaymentDoubles() {
		this.provider.reset();
		this.clock.reset();
		this.rateLimits.restore();
	}

	Persona payer(String label) {
		return this.personas.newUser(label);
	}

	/** A platform charge (no school) that only {@code payer} may pay. */
	UUID payable(Persona payer, long amountMinor) {
		return this.payables.payable(payer.userId(), null, COUNTRY, amountMinor, CURRENCY);
	}

	/** A school with a plan that entitles payments and the feature switched on (both are off by default). */
	UUID schoolWithPayments(String label) {
		UUID school = this.personas.newSchool(label);
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_PREMIUM'", school);
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) values ('payments', 'SCHOOL', ?, true)",
				school);
		this.caches.getCache("school-configuration").clear();
		return school;
	}

	MvcResult perform(MockHttpServletRequestBuilder builder) throws Exception {
		return this.mvc.perform(builder).andReturn();
	}

	JsonNode initiate(Persona payer, UUID payableId, int expected) throws Exception {
		return initiate(payer, payableId, null, expected);
	}

	JsonNode initiate(Persona payer, UUID payableId, String key, int expected) throws Exception {
		MockHttpServletRequestBuilder request = post("/api/v1/payments").with(payer.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("payableType", FakePayableSource.TYPE, "payableId", payableId)));
		if (key != null) {
			request = request.header("Idempotency-Key", key);
		}
		MvcResult result = perform(request);
		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(expected);
		String body = result.getResponse().getContentAsString();
		return body.isEmpty() ? null : this.json.readTree(body);
	}

	JsonNode view(Persona payer, UUID paymentId, int expected) throws Exception {
		MvcResult result = perform(get("/api/v1/payments/" + paymentId).with(payer.bearer()));
		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(expected);
		return this.json.readTree(result.getResponse().getContentAsString());
	}

	JsonNode confirm(Persona payer, UUID paymentId, int expected) throws Exception {
		MvcResult result = perform(post("/api/v1/payments/" + paymentId + "/confirm").with(payer.bearer()));
		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(expected);
		return this.json.readTree(result.getResponse().getContentAsString());
	}

	/** Opens a payment and answers its id. */
	UUID open(Persona payer, long amountMinor) throws Exception {
		return UUID.fromString(initiate(payer, payable(payer, amountMinor), 201).get("id").asString());
	}

	String reference(UUID paymentId) {
		return this.jdbc.queryForObject("select merchant_reference from payments where id = ?", String.class, paymentId);
	}

	String status(UUID paymentId) {
		return this.jdbc.queryForObject("select status from payments where id = ?", String.class, paymentId);
	}

	String verification(UUID paymentId) {
		return this.jdbc.queryForObject("select verification_status from payments where id = ?", String.class, paymentId);
	}

	int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

	/** POSTs a webhook with the given signature header (null: none) from a random address. */
	int webhook(String body, String signature) throws Exception {
		MockHttpServletRequestBuilder request = post(WEBHOOK).with(ClientAddress.fromRandom())
			.contentType(MediaType.APPLICATION_JSON)
			.content(body);
		if (signature != null) {
			request = request.header("X-Simulated-Signature", signature);
		}
		return perform(request).getResponse().getStatus();
	}

	/** A correctly signed webhook about the payment; the claimed status and amount are what the body says (never believed). */
	int signedWebhook(String eventId, UUID paymentId) throws Exception {
		String body = this.provider.webhookBody(eventId, reference(paymentId), "SUCCEEDED", 1);
		return webhook(body, this.provider.signature(body));
	}

	/**
	 * Runs the poller until the payment left PENDING (the poller takes the oldest due payments of the shared database first, in
	 * batches, so other tests' open payments may come before this one).
	 */
	void pollUntilChanged(UUID paymentId) {
		for (int i = 0; i < 40 && "PENDING".equals(status(paymentId)); i++) {
			this.poller.poll();
		}
	}

	long successes(UUID paymentId) {
		return this.events.of(PaymentSucceeded.class).stream().filter((e) -> e.paymentId().equals(paymentId)).count();
	}

	static String newEventId() {
		return "evt_" + UUID.randomUUID().toString().replace("-", "");
	}

}
