package com.nemaz.school.payments.application;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Reports, as an ERROR at start, a country that enables a payment provider whose adapter is not configured on this instance
 * (M22b): the registry skips such a row, so the country's payers silently have one provider fewer (or none). It never refuses to
 * start: the row is operator data, and one database row must not be able to take the whole platform down at the next deploy.
 * The fix is to configure the adapter (its environment variables) or to set the row's {@code is_enabled = false}.
 */
@Component
class PaymentProvidersCheck implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(PaymentProvidersCheck.class);

	private final PaymentProviders providers;

	PaymentProvidersCheck(PaymentProviders providers) {
		this.providers = providers;
	}

	@Override
	public void run(ApplicationArguments args) {
		List<String> missing = this.providers.enabledWithoutAdapter();
		if (missing.isEmpty()) {
			return;
		}
		String message = "A country enables payment providers that are not configured on this instance: " + String.join(", ", missing)
				+ ". Configure the adapter (school.payments.providers.<code>.*) or set country_payment_providers.is_enabled = false.";
		// Reported loudly, never a refusal to start: this is operator data, and an instance that will not start because of one
		// database row is an outage of the whole platform. The registry already skips the row (no payment is opened with an adapter
		// that is not configured), so the only effect is that this country has one provider fewer until the row or the
		// configuration is fixed.
		log.error(message);
	}

}
