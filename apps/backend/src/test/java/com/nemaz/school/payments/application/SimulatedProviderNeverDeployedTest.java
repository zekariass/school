package com.nemaz.school.payments.application;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.ProviderStatus;
import com.nemaz.school.payments.infrastructure.SimulatedPaymentProperties;
import com.nemaz.school.payments.infrastructure.SimulatedPaymentProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The simulated provider confirms payments without money, so it can never run deployed. Three independent guards, each tested
 * here or next to its code: the adapter bean exists only in the local and test profiles and only when switched on (this class);
 * the provider registry refuses a simulated adapter outside those profiles (this class); {@code DeploymentConfigValidator}
 * refuses the switch in every other profile ({@code DeploymentConfigValidatorTest}).
 */
class SimulatedProviderNeverDeployedTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(SimulatedPaymentProvider.class)
		.withBean(Clock.class, Clock::systemUTC)
		.withBean(JsonMapper.class, JsonMapper::new)
		.withBean(SimulatedPaymentProperties.class, () -> new SimulatedPaymentProperties(true, "unit-test-key", Duration.ofMinutes(5)));

	private ApplicationContextRunner inProfile(String profile, boolean enabled) {
		return this.runner.withPropertyValues("school.payments.simulated.enabled=" + enabled)
			.withInitializer((context) -> {
				if (profile != null) {
					context.getEnvironment().setActiveProfiles(profile);
				}
			});
	}

	@Test
	void theAdapterIsNeverCreatedInADeployedProfileEvenWhenSwitchedOn() {
		for (String profile : new String[] { "staging", "prod", "deployed", null }) {
			inProfile(profile, true).run((context) -> assertThat(context).as(String.valueOf(profile))
				.doesNotHaveBean(SimulatedPaymentProvider.class));
		}
	}

	@Test
	void theAdapterExistsOnlyInLocalOrTestAndOnlyWhenSwitchedOn() {
		inProfile("test", true).run((context) -> assertThat(context).hasSingleBean(SimulatedPaymentProvider.class));
		inProfile("local", true).run((context) -> assertThat(context).hasSingleBean(SimulatedPaymentProvider.class));
		inProfile("test", false).run((context) -> assertThat(context).doesNotHaveBean(SimulatedPaymentProvider.class));
		inProfile("local", false).run((context) -> assertThat(context).doesNotHaveBean(SimulatedPaymentProvider.class));
	}

	@Test
	void theRegistryRefusesASimulatedAdapterOutsideLocalAndTest() {
		PaymentProvider simulated = new FakeAdapter(true);
		for (String[] profiles : new String[][] { { "prod" }, { "staging" }, {}, { "test", "prod" }, { "local", "staging" } }) {
			MockEnvironment env = new MockEnvironment();
			env.setActiveProfiles(profiles);
			assertThatThrownBy(() -> new PaymentProviders(List.of(simulated), null, env)).as(String.join(",", profiles))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("simulated payment provider");
		}
		MockEnvironment test = new MockEnvironment();
		test.setActiveProfiles("test");
		assertThat(new PaymentProviders(List.of(simulated), null, test).adapter("FAKE")).isPresent();
		// a real adapter is fine anywhere
		MockEnvironment prod = new MockEnvironment();
		prod.setActiveProfiles("prod");
		assertThat(new PaymentProviders(List.of(new FakeAdapter(false)), null, prod).adapter("FAKE")).isPresent();
	}

	private record FakeAdapter(boolean simulated) implements PaymentProvider {

		@Override
		public String code() {
			return "FAKE";
		}

		@Override
		public boolean supportsCurrency(String currencyCode) {
			return true;
		}

		@Override
		public CheckoutSession createCheckout(CheckoutRequest request) {
			return new CheckoutSession(null, null);
		}

		@Override
		public ProviderStatus queryStatus(StatusQuery query) {
			return ProviderStatus.notFound();
		}

		@Override
		public WebhookNotice verifyWebhook(WebhookRequest request) {
			return null;
		}

	}

}
