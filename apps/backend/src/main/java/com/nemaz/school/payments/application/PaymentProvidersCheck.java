package com.nemaz.school.payments.application;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a deployed instance on which a country enables a payment provider whose adapter is not configured (M22b):
 * the adapter is switched off or {@code DeploymentConfigValidator} would have refused its missing credentials, so the
 * country's payers would silently fall back to another provider or to none. The fix is to configure the adapter (its
 * environment variables) or to disable the row. In the local and test profiles it only warns.
 */
@Component
class PaymentProvidersCheck implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(PaymentProvidersCheck.class);

	private final PaymentProviders providers;

	private final Environment env;

	PaymentProvidersCheck(PaymentProviders providers, Environment env) {
		this.providers = providers;
		this.env = env;
	}

	@Override
	public void run(ApplicationArguments args) {
		List<String> missing = this.providers.enabledWithoutAdapter();
		if (missing.isEmpty()) {
			return;
		}
		String message = "A country enables payment providers that are not configured on this instance: " + String.join(", ", missing)
				+ ". Configure the adapter (school.payments.providers.<code>.*) or set country_payment_providers.is_enabled = false.";
		boolean development = this.env.acceptsProfiles(Profiles.of("local", "test"))
				&& !this.env.acceptsProfiles(Profiles.of("staging", "prod", "deployed"));
		if (development) {
			log.warn(message);
			return;
		}
		throw new IllegalStateException(message);
	}

}
