package com.nemaz.school.sms.application;

import java.time.Duration;
import java.util.List;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.reference.ReferenceData;
import com.nemaz.school.sms.SmsTestHarness;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.TestSmsSecrets;
import com.nemaz.school.tenancy.CountryResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * In a deployed profile with the routed sender, the start is refused when a country enabled for sign-in has no working adapter
 * configuration (and when the platform default country has none at all); the message names countries, providers and environment
 * variable names, never a value. Local and test profiles, and the console sender, are not checked.
 */
@IntegrationTest
class SmsStartupCheckTest {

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
	ReferenceData reference;

	@Autowired
	CountryResolver countries;

	@Autowired
	SmsAlerts alerts;

	SmsTestHarness harness;

	MockSmsGateway server;

	@BeforeEach
	void setUp() {
		this.harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis,
				this.json);
		this.harness.reset();
		this.server = new MockSmsGateway();
	}

	@AfterEach
	void tearDown() {
		this.server.close();
		this.harness.reset();
	}

	private SmsStartupCheck check(String profile, String provider, boolean defer) {
		MockEnvironment env = new MockEnvironment();
		env.setActiveProfiles(profile);
		env.setProperty("school.sms.provider", provider);
		SmsProperties props = new SmsProperties(Duration.ofMillis(10), true, List.of(), defer, Duration.ofDays(1));
		return new SmsStartupCheck(env, props, this.store, this.registry, this.reference, this.countries, this.alerts);
	}

	@Test
	void aReadyCountryPasses() {
		this.harness.gatewayProvider("ready", this.server, true);
		this.harness.routeCountry(null, "ready");
		assertThat(check("prod", "routed", false).problems()).isEmpty();
		assertThatCode(() -> check("prod", "routed", false).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
	}

	@Test
	void aDeployedProfileWithoutAnyCountryReadyRefusesToStartButDevelopmentDoesNot() {
		assertThat(check("prod", "routed", false).problems()).anyMatch((p) -> p.contains("platform default country"));
		assertThatThrownBy(() -> check("prod", "routed", false).run(new DefaultApplicationArguments()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SMS delivery is not ready");
		assertThatThrownBy(() -> check("staging", "routed", false).run(new DefaultApplicationArguments()))
			.isInstanceOf(IllegalStateException.class);
		assertThatCode(() -> check("local", "routed", false).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
		assertThatCode(() -> check("test", "routed", false).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
		assertThatCode(() -> check("prod", "console", false).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
	}

	@Test
	void aFirstStartMayDeferTheCheckAndAnAlertStaysOpen() {
		assertThatCode(() -> check("prod", "routed", true).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'NOT_CONFIGURED' and acknowledged_at is null",
				Integer.class)).isEqualTo(1);
	}

	/** Finding 7: a first-start deferral that is no longer needed must not be forgotten: an alert stays open until the flag is gone. */
	@Test
	void finding7_aDeferralThatIsStillSetAlthoughEverythingIsReadyKeepsAnAlertOpenUntilItIsRemoved() {
		this.harness.gatewayProvider("ready", this.server, true);
		this.harness.routeCountry(null, "ready");
		assertThatCode(() -> check("prod", "routed", true).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'DEFERRAL_STILL_SET' and acknowledged_at is null",
				Integer.class)).isEqualTo(1);
		assertThatCode(() -> check("prod", "routed", true).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
		assertThat(this.jdbc.queryForObject("select occurrences from sms_alerts where kind = 'DEFERRAL_STILL_SET' and acknowledged_at is null",
				Integer.class)).isEqualTo(2);
		// the flag is removed: the alert is closed by the next start
		assertThatCode(() -> check("prod", "routed", false).run(new DefaultApplicationArguments())).doesNotThrowAnyException();
		assertThat(this.jdbc.queryForObject("select count(*) from sms_alerts where kind = 'DEFERRAL_STILL_SET' and acknowledged_at is null",
				Integer.class)).isZero();
	}

	@Test
	void aCountryWhoseOnlyProviderLacksItsCredentialIsRefusedAndTheMessageNamesTheVariableNotAValue() {
		this.harness.gatewayProvider("lacking", this.server, true);
		this.harness.routeCountry(null, "lacking");
		this.secrets.clear();
		List<String> problems = check("prod", "routed", false).problems();
		assertThat(problems).anyMatch((p) -> p.contains("provider lacking") && p.contains(SmsTestHarness.SECRET_NAME));
		assertThatThrownBy(() -> check("prod", "routed", false).run(new DefaultApplicationArguments()))
			.hasMessageContaining(SmsTestHarness.SECRET_NAME)
			.hasMessageNotContaining(SmsTestHarness.SECRET_VALUE);
	}

	@Test
	void aSwitchedOffOrMissingProviderIsAProblemAndAFallbackThatIsNotReadyIsOnlyAWarning() {
		this.harness.gatewayProvider("good", this.server, true);
		this.harness.gatewayProvider("off", this.server, true);
		this.harness.routeCountry(null, "good", "off");
		this.jdbc.update("update sms_providers set enabled = false where id = 'off'");
		this.registry.evict();
		assertThat(check("prod", "routed", false).problems()).isEmpty();
		this.jdbc.update("update sms_providers set enabled = false where id = 'good'");
		this.registry.evict();
		assertThat(check("prod", "routed", false).problems()).anyMatch((p) -> p.contains("switched off"));
		this.jdbc.update("delete from sms_providers");
		this.registry.evict();
		assertThat(check("prod", "routed", false).problems()).anyMatch((p) -> p.contains("does not exist"));
	}

}
