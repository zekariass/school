package com.nemaz.school.payments.domain;

import java.time.Instant;
import java.util.Map;

/**
 * The provider port (spec §61): one adapter per payment provider, registered as a bean whose {@link #code()} is a row of
 * {@code payment_providers}. Which adapters a country may use is data ({@code country_payment_providers}), never code.
 * <p>
 * Rules for adapters (M22b, docs in the module README):
 * <ul>
 * <li>Credentials come from configuration (the secrets store) only; they are never logged, audited, returned or put in an
 * exception message, and every object that holds one has a redacting {@code toString}.</li>
 * <li>{@link #verifyWebhook} checks the signature <em>first</em>, with a constant-time comparison, before it parses anything,
 * and refuses a stale timestamp where the provider signs one. It never logs the body or the signature, and its exceptions carry
 * a reason code only (a parser's message can quote the body).</li>
 * <li>{@link #queryStatus} asks the provider's own API, server to server, and maps the answer into {@link ProviderStatus}; an
 * unknown or missing field is never read as success.</li>
 * <li>Every network failure, timeout or 5xx is a {@link ProviderUnavailableException}; nothing else of the provider's answer
 * (a raw body, a payer's name or phone) leaves the adapter.</li>
 * </ul>
 */
public interface PaymentProvider {

	/** The provider code: a row of {@code payment_providers}. */
	String code();

	/**
	 * True only for a test double (the simulated provider). The registry refuses to start with one outside the local and test
	 * profiles, on top of {@code DeploymentConfigValidator} and the adapter's own profile condition.
	 */
	default boolean simulated() {
		return false;
	}

	/** Whether this provider can collect money in {@code currencyCode}. */
	boolean supportsCurrency(String currencyCode);

	/** Opens a checkout for one payment, named by our merchant reference (idempotent at the provider for the same reference). */
	CheckoutSession createCheckout(CheckoutRequest request);

	/** The provider's own record of the payment with our merchant reference, asked server to server. */
	ProviderStatus queryStatus(StatusQuery query);

	/**
	 * Verifies a webhook's signature (and timestamp, where signed) and extracts the notice. Throws
	 * {@link InvalidWebhookException} for anything that is not a correctly signed, well-formed, fresh notice.
	 */
	WebhookNotice verifyWebhook(WebhookRequest request);

	/**
	 * What the core asks a provider to open.
	 *
	 * @param merchantReference our reference (128 random bits): the provider's idempotency key and what its webhook names
	 * @param amountMinor the amount due, from the payable's owner
	 * @param currencyCode ISO 4217
	 * @param countryCode the country whose provider this is
	 * @param returnUrl where the provider sends the payer back (from configuration; {@code null} when none is configured)
	 * @param expiresAt when the checkout must stop accepting money
	 */
	record CheckoutRequest(String merchantReference, long amountMinor, String currencyCode, String countryCode, String returnUrl,
			Instant expiresAt) {

		@Override
		public String toString() {
			return "CheckoutRequest[" + this.currencyCode + " " + this.amountMinor + "]";
		}

	}

	/**
	 * An opened checkout.
	 *
	 * @param providerReference the provider's id of the checkout or transaction ({@code null} when it only knows ours)
	 * @param checkoutUrl where the payer completes the payment (a bearer link for that payment: never logged)
	 */
	record CheckoutSession(String providerReference, String checkoutUrl) {

		@Override
		public String toString() {
			return "CheckoutSession[redacted]";
		}

	}

	/**
	 * The references a status query names, and the currency the payment was opened in. The currency is there only so that an
	 * adapter whose provider reports an amount in major units can express it in minor units when the answer does not name its
	 * own currency; an adapter never reports it back as the provider's currency (an answer without a currency stays without
	 * one, and {@link PaymentMatch} then refuses success).
	 */
	record StatusQuery(String merchantReference, String providerReference, String currencyCode) {

		/** A query by references only. */
		public StatusQuery(String merchantReference, String providerReference) {
			this(merchantReference, providerReference, null);
		}

		@Override
		public String toString() {
			return "StatusQuery[redacted]";
		}

	}

	/**
	 * A webhook as received: lower-case header names (first value of each), the query parameters of the URL it was posted to
	 * (first value of each, bounded: a provider that signs nothing is authenticated by a per-payment token in the notification
	 * URL we gave it), and the body bytes, at most the configured size. Never logged ({@code toString} is redacted).
	 */
	record WebhookRequest(Map<String, String> headers, Map<String, String> query, byte[] body, Instant receivedAt) {

		/** A webhook posted to a URL without query parameters. */
		public WebhookRequest(Map<String, String> headers, byte[] body, Instant receivedAt) {
			this(headers, Map.of(), body, receivedAt);
		}

		public WebhookRequest {
			headers = (headers != null) ? headers : Map.of();
			query = (query != null) ? query : Map.of();
		}

		@Override
		public String toString() {
			return "WebhookRequest[redacted, " + ((this.body != null) ? this.body.length : 0) + " bytes]";
		}

	}

	/**
	 * What a verified webhook says. Only a doorbell: the core never trusts a status or an amount in a webhook body and always
	 * asks {@link #queryStatus} itself.
	 *
	 * @param eventId the provider's event id (the unit of "once per event")
	 * @param merchantReference the payment it is about (our reference)
	 * @param providerReference the provider's reference, when it sends one
	 */
	record WebhookNotice(String eventId, String merchantReference, String providerReference) {

		@Override
		public String toString() {
			return "WebhookNotice[redacted]";
		}

	}

}
