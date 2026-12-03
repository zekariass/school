package com.nemaz.school.payments.infrastructure;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.payments.providers.chapa.*}: the Chapa adapter (M22b). Credentials come from the environment (the secrets
 * store) only: never the database, a log, an audit row, an event, an error or {@code toString} (redacted here).
 * {@code DeploymentConfigValidator} refuses a deployed profile that switches the adapter on without them. Switching the
 * adapter on does not let anybody pay: a country uses it only once an operator enables it in {@code country_payment_providers}.
 *
 * @param enabled whether the adapter bean exists (default off)
 * @param baseUrl the API root ({@code https://api.chapa.co} per developer.chapa.co; the paths {@code /v1/transaction/...} are
 * appended)
 * @param secretKey the merchant's secret API key (bearer token; {@code SCHOOL_PAYMENTS_CHAPA_SECRET_KEY})
 * @param webhookSecret the "secret hash" set in the Chapa dashboard's Webhooks tab: the key of the {@code x-chapa-signature}
 * HMAC ({@code SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET})
 * @param currencies the ISO 4217 codes this merchant account collects in ({@code SCHOOL_PAYMENTS_CHAPA_CURRENCIES}); empty:
 * none, so the adapter is never chosen
 * @param expectedMode {@code live} or {@code test} when set: a verify answer of the other mode is never taken (a test-mode
 * success must not count in production)
 * @param connectTimeout connect timeout
 * @param requestTimeout timeout of one request
 * @param maxCallsPerMinute calls per minute from one instance (the provider's limit, respected)
 * @param failureThreshold failures in a row that open the circuit
 * @param openFor how long the circuit stays open
 */
@ConfigurationProperties("school.payments.providers.chapa")
public record ChapaProperties(@DefaultValue("false") boolean enabled, @DefaultValue("https://api.chapa.co") URI baseUrl,
		String secretKey, String webhookSecret, List<String> currencies, String expectedMode,
		@DefaultValue("PT5S") Duration connectTimeout, @DefaultValue("PT20S") Duration requestTimeout,
		@DefaultValue("120") int maxCallsPerMinute, @DefaultValue("5") int failureThreshold,
		@DefaultValue("PT30S") Duration openFor) {

	public ChapaProperties {
		currencies = (currencies != null) ? currencies.stream().filter((c) -> c != null && !c.isBlank()).toList() : List.of();
	}

	@Override
	public String toString() {
		return "ChapaProperties[enabled=" + this.enabled + ", redacted]";
	}

}
