package com.nemaz.school.sms;

import java.util.List;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.sms.application.CircuitBreaker;
import com.nemaz.school.sms.application.ProviderRegistry;
import com.nemaz.school.sms.application.SmsAdminService;
import com.nemaz.school.sms.application.SmsDispatcher;
import com.nemaz.school.sms.application.SmsDispatcher.Outcome;
import com.nemaz.school.sms.application.SmsDispatcher.Status;
import com.nemaz.school.sms.application.SmsLimitKeys;
import com.nemaz.school.sms.domain.SmsProviderConfig.Kind;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.MockSmsGateway.Answer;
import com.nemaz.school.support.Personas;
import com.nemaz.school.support.TestSmsSecrets;
import com.nemaz.school.system.SmsSender.Purpose;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The review's findings, one named test each: shares of the country's rate and budget between sign-in codes, invitation codes and
 * announcements; who may change an sms.* setting; calls that may have been sent are not retried and every call is charged; only
 * mobile numbers; credentials only as references and a closed vocabulary of error tokens; no silent drops; the half-open probe and
 * the ledger never change what happened to a message; a provider that answers and stalls does not hold a thread.
 */
@IntegrationTest
class SmsHardeningTest extends AuthTestSupport {

	@Autowired
	SmsDispatcher dispatcher;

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
	SettingsService settings;



	SmsTestHarness harness;

	MockSmsGateway a;

	MockSmsGateway b;

	@BeforeEach
	void setUp() {
		this.harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis, this.json);
		this.harness.reset();
		this.a = new MockSmsGateway();
		this.b = new MockSmsGateway();
		this.a.respondWith(200, "{\"status\": \"queued\", \"id\": \"a-1\"}");
		this.b.respondWith(200, "{\"status\": \"queued\", \"id\": \"b-1\"}");
		this.harness.gatewayProvider("prov-a", this.a, true);
		this.harness.gatewayProvider("prov-b", this.b, true);
		this.harness.routeCountry("SCHOOL", "prov-a", "prov-b");
	}

	@AfterEach
	void tearDown() {
		this.a.close();
		this.b.close();
		this.harness.reset();
	}

	private Outcome send(Purpose purpose) {
		return this.dispatcher.dispatch(this.harness.phone(), "Your code is 482913", purpose, "en", null);
	}

	/** The per-minute counters restart at every minute: a test that counts within a minute must not straddle one. */
	private static void withinOneMinute() throws InterruptedException {
		long second = java.time.Instant.now().getEpochSecond() % 60;
		if (second > 48) {
			Thread.sleep((61 - second) * 1000);
		}
	}

	private void limit(String key, int value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), null);
	}

	private List<String> ledgerStatuses() {
		return this.jdbc.queryForList("select status from sms_delivery_attempts where event_type = 'SEND' order by occurred_at, id", String.class);
	}

	// ------------------------------------------------------------------ 1: shares

	@Test
	void finding1_invitationCodesCannotUseThePartOfTheCountryRateKeptForSignInCodes() throws Exception {
		withinOneMinute();
		limit("sms.per_country_per_minute", 10);
		int invite = 0;
		for (int i = 0; i < 8; i++) {
			if (send(Purpose.INVITE_CODE).sent()) {
				invite++;
			}
		}
		assertThat(invite).as("the invitation share of 10 a minute is 30 percent").isEqualTo(3);
		Outcome refused = send(Purpose.INVITE_CODE);
		assertThat(refused.code()).isEqualTo("country_rate_limit");
		// the sign-in codes of existing accounts still go, up to what the country has left
		int signIn = 0;
		for (int i = 0; i < 10; i++) {
			if (send(Purpose.SIGN_IN_CODE).sent()) {
				signIn++;
			}
		}
		assertThat(signIn).isEqualTo(7);
	}

	@Test
	void finding1_invitationCodesCannotUseThePartOfTheBudgetKeptForSignInCodes() {
		this.settings.set("sms.budget.hourly", SettingScope.country(this.harness.country()), this.json.valueToTree(10), null);
		int invite = 0;
		for (int i = 0; i < 10; i++) {
			if (send(Purpose.INVITE_CODE).sent()) {
				invite++;
			}
		}
		assertThat(invite).isEqualTo(3);
		int signIn = 0;
		for (int i = 0; i < 10; i++) {
			if (send(Purpose.SIGN_IN_CODE).sent()) {
				signIn++;
			}
		}
		assertThat(signIn).as("at least the 70 percent that announcements and invitations can never take").isEqualTo(7);
	}

	@Test
	void finding1_theSharesCannotTogetherLeaveSignInCodesLessThanTwentyPercent() {
		limit("sms.share.invite_percent", 50);
		org.junit.jupiter.api.Assertions.assertThrows(com.nemaz.school.common.error.ApiException.class,
				() -> limit("sms.share.notice_percent", 40));
		limit("sms.share.notice_percent", 30);
	}

	// ------------------------------------------------------------------ 2: announcements

	@Test
	void finding2_announcementTextsAreHeldBackAtTheirShareAndAreReportedAsThrottledNotAsFailed() throws Exception {
		withinOneMinute();
		limit("sms.per_country_per_minute", 10);
		int sent = 0;
		Outcome last = null;
		for (int i = 0; i < 6; i++) {
			last = send(Purpose.NOTICE);
			if (last.sent()) {
				sent++;
			}
		}
		assertThat(sent).isEqualTo(3);
		assertThat(last.throttled()).isTrue();
		// and they never took the sign-in codes' part
		assertThat(send(Purpose.SIGN_IN_CODE).sent()).isTrue();
	}

	// ------------------------------------------------------------------ 3: who may change a setting

	@Test
	void finding3_aCountryAdministratorCannotChangeAnSmsSettingThroughTheGeneralSettingsApi() throws Exception {
		String body = this.json.writeValueAsString(Map.of("key", "sms.budget.hourly", "scope",
				Map.of("type", "COUNTRY", "countryCode", this.harness.country()), "value", 250));
		this.mvc.perform(put("/api/v1/platform/settings").with(this.personas.get(Personas.Name.COUNTRY_ADMIN_ET).bearer())
			.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("sms.manage_required"));
		assertThat(this.settings.getInt("sms.budget.hourly", SettingScope.country(this.harness.country()))).contains(300);
		// the platform administrator, who manages SMS delivery, can (and it is audited by the settings service)
		this.mvc.perform(put("/api/v1/platform/settings").with(this.personas.platformAdmin().bearer())
			.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
		assertThat(this.settings.getInt("sms.budget.hourly", SettingScope.country(this.harness.country()))).contains(250);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'setting.%' and metadata::text like '%sms.budget.hourly%'",
				Integer.class)).isGreaterThanOrEqualTo(1);
	}

	// ------------------------------------------------------------------ 4: ambiguous failures and the budget

	@Test
	void finding4_aTimeoutAfterTheRequestWasWrittenIsNeverRetriedAtThatProviderAndAtMostOneOtherIsTried() {
		this.a.respondWith((r) -> new Answer(200, "{\"status\": \"queued\"}", 2500));
		this.b.respondWith(200, "{\"status\": \"queued\", \"id\": \"b-1\"}");
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		assertThat(outcome.providerId()).isEqualTo("prov-b");
		assertThat(this.a.calls()).as("no retry after a timeout").isEqualTo(1);
		assertThat(this.b.calls()).isEqualTo(1);
		// one reference for the whole message
		String refA = this.json.readTree(this.a.received().get(0).body()).path("ref").asString();
		String refB = this.json.readTree(this.b.received().get(0).body()).path("ref").asString();
		assertThat(refA).isNotBlank().isEqualTo(refB);
		assertThat(ledgerStatuses()).containsExactly("FAILED_TRANSIENT", "ACCEPTED");
	}

	@Test
	void finding4_twoAmbiguousProvidersEndTheMessageInsteadOfAskingAThird() {
		this.harness.gatewayProvider("prov-c", this.b, true);
		this.harness.routeCountry("SCHOOL", "prov-a", "prov-b", "prov-c");
		this.a.respondWith((r) -> new Answer(200, "{}", 2500));
		this.b.respondWith((r) -> new Answer(200, "{}", 2500));
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.FAILED);
		assertThat(this.a.calls() + this.b.calls()).isEqualTo(2);
	}

	@Test
	void finding4_everyProviderCallIsChargedAgainstTheBudgetNotOnlyTheMessage() {
		this.settings.set("sms.budget.hourly", SettingScope.country(this.harness.country()), this.json.valueToTree(4), null);
		this.a.respondWith(503, "");
		Outcome first = send(Purpose.SIGN_IN_CODE);
		assertThat(first.status()).isEqualTo(Status.SENT);
		assertThat(this.a.calls() + this.b.calls()).isEqualTo(4);
		Outcome second = send(Purpose.SIGN_IN_CODE);
		assertThat(second.code()).isEqualTo("budget_hourly");
		assertThat(this.a.calls() + this.b.calls()).as("nothing more was sent").isEqualTo(4);
	}

	@Test
	void finding4_aRetryThatWouldPassTheBudgetIsStoppedAndSaysSo() {
		this.settings.set("sms.budget.hourly", SettingScope.country(this.harness.country()), this.json.valueToTree(2), null);
		this.a.respondWith(503, "");
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.FAILED);
		assertThat(outcome.code()).isEqualTo("budget_hourly");
		assertThat(this.a.calls()).isEqualTo(2);
		assertThat(this.b.calls()).isZero();
	}

	// ------------------------------------------------------------------ 5: number type

	@Test
	void finding5_aNumberThatIsNotMobileIsNeverTexted() {
		// an Addis Ababa fixed line: a valid number of an enabled country, but not one a text can reach
		Outcome outcome = this.dispatcher.dispatch("+251111234567", "x", Purpose.SIGN_IN_CODE, "en", null);
		assertThat(outcome.status()).isEqualTo(Status.REFUSED);
		assertThat(outcome.code()).isEqualTo("number_type_denied");
		assertThat(this.a.calls()).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from sms_delivery_attempts where error_code = 'number_type_denied'", Integer.class))
			.isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts", Integer.class)).as("no alert for each refused number").isZero();
	}

	// ------------------------------------------------------------------ 6: credentials and echoed text

	@Test
	void finding6_aCredentialWrittenAsALiteralIsRefusedWhenSavedAndNeverShown() throws Exception {
		Map<String, Object> literal = Map.of("kind", "HTTP_GATEWAY", "displayName", "Literal", "enabled", false, "config",
				Map.of("url", this.a.url("/x"), "bodyTemplate", "{\"to\": \"{to}\"}", "headers", Map.of("Authorization", "Bearer literal-key-123")));
		this.mvc.perform(put("/api/v1/platform/sms/providers/literal").with(this.personas.platformAdmin().bearer())
			.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(literal))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.problems[0]").value("header_credential_invalid"));
		// a secret in the URL or the body is not accepted either
		Map<String, Object> inBody = Map.of("kind", "HTTP_GATEWAY", "displayName", "Body", "enabled", false, "config",
				Map.of("url", this.a.url("/x"), "bodyTemplate", "{\"key\": \"{secret:SCHOOL_SMS_SECRET_X}\"}"));
		this.mvc.perform(put("/api/v1/platform/sms/providers/body").with(this.personas.platformAdmin().bearer())
			.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(inBody))).andExpect(status().isBadRequest());
		// one that got into the table some other way is hidden in the overview
		this.jdbc.update("""
				update sms_providers set config = jsonb_set(config, '{headers}', '{"Authorization": "Bearer literal-key-123", "Accept": "application/json"}') where id = 'prov-a'""");
		String overview = this.mvc.perform(get("/api/v1/platform/sms/overview").with(this.personas.platformAdmin().bearer()))
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(overview).doesNotContain("literal-key-123").contains("[hidden]").contains("application/json");
	}

	@Test
	void finding6_aProviderThatEchoesTheCredentialInItsAnswerCannotReadItBackThroughTheLedger() {
		this.a.respondWith(200, "{\"status\": \"queued\", \"id\": \"" + SmsTestHarness.SECRET_VALUE + "\"}");
		Outcome sent = send(Purpose.SIGN_IN_CODE);
		assertThat(sent.sent()).isTrue();
		assertThat(sent.providerRef()).as("a message id with odd characters is not kept").isNull();
		this.a.respondWith(400, "{\"error\": \"" + SmsTestHarness.SECRET_VALUE + "\"}");
		Outcome rejected = send(Purpose.SIGN_IN_CODE);
		assertThat(rejected.code()).isEqualTo("http_400");
		String ledger = String.join("\n", this.jdbc.queryForList("select row_to_json(t)::text from sms_delivery_attempts t", String.class));
		assertThat(ledger).doesNotContain(SmsTestHarness.SECRET_VALUE);
	}

	// ------------------------------------------------------------------ 7: silent drops

	@Test
	void finding7_anEnabledCountryNobodyConfiguredRaisesAnAlertInsteadOfDroppingCodesSilently() {
		this.jdbc.update("delete from sms_country_config");
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		assertThat(outcome.code()).isEqualTo("country_not_enabled");
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'NO_PROVIDER' and country_code = ? and acknowledged_at is null",
				Integer.class, this.harness.country())).isEqualTo(1);
	}

	@Test
	void finding7_theDefaultCountryCannotBeSwitchedOff() throws Exception {
		String body = this.json.writeValueAsString(Map.of("signinEnabled", false, "providerIds", List.of("prov-a")));
		this.mvc.perform(put("/api/v1/platform/sms/countries/" + this.harness.country()).with(this.personas.platformAdmin().bearer())
			.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("sms.default_country_required"));
	}

	@Test
	void finding7_theSandboxIsNotReadyInADeployedProfile() {
		com.nemaz.school.sms.application.OutboundUrlPolicy strict = new com.nemaz.school.sms.application.OutboundUrlPolicy(
				new com.nemaz.school.sms.application.SmsProperties(java.time.Duration.ofMillis(10), false, List.of(), false,
						java.time.Duration.ofDays(1)));
		JsonNode sandbox = this.json.readTree("{\"username\": \"u\", \"apiKeySecretRef\": \"SCHOOL_SMS_SECRET_AT\", \"sandbox\": true}");
		assertThat(com.nemaz.school.sms.infrastructure.AfricasTalkingSmsAdapter.validate(sandbox, strict)).contains("sandbox_not_allowed");
		JsonNode live = this.json.readTree("{\"username\": \"u\", \"apiKeySecretRef\": \"SCHOOL_SMS_SECRET_AT\"}");
		assertThat(com.nemaz.school.sms.infrastructure.AfricasTalkingSmsAdapter.validate(live, strict)).isEmpty();
	}

	// ------------------------------------------------------------------ 8: the ledger and the breaker never change a message

	@Test
	void finding8_aCostLongerThanTheLedgerAllowsIsDroppedAndTheAcceptedSendStaysAccepted() {
		JsonNode config = this.json.readTree("""
				{"username": "u", "apiKeySecretRef": "%s", "baseUrl": "%s"}""".formatted(SmsTestHarness.SECRET_NAME, this.a.url("/version1/messaging")));
		this.admin.saveProvider("at-long", Kind.AFRICASTALKING, "AT", true, config, WebhookMode.NONE, null, null, null);
		this.harness.routeCountry("SCHOOL", "at-long");
		this.a.respondWith(201, "{\"SMSMessageData\": {\"Recipients\": [{\"statusCode\": 101, \"messageId\": \"ATXid_9\", \"cost\": \"KES 0.80000000000000000000000000000000000000\"}]}}");
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.SENT);
		assertThat(this.jdbc.queryForObject("select cost_text from sms_delivery_attempts where status = 'ACCEPTED'", String.class)).isNull();
	}

	// ------------------------------------------------------------------ 9: a stalled body

	@Test
	void finding9_aProviderThatAnswersAndStallsTheBodyEndsInATimeoutWithinTheOverallDeadline() {
		this.a.respondWith((r) -> Answer.stalledBody(200, "{\"status\": \"que", 8000));
		long start = System.nanoTime();
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		long seconds = (System.nanoTime() - start) / 1_000_000_000L;
		assertThat(outcome.providerId()).isEqualTo("prov-b");
		assertThat(seconds).as("the stalled body did not hold the call for its 8 seconds").isLessThan(6);
		assertThat(this.jdbc.queryForList("select error_code from sms_delivery_attempts where status = 'FAILED_TRANSIENT'", String.class))
			.containsExactly("timeout");
	}

	// ------------------------------------------------------------------ review round 2

	@Test
	void round2_finding3_aTextHeldBackByTheCountryDoesNotUseUpThePersonsOwnAllowance() throws Exception {
		withinOneMinute();
		limit("sms.per_country_per_minute", 10);
		// the announcement share of the country (3 a minute) is used up by others
		for (int i = 0; i < 3; i++) {
			assertThat(send(Purpose.NOTICE).sent()).isTrue();
		}
		String person = this.harness.phone();
		for (int i = 0; i < 6; i++) {
			Outcome held = this.dispatcher.dispatch(person, "x", Purpose.NOTICE, "en", null);
			assertThat(held.code()).isEqualTo("country_rate_limit");
		}
		// none of the six held-back texts counted against this person: all five sign-in codes an hour are still theirs
		int codes = 0;
		for (int i = 0; i < 6; i++) {
			if (this.dispatcher.dispatch(person, "x", Purpose.SIGN_IN_CODE, "en", null).sent()) {
				codes++;
			}
		}
		assertThat(codes).isEqualTo(5);
	}

	@Test
	void round2_finding3_aNumberAtItsOwnLimitIsARecipientThrottleNotACountryOne() {
		String person = this.harness.phone();
		for (int i = 0; i < 5; i++) {
			assertThat(this.dispatcher.dispatch(person, "x", Purpose.SIGN_IN_CODE, "en", null).sent()).isTrue();
		}
		Outcome over = this.dispatcher.dispatch(person, "x", Purpose.SIGN_IN_CODE, "en", null);
		assertThat(over.recipientThrottled()).isTrue();
		assertThat(over.countryThrottled()).isFalse();
	}

	@Test
	void round2_finding6_anEnabledProviderWhoseConfigurationIsNoLongerValidNeverSends() {
		this.jdbc.update("""
				update sms_providers set config = jsonb_set(config, '{headers}', '{"Authorization": "Bearer literal-key-123"}') where id = 'prov-a'""");
		this.registry.evict();
		assertThat(this.registry.adapter("prov-a")).isEmpty();
		Outcome outcome = send(Purpose.SIGN_IN_CODE);
		assertThat(outcome.providerId()).isEqualTo("prov-b");
		assertThat(this.a.calls()).isZero();
	}

	@Test
	void round2_finding8_savingOneProviderDoesNotTouchTheClientsOfTheOthers() throws Exception {
		var before = this.registry.adapter("prov-b").orElseThrow();
		var config = this.registry.config("prov-a").orElseThrow();
		this.admin.saveProvider("prov-a", Kind.HTTP_GATEWAY, "Changed name", true, config.config(), WebhookMode.NONE, null, null, null);
		assertThat(this.registry.adapter("prov-b").orElseThrow()).as("the other provider keeps its client").isSameAs(before);
		assertThat(this.registry.config("prov-a").orElseThrow().displayName()).isEqualTo("Changed name");
	}

	// ------------------------------------------------------------------ the canary over the new paths

	@Test
	void canary_noCodeTextNumberOrCredentialReachesTheLedgerTheAlertsOrTheAuditOnTheNewPaths() {
		String phone = this.harness.phone();
		String text = "CANARYTEXT your code is 731942";
		this.dispatcher.dispatch(phone, text, Purpose.INVITE_CODE, "en", null);
		this.dispatcher.dispatch(this.harness.phone(), text, Purpose.NOTICE, "en", null);
		this.dispatcher.dispatch("+251111234567", text, Purpose.SIGN_IN_CODE, "en", null);
		this.dispatcher.dispatch("+979" + phone.substring(4), text, Purpose.SIGN_IN_CODE, "en", null);
		this.a.respondWith((r) -> new Answer(200, "{\"status\": \"queued\", \"id\": \"" + SmsTestHarness.SECRET_VALUE + "\"}", 2500));
		this.dispatcher.dispatch(phone, text, Purpose.SIGN_IN_CODE, "en", null);
		this.limit("sms.budget.hourly", 1);
		this.dispatcher.dispatch(this.harness.phone(), text, Purpose.SIGN_IN_CODE, "en", null);
		this.jdbc.update("delete from sms_country_config");
		this.dispatcher.dispatch(this.harness.phone(), text, Purpose.SIGN_IN_CODE, "en", null);
		String all = String.join("\n", this.jdbc.queryForList("select row_to_json(t)::text from sms_delivery_attempts t", String.class))
				+ String.join("\n", this.jdbc.queryForList("select row_to_json(t)::text from sms_alerts t", String.class))
				+ String.join("\n", this.jdbc.queryForList("select row_to_json(t)::text from audit_logs t where action like 'sms.%'", String.class));
		for (String canary : List.of(phone, phone.substring(1), "731942", "CANARYTEXT", SmsTestHarness.SECRET_VALUE)) {
			assertThat(all).as(canary).doesNotContain(canary);
		}
		assertThat(all).contains("INVITE_CODE").contains("number_type_denied");
	}

	// ------------------------------------------------------------------ 10: changed fields in the audit

	@Test
	void finding10_aProviderSaveIsAuditedWithTheNamesOfTheFieldsThatChangedAndNoValue() throws Exception {
		Map<String, Object> body = Map.of("kind", "HTTP_GATEWAY", "displayName", "Renamed gateway", "enabled", true, "config",
				this.json.readValue(this.registry.config("prov-a").orElseThrow().config().toString(), Map.class));
		this.mvc.perform(put("/api/v1/platform/sms/providers/prov-a").with(this.personas.platformAdmin().bearer())
			.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body))).andExpect(status().isOk());
		String row = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'sms.provider.save' order by occurred_at desc limit 1",
				String.class);
		assertThat(row).contains("displayName").doesNotContain("Renamed gateway").doesNotContain("localhost");
		assertThat(SmsLimitKeys.MAX_SHARED_PERCENT).isEqualTo(80);
	}

}
