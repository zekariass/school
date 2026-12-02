package com.nemaz.school.payments.infrastructure;

import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.nemaz.school.payments.domain.InvalidWebhookException;
import com.nemaz.school.payments.domain.InvalidWebhookException.Reason;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.ProviderStatus;
import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import com.nemaz.school.payments.infrastructure.ProviderHttpClient.Answer;
import com.nemaz.school.reference.ReferenceData;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/**
 * The Chapa adapter (M22b), built from Chapa's public developer documentation (developer.chapa.co, read on 2 December 2026;
 * the pages and fields relied on are listed in {@code docs/as-built/M22b.md}). Exists only when
 * {@code school.payments.providers.chapa.enabled=true}; a country uses it only when an operator enables it in
 * {@code country_payment_providers}.
 * <ul>
 * <li><b>Checkout:</b> {@code POST /v1/transaction/initialize} with the secret key as a bearer token and exactly
 * {@code amount} (major units, a decimal string), {@code currency}, {@code tx_ref} (our merchant reference) and
 * {@code return_url}. No payer name, e-mail or phone is sent (all optional at Chapa), and no {@code callback_url} (Chapa calls
 * it with an unauthenticated GET; the signed webhook and our own query replace it). The answer's {@code data.checkout_url} is
 * the link. A create is never repeated (a second one with the same {@code tx_ref} is refused by Chapa as used before).</li>
 * <li><b>Status:</b> {@code GET /v1/transaction/verify/{tx_ref}}. {@code data.status} {@code success} is SUCCEEDED,
 * {@code pending} PENDING, {@code failed}/{@code failed/cancelled} FAILED, {@code cancelled} CANCELLED, anything else PENDING
 * (an unknown value is never success). {@code data.tx_ref}, {@code data.reference}, {@code data.amount} (a number or a decimal
 * string, in major units) and {@code data.currency} are reported as they are; {@code PaymentMatch} compares them. A 404
 * ("Invalid transaction or Transaction not found", "Payment not paid yet") is NOT_FOUND. An answer without
 * {@code status: success}, or of the wrong {@code mode} when {@code expected-mode} is set, is never read as anything.</li>
 * <li><b>Webhook:</b> only {@code x-chapa-signature} = hex HMAC-SHA256(secret hash, raw body) is accepted, compared in constant
 * time before the body is parsed. The {@code chapa-signature} header (an HMAC of the secret by itself, the same for every
 * notice) is not accepted: it does not bind the body. Chapa signs no timestamp and sends no event id, so the event id is the
 * SHA-256 of the signed body (an identical redelivery is a replay); the webhook stays a doorbell for our own status query.
 * Only {@code charge.*} events name a payment ({@code tx_ref}).</li>
 * </ul>
 */
@Component
@ConditionalOnBooleanProperty("school.payments.providers.chapa.enabled")
public class ChapaPaymentProvider implements PaymentProvider {

	public static final String CODE = "CHAPA";

	/** The signature header (lower case: the intake hands adapters lower-case header names). */
	static final String SIGNATURE_HEADER = "x-chapa-signature";

	private static final Pattern HEX_SHA256 = Pattern.compile("^[0-9A-Fa-f]{64}$");

	private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

	private static final int MAX_CHECKOUT_URL = 2048;

	private final ProviderHttpClient http;

	private final ProviderAmounts amounts;

	private final byte[] webhookKey;

	private final String bearer;

	private final List<String> currencies;

	private final String expectedMode;

	@Autowired
	ChapaPaymentProvider(ChapaProperties props, ReferenceData reference, Clock clock) {
		this(props, new ProviderAmounts(reference), clock);
	}

	ChapaPaymentProvider(ChapaProperties props, ProviderAmounts amounts, Clock clock) {
		if (blank(props.secretKey()) || blank(props.webhookSecret())) {
			throw new IllegalStateException("school.payments.providers.chapa.secret-key and webhook-secret are required when the "
					+ "Chapa adapter is on");
		}
		this.http = new ProviderHttpClient(CODE, props.baseUrl(), props.connectTimeout(), props.requestTimeout(),
				props.maxCallsPerMinute(), props.failureThreshold(), props.openFor(), clock);
		this.amounts = amounts;
		this.webhookKey = ProviderJson.utf8(props.webhookSecret());
		this.bearer = "Bearer " + props.secretKey().trim();
		this.currencies = props.currencies().stream().map((c) -> c.trim().toUpperCase(Locale.ROOT)).toList();
		this.expectedMode = blank(props.expectedMode()) ? null : props.expectedMode().trim().toLowerCase(Locale.ROOT);
	}

	@Override
	public String code() {
		return CODE;
	}

	@Override
	public boolean supportsCurrency(String currencyCode) {
		return currencyCode != null && CURRENCY.matcher(currencyCode).matches() && this.currencies.contains(currencyCode);
	}

	@Override
	public CheckoutSession createCheckout(CheckoutRequest request) {
		String reference = requireToken(request.merchantReference());
		if (!supportsCurrency(request.currencyCode())) {
			throw new ProviderUnavailableException("chapa_currency_not_supported");
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("amount", this.amounts.toMajor(request.amountMinor(), request.currencyCode()));
		body.put("currency", request.currencyCode());
		body.put("tx_ref", reference);
		if (request.returnUrl() != null) {
			body.put("return_url", request.returnUrl());
		}
		Answer answer = this.http.postJson("initialize", "/v1/transaction/initialize", auth(), ProviderJson.write(body));
		JsonNode json = ProviderJson.parse(answer.body());
		if (!answer.ok() || !"success".equals(ProviderJson.text(json, "status"))) {
			throw new ProviderUnavailableException(answer.ok() ? "chapa_checkout_failed" : "chapa_checkout_refused");
		}
		String url = ProviderJson.text(ProviderJson.object(json, "data"), "checkout_url");
		if (url == null || !url.startsWith("https://") || url.length() > MAX_CHECKOUT_URL) {
			throw new ProviderUnavailableException("chapa_answer_malformed");
		}
		// Chapa's initialize answer carries no id of its own: its reference arrives with the status query
		return new CheckoutSession(null, url);
	}

	@Override
	public ProviderStatus queryStatus(StatusQuery query) {
		String reference = requireToken(query.merchantReference());
		Answer answer = this.http.get("verify", "/v1/transaction/verify/" + reference, auth());
		if (answer.status() == 404) {
			return ProviderStatus.notFound();
		}
		JsonNode json = ProviderJson.parse(answer.body());
		if (!answer.ok()) {
			throw new ProviderUnavailableException("chapa_verify_refused");
		}
		if (json == null) {
			throw new ProviderUnavailableException("chapa_answer_malformed");
		}
		if (!"success".equals(ProviderJson.text(json, "status"))) {
			// HTTP 200 with a failure body: nothing in it is read
			throw new ProviderUnavailableException("chapa_verify_failed");
		}
		JsonNode data = ProviderJson.object(json, "data");
		if (data == null) {
			throw new ProviderUnavailableException("chapa_answer_malformed");
		}
		if (this.expectedMode != null) {
			String mode = ProviderJson.text(data, "mode");
			if (mode == null || !this.expectedMode.equals(mode.trim().toLowerCase(Locale.ROOT))) {
				throw new ProviderUnavailableException("chapa_mode_mismatch");
			}
		}
		String currency = ProviderJson.text(data, "currency");
		String reportedCurrency = (currency != null) ? currency.trim().toUpperCase(Locale.ROOT) : null;
		Long amount = (reportedCurrency != null) ? this.amounts.toMinor(data.get("amount"), reportedCurrency) : null;
		return new ProviderStatus(status(ProviderJson.text(data, "status")), ProviderJson.token(data, "tx_ref"),
				ProviderJson.token(data, "reference"), ProviderJson.token(data, "reference"), amount, reportedCurrency);
	}

	static ProviderPaymentStatus status(String value) {
		if (value == null) {
			return ProviderPaymentStatus.PENDING;
		}
		return switch (value.trim().toLowerCase(Locale.ROOT)) {
			case "success" -> ProviderPaymentStatus.SUCCEEDED;
			case "failed", "failed/cancelled" -> ProviderPaymentStatus.FAILED;
			case "cancelled", "canceled" -> ProviderPaymentStatus.CANCELLED;
			default -> ProviderPaymentStatus.PENDING;
		};
	}

	@Override
	public WebhookNotice verifyWebhook(WebhookRequest request) {
		String header = request.headers().get(SIGNATURE_HEADER);
		if (header == null || !HEX_SHA256.matcher(header.trim()).matches()) {
			throw new InvalidWebhookException(Reason.SIGNATURE_MISSING);
		}
		byte[] provided = HexFormat.of().parseHex(header.trim().toLowerCase(Locale.ROOT));
		byte[] expected = ProviderJson.hmacSha256(this.webhookKey, request.body());
		if (!MessageDigest.isEqual(expected, provided)) {
			throw new InvalidWebhookException(Reason.SIGNATURE_MISMATCH);
		}
		JsonNode json = ProviderJson.parse(request.body());
		String event = ProviderJson.text(json, "event");
		String reference = ProviderJson.token(json, "tx_ref");
		if (event == null || !event.startsWith("charge.") || reference == null) {
			throw new InvalidWebhookException(Reason.MALFORMED);
		}
		return new WebhookNotice("sha256:" + ProviderJson.sha256Hex(request.body()), reference,
				ProviderJson.token(json, "reference"));
	}

	private Map<String, String> auth() {
		return Map.of("Authorization", this.bearer);
	}

	private static String requireToken(String reference) {
		if (reference == null || !ProviderJson.TOKEN.matcher(reference).matches()) {
			throw new ProviderUnavailableException("chapa_reference_invalid");
		}
		return reference;
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

	@Override
	public String toString() {
		return "ChapaPaymentProvider[redacted]";
	}

}
