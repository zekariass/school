package com.nemaz.school.payments.application;

import java.util.List;
import java.util.Set;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.ProviderStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Country-aware provider choice (M22b): which adapter a payment uses comes only from {@code country_payment_providers} (enabled
 * rows, in {@code sort_order}), the adapters configured on the instance and the currencies they collect. A country switches
 * between providers by data only. The registry is built here with stand-in adapters carrying the real provider codes (the real
 * adapters' HTTP behaviour is covered by their contract tests), against the real table, for a country no other test uses.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PaymentProviderSelectionTest {

	/** A seeded country that no other payment test enables a provider for. */
	private static final String COUNTRY = "KE";

	private static final String CURRENCY = "KES";

	@Autowired
	JdbcClient jdbcClient;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	Environment env;

	@AfterEach
	void removeTheRows() {
		this.jdbc.update("delete from country_payment_providers where country_code = ?", COUNTRY);
	}

	private PaymentProviders registry(PaymentProvider... adapters) {
		return new PaymentProviders(List.of(adapters), this.jdbcClient, this.env);
	}

	private void enable(String provider, boolean enabled, int sortOrder) {
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, ?, ?, ?)
				on conflict (country_code, provider_code) do update set is_enabled = excluded.is_enabled, sort_order = excluded.sort_order""",
				COUNTRY, provider, enabled, sortOrder);
	}

	private static String chosen(PaymentProviders registry, String requested) {
		return registry.choose(COUNTRY, CURRENCY, requested).map(PaymentProvider::code).orElse(null);
	}

	@Test
	void theProviderRowsAreSeededAndNoCountryEnablesThem() {
		assertThat(this.jdbc.queryForList("select code from payment_providers where code in ('CHAPA', 'ARIFPAY')", String.class))
			.containsExactlyInAnyOrder("CHAPA", "ARIFPAY");
		assertThat(this.jdbc.queryForObject(
				"select count(*) from country_payment_providers where provider_code in ('CHAPA', 'ARIFPAY')", Integer.class))
			.isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from payment_provider_methods", Integer.class)).isZero();
	}

	@Test
	void aCountryWithNoEnabledProviderHasNone() {
		PaymentProviders registry = registry(new Stand("CHAPA", CURRENCY), new Stand("ARIFPAY", CURRENCY));
		assertThat(registry.available(COUNTRY, CURRENCY)).isEmpty();
		assertThat(chosen(registry, null)).isNull();
		assertThat(chosen(registry, "CHAPA")).isNull();
		enable("CHAPA", false, 0);
		assertThat(chosen(registry, null)).isNull();
		assertThat(chosen(registry, "CHAPA")).isNull();
	}

	@Test
	void aCountryWithTwoEnabledProvidersFollowsTheConfiguredChoiceAndSwitchesByData() {
		PaymentProviders registry = registry(new Stand("CHAPA", CURRENCY), new Stand("ARIFPAY", CURRENCY));
		enable("CHAPA", true, 1);
		enable("ARIFPAY", true, 0);
		assertThat(registry.available(COUNTRY, CURRENCY)).extracting(PaymentProvider::code).containsExactly("ARIFPAY", "CHAPA");
		assertThat(chosen(registry, null)).isEqualTo("ARIFPAY");
		// the operator moves the country to the other provider: one update, no deployment
		enable("CHAPA", true, 0);
		enable("ARIFPAY", true, 1);
		assertThat(chosen(registry, null)).isEqualTo("CHAPA");
		// or switches one off
		enable("CHAPA", false, 0);
		assertThat(chosen(registry, null)).isEqualTo("ARIFPAY");
		assertThat(chosen(registry, "CHAPA")).as("a disabled provider cannot be requested").isNull();
		// a payer may name any enabled provider of the country, and nothing else
		enable("CHAPA", true, 0);
		assertThat(chosen(registry, "ARIFPAY")).isEqualTo("ARIFPAY");
		assertThat(chosen(registry, "SIMULATED")).isNull();
		// another country's rows change nothing here
		assertThat(registry.available("ET", CURRENCY)).extracting(PaymentProvider::code).doesNotContain("CHAPA", "ARIFPAY");
	}

	@Test
	void anEnabledProviderWithoutAnAdapterOrForAnotherCurrencyIsNotOffered() {
		enable("CHAPA", true, 0);
		enable("ARIFPAY", true, 1);
		// only ArifPay is configured on this instance, and it collects another currency
		PaymentProviders otherCurrency = registry(new Stand("ARIFPAY", "USD"));
		assertThat(otherCurrency.available(COUNTRY, CURRENCY)).isEmpty();
		PaymentProviders onlyArifPay = registry(new Stand("ARIFPAY", CURRENCY));
		assertThat(chosen(onlyArifPay, null)).isEqualTo("ARIFPAY");
		assertThat(onlyArifPay.enabledWithoutAdapter()).contains("CHAPA").doesNotContain("ARIFPAY");
	}

	@Test
	void aDeployedInstanceRefusesToStartWhenACountryEnablesAnUnconfiguredProvider(CapturedOutput output) {
		enable("CHAPA", true, 0);
		PaymentProviders unconfigured = registry(new Stand("ARIFPAY", CURRENCY));
		for (String profile : new String[] { "prod", "staging" }) {
			MockEnvironment deployed = new MockEnvironment();
			deployed.setActiveProfiles(profile);
			assertThatThrownBy(() -> new PaymentProvidersCheck(unconfigured, deployed).run(null)).as(profile)
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("CHAPA");
		}
		MockEnvironment test = new MockEnvironment();
		test.setActiveProfiles("test");
		new PaymentProvidersCheck(unconfigured, test).run(null);
		assertThat(output.getAll()).contains("not configured on this instance: CHAPA");
		// configured: nothing to say
		MockEnvironment prod = new MockEnvironment();
		prod.setActiveProfiles("prod");
		PaymentProviders configured = registry(new Stand("CHAPA", CURRENCY), new Stand("ARIFPAY", CURRENCY));
		assertThat(configured.enabledWithoutAdapter()).doesNotContain("CHAPA", "ARIFPAY");
	}

	/** A stand-in adapter with a real provider code. */
	private record Stand(String code, String currency) implements PaymentProvider {

		@Override
		public boolean supportsCurrency(String currencyCode) {
			return Set.of(this.currency).contains(currencyCode);
		}

		@Override
		public CheckoutSession createCheckout(CheckoutRequest request) {
			throw new UnsupportedOperationException();
		}

		@Override
		public ProviderStatus queryStatus(StatusQuery query) {
			throw new UnsupportedOperationException();
		}

		@Override
		public WebhookNotice verifyWebhook(WebhookRequest request) {
			throw new UnsupportedOperationException();
		}

	}

}
