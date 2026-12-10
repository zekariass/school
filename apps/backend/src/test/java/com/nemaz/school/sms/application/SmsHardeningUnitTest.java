package com.nemaz.school.sms.application;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.reference.ReferenceData;
import com.nemaz.school.sms.SmsTestHarness;
import com.nemaz.school.sms.domain.ErrorCodes;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.TestSmsSecrets;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.SmsSender.Purpose;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure rules and small wirings of the review's findings (the end-to-end ones are in {@code sms.SmsHardeningTest}). */
@IntegrationTest
class SmsHardeningUnitTest {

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
	SmsConfigStore store;

	@Autowired
	SmsGate gate;

	@Autowired
	SmsSettings settings;

	@Autowired
	SmsAlerts alerts;

	@Autowired
	ReferenceData reference;

	@Autowired
	RateLimiter limiter;

	@Autowired
	SmsProperties props;

	@Autowired
	org.springframework.context.ApplicationContext context;

	/** Review round 2, finding 5: the charge of the next call is inside the try, so a throw there cannot leave the probe claimed. */
	@Test
	void round2_finding5_aHalfOpenProbeIsGivenBackWhenTheChargeOfTheNextCallThrows() {
		SmsTestHarness harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis,
				this.json);
		harness.reset();
		try (MockSmsGateway slow = new MockSmsGateway(); MockSmsGateway fine = new MockSmsGateway()) {
			slow.respondWith((r) -> new MockSmsGateway.Answer(200, "{}", 2500));
			fine.respondWith(200, "{\"status\": \"queued\", \"id\": \"b-1\"}");
			harness.gatewayProvider("probe-a", slow, true);
			harness.gatewayProvider("probe-b", fine, true);
			harness.routeCountry(null, "probe-a", "probe-b");
			// the circuit of the second provider is open and its time is up: the next call is the one half-open probe
			this.breaker.failure("probe-b", 1, Duration.ZERO);
			SmsGate broken = Mockito.spy(this.gate);
			Mockito.doThrow(new IllegalStateException("settings are down")).when(broken).chargeCall(Mockito.any(), Mockito.any());
			SmsDispatcher local = new SmsDispatcher(this.store, this.registry, broken, this.settings,
					this.context.getBean(DeliveryLedger.class), this.alerts, this.breaker, this.reference, this.limiter, this.props);
			org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
					() -> local.dispatch(harness.phone(), "x", Purpose.SIGN_IN_CODE, "en", null));
			assertThat(this.breaker.tryAcquire("probe-b")).as("given back, not claimed forever").isTrue();
		}
		finally {
			harness.reset();
		}
	}

	/** Review round 2, finding 7: the default country can only become one that has a ready SMS configuration. */
	@Test
	void round2_finding7_theDefaultCountryMustHaveAReadySmsConfigurationFirst() {
		SmsTestHarness harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis,
				this.json);
		harness.reset();
		try (MockSmsGateway server = new MockSmsGateway()) {
			harness.gatewayProvider("guard-gw", server, true);
			harness.routeCountry(null, "guard-gw");
			org.springframework.mock.env.MockEnvironment routed = new org.springframework.mock.env.MockEnvironment();
			routed.setProperty("school.sms.provider", "routed");
			SmsDefaultCountryGuard guard = new SmsDefaultCountryGuard(routed, this.store, this.registry);
			com.nemaz.school.tenancy.SettingScope platform = com.nemaz.school.tenancy.SettingScope.platform();
			String ready = harness.country();
			// a country that is configured and ready is accepted
			guard.check(new com.nemaz.school.tenancy.SettingChangeGuard.Change(com.nemaz.school.tenancy.CountryResolver.PLATFORM_DEFAULT_KEY,
					platform, null, this.json.valueToTree(ready), null));
			// one that nobody configured is refused
			org.junit.jupiter.api.Assertions.assertThrows(com.nemaz.school.common.error.ApiException.class,
					() -> guard.check(new com.nemaz.school.tenancy.SettingChangeGuard.Change(
							com.nemaz.school.tenancy.CountryResolver.PLATFORM_DEFAULT_KEY, platform, null, this.json.valueToTree("KE"), null)));
			// so is one whose only provider is switched off, or has lost its credential
			this.jdbc.update("update sms_providers set enabled = false");
			this.registry.evict();
			org.junit.jupiter.api.Assertions.assertThrows(com.nemaz.school.common.error.ApiException.class,
					() -> guard.check(new com.nemaz.school.tenancy.SettingChangeGuard.Change(
							com.nemaz.school.tenancy.CountryResolver.PLATFORM_DEFAULT_KEY, platform, null, this.json.valueToTree(ready), null)));
			// the console sender (development) is not asked
			org.springframework.mock.env.MockEnvironment console = new org.springframework.mock.env.MockEnvironment();
			console.setProperty("school.sms.provider", "console");
			new SmsDefaultCountryGuard(console, this.store, this.registry).check(
					new com.nemaz.school.tenancy.SettingChangeGuard.Change(com.nemaz.school.tenancy.CountryResolver.PLATFORM_DEFAULT_KEY,
							platform, null, this.json.valueToTree("KE"), null));
		}
		finally {
			harness.reset();
		}
	}

	@Test
	void finding9_carrierGradeNatNat64AndTheOtherInternalRangesAreRefused() throws Exception {
		for (String internal : new String[] { "100.64.0.1", "100.127.255.254", "198.18.0.1", "198.19.255.1", "192.0.0.5", "0.1.2.3",
				"240.0.0.1", "10.0.0.1", "172.16.5.5", "192.168.1.1", "127.0.0.1", "169.254.1.1", "fc00::1", "fd12::1", "64:ff9b::7f00:1",
				"::1", "fe80::1", "::" }) {
			assertThat(OutboundUrlPolicy.internal(InetAddress.getByName(internal))).as(internal).isTrue();
		}
		for (String outside : new String[] { "8.8.8.8", "100.128.0.1", "100.63.255.255", "198.20.0.1", "2606:4700::1111", "2001:db8::1" }) {
			assertThat(OutboundUrlPolicy.internal(InetAddress.getByName(outside))).as(outside).isFalse();
		}
	}

	@Test
	void finding6_errorTokensComeFromAClosedVocabularyAndIdsAndCostsFromShortPatterns() {
		assertThat(ErrorCodes.fromProvider("INVALID_NUMBER")).isEqualTo("invalid_number");
		assertThat(ErrorCodes.fromProvider("http_502")).isEqualTo("http_502");
		for (String echoed : new String[] { "canary-provider-secret-7c41d2", "abc", "Bearer xyz", "invalid number", "http_9999", "", null }) {
			assertThat(ErrorCodes.fromProvider(echoed)).as("%s", echoed).isEqualTo("provider_error");
		}
		assertThat(ErrorCodes.safeRef("ATXid_1a2b")).isEqualTo("ATXid_1a2b");
		assertThat(ErrorCodes.safeRef("has space")).isNull();
		assertThat(ErrorCodes.safeRef("x".repeat(65))).isNull();
		assertThat(ErrorCodes.safeCost("KES 0.8000")).isEqualTo("KES 0.8000");
		assertThat(ErrorCodes.safeCost("KES 0.8000 and then some text of a provider")).isNull();
		assertThat(ErrorCodes.safeCost("1".repeat(33))).isNull();
	}

	@Test
	void finding8_aHalfOpenProbeThatEndedWithoutAnAnswerIsGivenBack() {
		CircuitBreaker local = new CircuitBreaker(Clock.systemUTC());
		assertThat(local.failure("p", 1, Duration.ZERO)).isTrue();
		assertThat(local.tryAcquire("p")).as("the one probe").isTrue();
		assertThat(local.tryAcquire("p")).as("nobody else while it is out").isFalse();
		local.release("p");
		assertThat(local.tryAcquire("p")).as("given back, so it cannot stick").isTrue();
	}

	@Test
	void finding8_aLedgerThatFailsNeverTurnsAnAcceptedSendIntoAnErrorOrLeavesTheProbeClaimed() {
		SmsTestHarness harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis,
				this.json);
		harness.reset();
		try (MockSmsGateway server = new MockSmsGateway()) {
			server.respondWith(200, "{\"status\": \"queued\", \"id\": \"a-1\"}");
			harness.gatewayProvider("prov-led", server, true);
			harness.routeCountry(null, "prov-led");
			DeliveryLedger broken = Mockito.mock(DeliveryLedger.class);
			Mockito.when(broken.recordSend(Mockito.any(), Mockito.any())).thenThrow(new IllegalStateException("ledger is down"));
			SmsDispatcher dispatcher = new SmsDispatcher(this.store, this.registry, this.gate, this.settings, broken, this.alerts,
					this.breaker, this.reference, this.limiter, this.props);
			SmsDispatcher.Outcome outcome = dispatcher.dispatch(harness.phone(), "x", Purpose.SIGN_IN_CODE, "en", null);
			assertThat(outcome.sent()).isTrue();
			assertThat(this.breaker.tryAcquire("prov-led")).isTrue();
			// a failing provider with a failing ledger is still a plain failure and the breaker is settled
			server.respondWith(503, "");
			SmsDispatcher.Outcome failed = dispatcher.dispatch(harness.phone(), "x", Purpose.SIGN_IN_CODE, "en", null);
			assertThat(failed.status()).isEqualTo(SmsDispatcher.Status.FAILED);
			assertThat(failed.code()).isEqualTo("http_503");
			Mockito.verify(broken, Mockito.atLeastOnce()).recordSend(Mockito.any(), Mockito.any());
		}
		finally {
			harness.reset();
		}
	}

}
