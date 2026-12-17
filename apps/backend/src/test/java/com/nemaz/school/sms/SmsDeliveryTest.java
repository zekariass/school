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
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.TestSmsSecrets;
import com.nemaz.school.system.SmsSender.Purpose;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Production delivery end to end against mock providers on this machine: routing from the database, retries for transient
 * failures only, fallback to the next provider (and no fallback after a rejection), the circuit breaker, the ledger, and every
 * fraud and cost control failing closed.
 */
@IntegrationTest
class SmsDeliveryTest {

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
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	JsonMapper json;

	@Autowired
	ControllableRateLimitStore store;

	@Autowired
	SettingsService settings;

	SmsTestHarness harness;

	MockSmsGateway a;

	MockSmsGateway b;

	@BeforeEach
	void setUp() {
		this.harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis,
				this.json);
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
		this.store.restore();
		this.a.close();
		this.b.close();
		this.harness.reset();
	}

	private Outcome send(String phone, Purpose purpose) {
		return this.dispatcher.dispatch(phone, "Your code is 482913", purpose, "en", null);
	}

	private List<Map<String, Object>> ledger() {
		return this.jdbc.queryForList("select * from sms_delivery_attempts where event_type = 'SEND' order by occurred_at, id");
	}

	@Test
	void sendsThroughTheFirstProviderAndRecordsOneMaskedLedgerRow() {
		String phone = this.harness.phone();
		Outcome outcome = send(phone, Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.SENT);
		assertThat(outcome.providerId()).isEqualTo("prov-a");
		assertThat(this.a.calls()).isEqualTo(1);
		assertThat(this.b.calls()).isZero();
		assertThat(this.a.received().get(0).body()).contains("482913").contains(phone).contains("SCHOOL");
		assertThat(this.a.received().get(0).headers().get("authorization")).isEqualTo("Bearer " + SmsTestHarness.SECRET_VALUE);
		List<Map<String, Object>> rows = ledger();
		assertThat(rows).hasSize(1);
		Map<String, Object> row = rows.get(0);
		assertThat(row.get("status")).isEqualTo("ACCEPTED");
		assertThat(row.get("provider_id")).isEqualTo("prov-a");
		assertThat(row.get("provider_ref")).isEqualTo("a-1");
		assertThat(row.get("purpose")).isEqualTo("SIGN_IN_CODE");
		assertThat(row.get("country_code")).isEqualTo(this.harness.country());
		assertThat((String) row.get("phone_masked")).contains("****").isNotEqualTo(phone);
		assertThat(row.values().stream().map(String::valueOf).reduce("", String::concat)).doesNotContain(phone).doesNotContain("482913");
	}

	@Test
	void aTransientFailureIsRetriedThenTheNextProviderIsUsed() {
		this.a.respondWith(503, "");
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.SENT);
		assertThat(outcome.providerId()).isEqualTo("prov-b");
		assertThat(this.a.calls()).as("max attempts at the first provider").isEqualTo(3);
		assertThat(this.b.calls()).isEqualTo(1);
		assertThat(ledger()).extracting((r) -> r.get("status") + ":" + r.get("provider_id"))
			.containsExactly("FAILED_TRANSIENT:prov-a", "FAILED_TRANSIENT:prov-a", "FAILED_TRANSIENT:prov-a", "ACCEPTED:prov-b");
		assertThat(ledger().get(0).get("error_code")).isEqualTo("http_503");
	}

	@Test
	void aClearRejectionIsNeverRetriedAndNeverHandedToAnotherProvider() {
		this.a.respondWith(400, "{\"error\": \"INVALID_NUMBER\"}");
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.FAILED);
		assertThat(outcome.code()).isEqualTo("invalid_number");
		assertThat(this.a.calls()).isEqualTo(1);
		assertThat(this.b.calls()).isZero();
		assertThat(ledger()).extracting((r) -> r.get("status")).containsExactly("REJECTED");
	}

	@Test
	void aFailureOfTheAccountItselfMovesToTheNextProviderWithoutRetry() {
		this.a.respondWith(401, "{}");
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.SENT);
		assertThat(this.a.calls()).isEqualTo(1);
		assertThat(ledger()).extracting((r) -> r.get("status")).containsExactly("FAILED_PROVIDER", "ACCEPTED");
	}

	@Test
	void aSlowProviderTimesOutAsATransientFailure() {
		this.a.respondWith((r) -> new MockSmsGateway.Answer(200, "{\"status\": \"queued\"}", 2500));
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.providerId()).isEqualTo("prov-b");
		assertThat(ledger().get(0).get("error_code")).isEqualTo("timeout");
	}

	@Test
	void theCircuitOpensAfterRepeatedFailuresSkipsTheProviderAndRaisesAnAlert() {
		this.a.respondWith(503, "");
		// 5 consecutive failures open it (the default threshold): two messages with three attempts each
		send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(this.breaker.isOpen("prov-a")).isTrue();
		int calls = this.a.calls();
		Outcome next = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(next.providerId()).isEqualTo("prov-b");
		assertThat(this.a.calls()).as("an open circuit is not called").isEqualTo(calls);
		assertThat(this.jdbc.queryForObject(
				"select count(*) from sms_alerts where kind = 'PROVIDER_CIRCUIT_OPEN' and provider_id = 'prov-a' and acknowledged_at is null",
				Integer.class)).isEqualTo(1);
	}

	@Test
	void everyProviderFailingEndsInAFailedOutcomeNotAnException() {
		this.a.respondWith(503, "");
		this.b.respondWith(500, "");
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.FAILED);
		assertThat(outcome.code()).isEqualTo("http_500");
	}

	@Test
	void aCountryThatIsNotEnabledForSignInGetsNothing() {
		this.jdbc.update("update sms_country_config set signin_enabled = false");
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.REFUSED);
		assertThat(outcome.code()).isEqualTo("country_not_enabled");
		assertThat(this.a.calls()).isZero();
		assertThat(ledger()).extracting((r) -> r.get("status")).containsExactly("SKIPPED");
	}

	@Test
	void aCountryWithoutAnyConfigurationGetsNothing() {
		// a number of a country nobody configured
		Outcome outcome = this.dispatcher.dispatch("+14155550123", "x", Purpose.SIGN_IN_CODE, "en", null);
		assertThat(outcome.status()).isEqualTo(Status.REFUSED);
		assertThat(this.a.calls()).isZero();
	}

	@Test
	void theDenyListAndItsBaselineStopAPremiumPrefix() {
		Outcome outcome = this.dispatcher.dispatch("+97912345678", "x", Purpose.SIGN_IN_CODE, "en", null);
		assertThat(outcome.status()).isEqualTo(Status.REFUSED);
		assertThat(this.a.calls()).isZero();
	}

	@Test
	void aDeniedPrefixOfAConfiguredCountryIsSkippedWithoutACall() {
		String phone = this.harness.phone();
		String prefix = phone.substring(0, 7);
		this.admin.saveDenyPrefixes(java.util.stream.Stream.concat(
				com.nemaz.school.sms.application.SmsLimitKeys.BASELINE_DENY_PREFIXES.stream(), java.util.stream.Stream.of(prefix)).toList(), null);
		Outcome outcome = send(phone, Purpose.SIGN_IN_CODE);
		assertThat(outcome.code()).isEqualTo("prefix_denied");
		assertThat(this.a.calls()).isZero();
	}

	@Test
	void theCodesPerPhonePerHourCapStopsFurtherCodes() {
		String phone = this.harness.phone();
		int cap = 5;
		for (int i = 0; i < cap; i++) {
			assertThat(send(phone, Purpose.SIGN_IN_CODE).status()).isEqualTo(Status.SENT);
		}
		Outcome over = send(phone, Purpose.SIGN_IN_CODE);
		assertThat(over.status()).isEqualTo(Status.REFUSED);
		assertThat(over.code()).isEqualTo("phone_code_limit");
		assertThat(this.a.calls()).isEqualTo(cap);
		assertThat(ledger().get(cap).get("status")).isEqualTo("THROTTLED");
	}

	@Test
	void thePerPrefixRateStopsASweepOfOneNumberRange() {
		this.settings.set("sms.per_prefix_per_hour", SettingScope.platform(), this.json.valueToTree(3), null);
		String first = this.harness.phone();
		String prefix = first.substring(0, 8);
		int sent = 0;
		for (int i = 0; i < 6; i++) {
			String phone = prefix + String.format("%05d", 90000 + i);
			if (send(phone, Purpose.SIGN_IN_CODE).sent()) {
				sent++;
			}
		}
		assertThat(sent).isEqualTo(3);
	}

	@Test
	void theHourlyBudgetOfACountryStopsSendingAndRaisesAnAlert() {
		this.settings.set("sms.budget.hourly", SettingScope.country(this.harness.country()), this.json.valueToTree(3), null);
		for (int i = 0; i < 3; i++) {
			assertThat(send(this.harness.phone(), Purpose.SIGN_IN_CODE).status()).isEqualTo(Status.SENT);
		}
		Outcome over = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(over.status()).isEqualTo(Status.REFUSED);
		assertThat(over.code()).isEqualTo("budget_hourly");
		assertThat(this.a.calls()).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'BUDGET_HOURLY' and acknowledged_at is null",
				Integer.class)).isEqualTo(1);
	}

	@Test
	void aFlushedRedisDoesNotHandOutAFreshBudget() {
		this.settings.set("sms.budget.hourly", SettingScope.country(this.harness.country()), this.json.valueToTree(2), null);
		send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		this.store.set(ControllableRateLimitStore.State.EMPTY);
		Outcome over = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(over.status()).isEqualTo(Status.REFUSED);
		assertThat(over.code()).isEqualTo("budget_hourly");
	}

	@Test
	void whenRedisIsDownNothingIsSentAndAnAlertIsRaised() {
		for (ControllableRateLimitStore.State state : List.of(ControllableRateLimitStore.State.DOWN,
				ControllableRateLimitStore.State.TIMEOUT)) {
			this.store.set(state);
			Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
			assertThat(outcome.status()).isEqualTo(Status.REFUSED);
			assertThat(outcome.code()).isEqualTo("limiter_unavailable");
		}
		assertThat(this.a.calls()).isZero();
		assertThat(this.b.calls()).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'LIMITER_UNAVAILABLE'", Integer.class))
			.isEqualTo(1);
	}

	@Test
	void aProviderSwitchedOffIsNeverCalledAndNoProviderIsAnAlertedFailure() {
		this.jdbc.update("update sms_providers set enabled = false");
		this.registry.evict();
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.FAILED);
		assertThat(outcome.code()).isEqualTo("no_provider");
		assertThat(this.a.calls()).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'NO_PROVIDER'", Integer.class)).isEqualTo(1);
	}

	@Test
	void aMissingCredentialStopsTheCallAndIsReportedAsACode() {
		this.secrets.clear();
		this.secrets.put("SCHOOL_SMS_SECRET_OTHER", "x");
		Outcome outcome = send(this.harness.phone(), Purpose.SIGN_IN_CODE);
		assertThat(outcome.status()).isEqualTo(Status.FAILED);
		assertThat(outcome.code()).isEqualTo("secret_missing");
		assertThat(this.a.calls()).isZero();
		assertThat(this.b.calls()).isZero();
	}

}
