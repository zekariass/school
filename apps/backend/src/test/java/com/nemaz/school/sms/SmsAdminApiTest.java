package com.nemaz.school.sms;

import java.util.List;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.sms.application.CircuitBreaker;
import com.nemaz.school.sms.application.ProviderRegistry;
import com.nemaz.school.sms.application.SmsAdminService;
import com.nemaz.school.sms.application.SmsAlerts;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.TestSmsSecrets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The administrator's side: configuring providers and countries, the readiness rules, the test message, alerts and the summary. */
@IntegrationTest
class SmsAdminApiTest extends AuthTestSupport {

	private static final String BASE = "/api/v1/platform/sms";

	@Autowired
	SmsAdminService admin;

	@Autowired
	ProviderRegistry registry;

	@Autowired
	CircuitBreaker breaker;

	@Autowired
	TestSmsSecrets secrets;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	SmsAlerts alerts;

	SmsTestHarness harness;

	MockSmsGateway server;

	Persona admin() {
		return this.personas.platformAdmin();
	}

	@BeforeEach
	void setUp() {
		this.harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis, this.json);
		this.harness.reset();
		this.server = new MockSmsGateway();
		this.server.respondWith(200, "{\"status\": \"queued\", \"id\": \"t-1\"}");
	}

	@AfterEach
	void tearDown() {
		this.server.close();
		this.harness.reset();
	}

	private ResultActions putJson(String url, Object body) throws Exception {
		return this.mvc.perform(put(url).with(admin().bearer()).contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body)));
	}

	private Map<String, Object> gatewayBody(boolean enabled, String url) {
		return Map.of("kind", "HTTP_GATEWAY", "displayName", "Gateway", "enabled", enabled, "config",
				Map.of("url", url, "bodyTemplate", "{\"to\": \"{to}\", \"text\": \"{text}\"}",
						"headers", Map.of("Authorization", "Bearer {secret:" + SmsTestHarness.SECRET_NAME + "}"),
						"successJsonPath", "$.status", "successJsonValues", List.of("queued")));
	}

	@Test
	void aProviderIsSavedValidatedAndNeverShowsASecretValue() throws Exception {
		this.secrets.put(SmsTestHarness.SECRET_NAME, SmsTestHarness.SECRET_VALUE);
		String body = putJson(BASE + "/providers/my-gateway", gatewayBody(true, this.server.url("/send"))).andExpect(status().isOk())
			.andExpect(jsonPath("$.ready").value(true)).andExpect(jsonPath("$.missingSecrets").isEmpty()).andReturn().getResponse()
			.getContentAsString();
		assertThat(body).doesNotContain(SmsTestHarness.SECRET_VALUE).contains(SmsTestHarness.SECRET_NAME);
		this.secrets.clear();
		String overview = this.mvc.perform(get(BASE + "/overview").with(admin().bearer())).andExpect(status().isOk()).andReturn()
			.getResponse().getContentAsString();
		JsonNode provider = this.json.readTree(overview).get("providers").get(0);
		assertThat(provider.get("ready").asBoolean()).isFalse();
		assertThat(provider.get("missingSecrets").get(0).asString()).isEqualTo(SmsTestHarness.SECRET_NAME);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'sms.provider.save'", Integer.class))
			.isGreaterThanOrEqualTo(1);
		assertThat(this.jdbc.queryForList("select row_to_json(t)::text from audit_logs t where action = 'sms.provider.save'", String.class))
			.allSatisfy((row) -> assertThat(row).doesNotContain(SmsTestHarness.SECRET_VALUE).doesNotContain("/send"));
	}

	@Test
	void aConfigurationThatCouldLeakAnotherSecretOrCallAnInternalHostIsRefusedWithCodesOnly() throws Exception {
		Map<String, Object> body = Map.of("kind", "HTTP_GATEWAY", "displayName", "Bad", "enabled", true, "config",
				Map.of("url", "https://example.org/send", "bodyTemplate", "{\"k\": \"{secret:DB_PASSWORD}\"}",
						"headers", Map.of("X-Key", "{secret:SCHOOL_AUTH_OTP_PEPPER}")));
		String answer = putJson(BASE + "/providers/bad-gateway", body).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("sms.provider_invalid")).andReturn().getResponse().getContentAsString();
		assertThat(this.json.readTree(answer).get("problems").toString()).contains("body_placeholder_invalid", "header_credential_invalid");
		assertThat(answer).doesNotContain("DB_PASSWORD").doesNotContain("PEPPER");
		putJson(BASE + "/providers/Bad_Id", gatewayBody(true, this.server.url("/x"))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("sms.provider_id_invalid"));
		assertThat(this.jdbc.queryForObject("select count(*) from sms_providers", Integer.class)).isZero();
	}

	@Test
	void aCountryIsEnabledOnlyWithAReadyProviderAndAKindCannotChange() throws Exception {
		String country = this.harness.country();
		// the credential is not set: not ready
		putJson(BASE + "/providers/gw", gatewayBody(true, this.server.url("/send"))).andExpect(status().isOk())
			.andExpect(jsonPath("$.ready").value(false));
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("sms.country_invalid"));
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of())).andExpect(status().isBadRequest());
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("missing"))).andExpect(status().isBadRequest());
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"), "senderId", "bad sender!"))
			.andExpect(status().isBadRequest());
		this.secrets.put(SmsTestHarness.SECRET_NAME, SmsTestHarness.SECRET_VALUE);
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"), "senderId", "SCHOOL"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(true)).andExpect(jsonPath("$.senderId").value("SCHOOL"));
		// a kind is fixed; a provider in use cannot be switched off
		putJson(BASE + "/providers/gw", Map.of("kind", "AFRICASTALKING", "displayName", "x", "enabled", true, "config",
				Map.of("username", "u", "apiKeySecretRef", SmsTestHarness.SECRET_NAME))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("sms.provider_kind_fixed"));
		putJson(BASE + "/providers/gw", gatewayBody(false, this.server.url("/send"))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("sms.provider_in_use"));
		putJson(BASE + "/countries/XX", Map.of("signinEnabled", false, "providerIds", List.of())).andExpect(status().isNotFound());
	}

	@Test
	void aCountryOwnLimitIsWrittenThroughTheSettingsGuardAndRefusedBelowItsBound() throws Exception {
		String country = this.harness.country();
		this.secrets.put(SmsTestHarness.SECRET_NAME, SmsTestHarness.SECRET_VALUE);
		putJson(BASE + "/providers/gw", gatewayBody(true, this.server.url("/send"))).andExpect(status().isOk());
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"), "limits",
				Map.of("sms.budget.hourly", 50, "sms.budget.daily", 400))).andExpect(status().isOk());
		String view = this.mvc.perform(get(BASE + "/overview").with(admin().bearer())).andReturn().getResponse().getContentAsString();
		JsonNode limits = null;
		for (JsonNode c : this.json.readTree(view).get("countries")) {
			if (c.get("countryCode").asString().equals(country)) {
				limits = c.get("limits");
			}
		}
		assertThat(limits.toString()).contains("\"value\":50").contains("\"value\":400");
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"), "limits",
				Map.of("sms.budget.hourly", 999_999))).andExpect(status().isBadRequest());
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"), "limits",
				Map.of("sms.signin.codes_per_phone_per_hour", 3))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("sms.limit_unknown"));
		// removing the country's own value brings back the platform value
		Map<String, Integer> clear = new java.util.HashMap<>();
		clear.put("sms.budget.hourly", null);
		clear.put("sms.budget.daily", null);
		putJson(BASE + "/countries/" + country, Map.of("signinEnabled", true, "providerIds", List.of("gw"), "limits", clear))
			.andExpect(status().isOk());
		putJson(BASE + "/limits", Map.of("values", Map.of("sms.signin.resend_cooldown_seconds", 10))).andExpect(status().isBadRequest());
		putJson(BASE + "/limits", Map.of("values", Map.of("sms.signin.resend_cooldown_seconds", 45))).andExpect(status().isOk());
		putJson(BASE + "/limits", Map.of("values", Map.of("sms.unknown", 1))).andExpect(status().isBadRequest());
		putJson(BASE + "/deny-prefixes", Map.of("prefixes", List.of("+25399"))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("sms.deny_prefixes_baseline"));
	}

	@Test
	void theTestMessageGoesToTheAdministratorsOwnNumberThroughTheFullPathAndIsRateLimited() throws Exception {
		this.harness.gatewayProvider("gw", this.server, true);
		this.harness.routeCountry(null, "gw");
		// audit rows are append-only and shared with other classes: compare with the count before
		int auditedBefore = this.jdbc.queryForObject("select count(*) from audit_logs where action = 'sms.test_send'", Integer.class);
		String answer = this.mvc.perform(post(BASE + "/test-send").with(admin().bearer())).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT")).andExpect(jsonPath("$.providerId").value("gw")).andReturn().getResponse()
			.getContentAsString();
		assertThat(answer).doesNotContain("School test message").contains("****");
		assertThat(this.server.received().get(0).body()).contains("School test message");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'sms.test_send'", Integer.class)).isEqualTo(auditedBefore + 1);
		// other classes' late announcement sends may add ledger rows: look only at this test message
		assertThat(this.jdbc.queryForObject("select count(*) from sms_delivery_attempts where purpose = 'TEST' and event_type = 'SEND'", Integer.class)).isEqualTo(1);
		this.mvc.perform(post(BASE + "/test-send").with(admin().bearer())).andExpect(status().isOk());
		this.mvc.perform(post(BASE + "/test-send").with(admin().bearer())).andExpect(status().isOk());
		this.mvc.perform(post(BASE + "/test-send").with(admin().bearer())).andExpect(status().isTooManyRequests());
	}

	@Test
	void theTestMessageOfACountryNotEnabledIsRefusedAndSaysWhy() throws Exception {
		this.mvc.perform(post(BASE + "/test-send").with(admin().bearer())).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REFUSED")).andExpect(jsonPath("$.code").value("country_not_enabled"));
	}

	@Test
	void alertsAreListedAcknowledgedAndShownInTheHealthOverview() throws Exception {
		this.alerts.raise(SmsAlerts.Kind.BUDGET_DAILY, this.harness.country(), null, java.time.Instant.parse("2026-01-01T00:00:00Z"));
		this.alerts.raise(SmsAlerts.Kind.BUDGET_DAILY, this.harness.country(), null, java.time.Instant.parse("2026-01-01T00:00:00Z"));
		JsonNode list = this.json.readTree(this.mvc.perform(get(BASE + "/alerts").with(admin().bearer())).andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString());
		assertThat(list).hasSize(1);
		assertThat(list.get(0).get("occurrences").asInt()).isEqualTo(2);
		JsonNode health = this.json.readTree(this.mvc.perform(get("/api/v1/platform/health/overview").with(admin().bearer()))
			.andReturn().getResponse().getContentAsString());
		assertThat(health.get("sms").get("openAlerts").get(0).get("kind").asString()).isEqualTo("BUDGET_DAILY");
		this.mvc.perform(post(BASE + "/alerts/" + list.get(0).get("id").asString() + "/acknowledge").with(admin().bearer()))
			.andExpect(status().isNoContent());
		assertThat(this.json.readTree(this.mvc.perform(get(BASE + "/alerts").with(admin().bearer())).andReturn().getResponse()
			.getContentAsString())).isEmpty();
	}

	@Test
	void theSummaryCountsPerProviderCountryAndStatusWithoutNumbersOrCodes() throws Exception {
		this.harness.gatewayProvider("gw", this.server, true);
		this.harness.routeCountry(null, "gw");
		String phone = this.harness.phone();
		this.server.respondWith(400, "{\"error\": \"INVALID_NUMBER\"}");
		this.admin.overview("en");
		var dispatcher = this.context.getBean(com.nemaz.school.sms.application.SmsDispatcher.class);
		dispatcher.dispatch(phone, "code 123456", com.nemaz.school.system.SmsSender.Purpose.SIGN_IN_CODE, "en", null);
		String body = this.mvc.perform(get(BASE + "/summary?hours=1").with(admin().bearer())).andExpect(status().isOk()).andReturn()
			.getResponse().getContentAsString();
		JsonNode summary = this.json.readTree(body);
		assertThat(summary.get("counts").toString()).contains("\"status\":\"REJECTED\"").contains("\"providerId\":\"gw\"");
		assertThat(summary.get("errors").toString()).contains("invalid_number");
		assertThat(body).doesNotContain(phone).doesNotContain("123456");
	}

	@Autowired
	org.springframework.context.ApplicationContext context;

}
