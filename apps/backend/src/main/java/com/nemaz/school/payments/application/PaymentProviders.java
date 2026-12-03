package com.nemaz.school.payments.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.nemaz.school.payments.domain.PaymentProvider;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The provider adapters of this instance and which of them a country may use. A provider is available for a payment only when
 * all of these hold: an adapter bean with its code exists, {@code country_payment_providers} enables it for the payable's
 * country (read on every call, never cached), and it supports the currency. No country or provider is named in code (D42).
 * <p>
 * A simulated adapter outside the local and test profiles stops the start (a third guard after the adapter's own profile
 * condition and {@code DeploymentConfigValidator}).
 */
@Component
public class PaymentProviders {

	private final Map<String, PaymentProvider> adapters = new LinkedHashMap<>();

	private final JdbcClient jdbc;

	PaymentProviders(List<PaymentProvider> adapters, JdbcClient jdbc, Environment env) {
		this.jdbc = jdbc;
		boolean development = env.acceptsProfiles(Profiles.of("local", "test"))
				&& !env.acceptsProfiles(Profiles.of("staging", "prod", "deployed"));
		for (PaymentProvider adapter : adapters) {
			if (adapter.simulated() && !development) {
				throw new IllegalStateException(
						"A simulated payment provider may only run in the local and test profiles (school.payments.simulated.enabled)");
			}
			if (this.adapters.putIfAbsent(adapter.code(), adapter) != null) {
				throw new IllegalStateException("Two payment provider adapters share the code " + adapter.code());
			}
		}
	}

	/** The adapter with this code, whether or not a country enables it (webhooks and status checks of existing payments). */
	public Optional<PaymentProvider> adapter(String code) {
		return Optional.ofNullable(this.adapters.get(code));
	}

	/** The adapters a payer in {@code countryCode} may use for {@code currencyCode}, in the country's order. */
	public List<PaymentProvider> available(String countryCode, String currencyCode) {
		List<String> codes = this.jdbc.sql("""
				select provider_code from country_payment_providers
				where country_code = :country and is_enabled
				order by sort_order, provider_code""").param("country", countryCode).query(String.class).list();
		return codes.stream()
			.map(this.adapters::get)
			.filter((adapter) -> adapter != null && adapter.supportsCurrency(currencyCode))
			.toList();
	}

	/**
	 * Provider codes that some country enables but that have no adapter on this instance (switched off, or its credentials
	 * missing): such a country silently has fewer providers than its rows say. {@link PaymentProvidersCheck} refuses to start a
	 * deployed instance with any.
	 */
	public List<String> enabledWithoutAdapter() {
		return this.jdbc.sql("""
				select distinct provider_code from country_payment_providers where is_enabled order by provider_code""")
			.query(String.class)
			.list()
			.stream()
			.filter((code) -> !this.adapters.containsKey(code))
			.toList();
	}

	/**
	 * The requested provider when it is available, else the country's first; empty when none is. "First" is the country's
	 * configured choice: the enabled row with the lowest {@code sort_order} (then the code), so an operator switches a country
	 * from one provider to another by changing data only (docs/ops/Runbook.md, "Switch a payment provider on for a country").
	 */
	public Optional<PaymentProvider> choose(String countryCode, String currencyCode, String requested) {
		List<PaymentProvider> available = available(countryCode, currencyCode);
		if (requested == null) {
			return available.stream().findFirst();
		}
		return available.stream().filter((adapter) -> adapter.code().equals(requested)).findFirst();
	}

}
