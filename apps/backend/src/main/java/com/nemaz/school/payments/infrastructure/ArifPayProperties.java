package com.nemaz.school.payments.infrastructure;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.payments.providers.arifpay.*}: the ArifPay adapter (M22b). Credentials come from the environment (the secrets
 * store) only: never the database, a log, an audit row, an event, an error or {@code toString} (redacted here).
 * {@code DeploymentConfigValidator} refuses a deployed profile that switches the adapter on without them. Switching the
 * adapter on does not let anybody pay: a country uses it only once an operator enables it in {@code country_payment_providers}.
 *
 * @param enabled whether the adapter bean exists (default off)
 * @param baseUrl the gateway's API root as ArifPay gives it to the merchant ({@code SCHOOL_PAYMENTS_ARIFPAY_BASE_URL}; no
 * default: ArifPay's documentation asks merchants to confirm the production host with them)
 * @param apiKey the merchant's API key, sent as {@code x-arifpay-key} ({@code SCHOOL_PAYMENTS_ARIFPAY_API_KEY})
 * @param webhookSecret <b>our own</b> random key (ArifPay signs nothing): the HMAC key of the per-payment token we put in the
 * notification URL ({@code SCHOOL_PAYMENTS_ARIFPAY_WEBHOOK_SECRET}, at least 32 characters)
 * @param notifyUrl the public URL of our webhook, {@code https://<api host>/api/v1/payments/webhooks/ARIFPAY}
 * ({@code SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL}); the adapter adds the payment's token to it
 * @param currencies the ISO 4217 codes this merchant account collects in ({@code SCHOOL_PAYMENTS_ARIFPAY_CURRENCIES}); empty:
 * none, so the adapter is never chosen
 * @param sandbox use the developer-portal sandbox routes ({@code /api/sandbox/...}); refused in production
 * @param itemName the line-item name shown on ArifPay's checkout page (never a child's name or an invoice text)
 * @param connectTimeout connect timeout
 * @param requestTimeout timeout of one request
 * @param maxCallsPerMinute calls per minute from one instance (the provider's limit, respected)
 * @param failureThreshold failures in a row that open the circuit
 * @param openFor how long the circuit stays open
 */
@ConfigurationProperties("school.payments.providers.arifpay")
public record ArifPayProperties(@DefaultValue("false") boolean enabled, URI baseUrl, String apiKey, String webhookSecret,
		URI notifyUrl, List<String> currencies, @DefaultValue("false") boolean sandbox,
		@DefaultValue("Payment") String itemName, @DefaultValue("PT5S") Duration connectTimeout,
		@DefaultValue("PT20S") Duration requestTimeout, @DefaultValue("120") int maxCallsPerMinute,
		@DefaultValue("5") int failureThreshold, @DefaultValue("PT30S") Duration openFor) {

	/** The shortest webhook key accepted (it is ours, so it can be long and random). */
	public static final int MIN_WEBHOOK_SECRET_LENGTH = 32;

	public ArifPayProperties {
		currencies = (currencies != null) ? currencies.stream().filter((c) -> c != null && !c.isBlank()).toList() : List.of();
	}

	@Override
	public String toString() {
		return "ArifPayProperties[enabled=" + this.enabled + ", sandbox=" + this.sandbox + ", redacted]";
	}

}
