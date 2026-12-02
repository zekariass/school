package com.nemaz.school.payments.infrastructure;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.payments.simulated.*}: the simulated provider of local development and the tests. {@code enabled} is refused by
 * every deployed profile ({@code DeploymentConfigValidator}); the adapter also exists only in the local and test profiles.
 *
 * @param enabled whether the adapter is registered (default off)
 * @param webhookSecret the HMAC key it signs its webhooks with (a development value, in the repository: never a secret)
 * @param tolerance how old a signed webhook timestamp may be
 */
@ConfigurationProperties("school.payments.simulated")
public record SimulatedPaymentProperties(@DefaultValue("false") boolean enabled, String webhookSecret,
		@DefaultValue("PT5M") Duration tolerance) {

	@Override
	public String toString() {
		return "SimulatedPaymentProperties[enabled=" + this.enabled + ", redacted]";
	}

}
