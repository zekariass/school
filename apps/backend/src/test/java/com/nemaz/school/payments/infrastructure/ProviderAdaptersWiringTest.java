package com.nemaz.school.payments.infrastructure;

import java.time.Clock;

import com.nemaz.school.reference.ReferenceData;
import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real adapters exist only when switched on, and then only with their credentials: an adapter switched on without them
 * stops the start (a deployed profile is refused earlier by {@code DeploymentConfigValidator}, with every missing setting
 * named). Switching one on enables it for no country: that is a row of {@code country_payment_providers}.
 */
class ProviderAdaptersWiringTest {

	@Configuration
	@EnableConfigurationProperties({ ChapaProperties.class, ArifPayProperties.class })
	static class Properties {

	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(Properties.class, ChapaPaymentProvider.class, ArifPayPaymentProvider.class)
		.withBean(Clock.class, Clock::systemUTC)
		.withBean(ReferenceData.class, TestCurrencies::new);

	@Test
	void bothAdaptersAreOffByDefault() {
		this.runner.run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(ChapaPaymentProvider.class);
			assertThat(context).doesNotHaveBean(ArifPayPaymentProvider.class);
		});
	}

	@Test
	void anAdapterSwitchedOnWithItsCredentialsExists() {
		this.runner
			.withPropertyValues("school.payments.providers.chapa.enabled=true",
					"school.payments.providers.chapa.secret-key=wiring-test-key-1234567890abc",
					"school.payments.providers.chapa.webhook-secret=wiring-test-webhook-secret-hash-xyz987",
					"school.payments.providers.chapa.currencies=ETB")
			.run((context) -> {
				assertThat(context).hasSingleBean(ChapaPaymentProvider.class);
				assertThat(context.getBean(ChapaPaymentProvider.class).supportsCurrency("ETB")).isTrue();
				assertThat(context).doesNotHaveBean(ArifPayPaymentProvider.class);
			});
		this.runner
			.withPropertyValues("school.payments.providers.arifpay.enabled=true",
					"school.payments.providers.arifpay.base-url=https://gateway.example.net",
					"school.payments.providers.arifpay.api-key=wiring-test-arifpay-key-123456",
					"school.payments.providers.arifpay.webhook-secret=wiring-test-our-notify-key-0123456789xyz",
					"school.payments.providers.arifpay.notify-url=https://api.example.org/api/v1/payments/webhooks/ARIFPAY",
					"school.payments.providers.arifpay.currencies=ETB")
			.run((context) -> assertThat(context).hasSingleBean(ArifPayPaymentProvider.class));
	}

	@Test
	void anAdapterSwitchedOnWithoutCredentialsStopsTheStartWithoutEchoingAnything() {
		this.runner.withPropertyValues("school.payments.providers.chapa.enabled=true",
				"school.payments.providers.chapa.secret-key=only-the-key-is-set-0000")
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure()).hasStackTraceContaining("webhook-secret")
					.satisfies((failure) -> assertThat(failure.toString()).doesNotContain("only-the-key-is-set-0000"));
			});
		this.runner.withPropertyValues("school.payments.providers.arifpay.enabled=true")
			.run((context) -> assertThat(context).hasFailed());
	}

}
