package com.nemaz.school.payments.infrastructure;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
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
 * The ArifPay adapter (M22b), built from ArifPay's public developer portal (developer.arifpay.net, read on 2 December 2026;
 * the pages and fields relied on are listed in {@code docs/as-built/M22b.md}). Exists only when
 * {@code school.payments.providers.arifpay.enabled=true}; a country uses it only when an operator enables it in
 * {@code country_payment_providers}.
 * <ul>
 * <li><b>Checkout:</b> {@code POST /api/checkout/session} with {@code x-arifpay-key} and {@code nonce} = our merchant
 * reference (ArifPay refuses a reused nonce, so a payment can never get two sessions), one line item of the amount (major
 * units), {@code currency}, the three redirect URLs (all our return page: the payer's return only triggers our own query) and
 * {@code notifyUrl}. No phone or e-mail is sent (optional for the hosted checkout page) and no {@code expireDate} (its time
 * zone is not documented). The answer's {@code data.sessionId} is the provider reference and {@code data.paymentUrl} the
 * link; a {@code data.totalAmount} other than ours refuses the checkout.</li>
 * <li><b>Status:</b> {@code GET /api/checkout/session/{sessionId}} with the merchant key (not {@code /api/verify/...}, which
 * ArifPay documents as not covered by the API-key check). {@code data.transaction.transactionStatus} {@code SUCCESS} is
 * SUCCEEDED, {@code PENDING} PENDING, {@code FAILED} FAILED, {@code CANCELLED}/{@code CANCELED}/{@code EXPIRED} CANCELLED,
 * anything else PENDING. {@code data.nonce} (our reference), {@code data.uuid}, {@code data.totalAmount} and a
 * {@code currency} field, <em>when the answer has one</em>, are reported as they are. ArifPay's documented session answer has
 * no currency field: the adapter never fills one in, so {@code PaymentMatch} refuses success (a MISMATCH for a person) until
 * the sandbox shows where the currency is reported (docs/as-built/M22b.md).</li>
 * <li><b>Webhook:</b> ArifPay documents no signature, timestamp or retry for its {@code notifyUrl} POST. The adapter therefore
 * gives each payment its own notification URL carrying {@code ref} (our reference) and {@code sig} = base64url
 * HMAC-SHA256(our key, "arifpay-notify:v1:" + ref); a notice is accepted only with a matching token (constant time, checked
 * before the body is parsed) and a body whose {@code nonce} is that reference. The token only rings the doorbell of that one
 * payment; the outcome always comes from our own status query. The event id is the SHA-256 of the body.</li>
 * </ul>
 */
@Component
@ConditionalOnBooleanProperty("school.payments.providers.arifpay.enabled")
public class ArifPayPaymentProvider implements PaymentProvider {

	public static final String CODE = "ARIFPAY";

	static final String REF_PARAMETER = "ref";

	static final String SIG_PARAMETER = "sig";

	private static final String TOKEN_CONTEXT = "arifpay-notify:v1:";

	private static final Pattern SIG = Pattern.compile("^[A-Za-z0-9_-]{43}$");

	private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

	private static final int MAX_CHECKOUT_URL = 2048;

	private final ProviderHttpClient http;

	private final ProviderAmounts amounts;

	private final String apiKey;

	private final byte[] webhookKey;

	private final String notifyUrl;

	private final List<String> currencies;

	private final boolean sandbox;

	private final String itemName;

	@Autowired
	ArifPayPaymentProvider(ArifPayProperties props, ReferenceData reference, Clock clock) {
		this(props, new ProviderAmounts(reference), clock);
	}

	ArifPayPaymentProvider(ArifPayProperties props, ProviderAmounts amounts, Clock clock) {
		if (blank(props.apiKey()) || blank(props.webhookSecret()) || props.notifyUrl() == null || props.baseUrl() == null) {
			throw new IllegalStateException("school.payments.providers.arifpay.base-url, api-key, webhook-secret and notify-url are "
					+ "required when the ArifPay adapter is on");
		}
		if (props.webhookSecret().length() < ArifPayProperties.MIN_WEBHOOK_SECRET_LENGTH) {
			throw new IllegalStateException("school.payments.providers.arifpay.webhook-secret must be at least "
					+ ArifPayProperties.MIN_WEBHOOK_SECRET_LENGTH + " characters");
		}
		if (props.notifyUrl().getHost() == null || props.notifyUrl().getRawQuery() != null
				|| props.notifyUrl().getRawFragment() != null) {
			throw new IllegalStateException(
					"school.payments.providers.arifpay.notify-url must be an absolute URL with no query or fragment");
		}
		this.http = new ProviderHttpClient(CODE, props.baseUrl(), props.connectTimeout(), props.requestTimeout(),
				props.maxCallsPerMinute(), props.failureThreshold(), props.openFor(), clock);
		this.amounts = amounts;
		this.apiKey = props.apiKey().trim();
		this.webhookKey = ProviderJson.utf8(props.webhookSecret());
		this.notifyUrl = props.notifyUrl().toString();
		this.currencies = props.currencies().stream().map((c) -> c.trim().toUpperCase(Locale.ROOT)).toList();
		this.sandbox = props.sandbox();
		this.itemName = blank(props.itemName()) ? "Payment" : props.itemName().trim();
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
			throw new ProviderUnavailableException("arifpay_currency_not_supported");
		}
		if (request.returnUrl() == null) {
			// ArifPay requires the success, error and cancel URLs
			throw new ProviderUnavailableException("arifpay_return_url_missing");
		}
		BigDecimal price = new BigDecimal(this.amounts.toMajor(request.amountMinor(), request.currencyCode()));
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("name", this.itemName);
		item.put("quantity", 1);
		item.put("price", price);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("nonce", reference);
		body.put("items", List.of(item));
		body.put("currency", request.currencyCode());
		body.put("successUrl", request.returnUrl());
		body.put("errorUrl", request.returnUrl());
		body.put("cancelUrl", request.returnUrl());
		body.put("notifyUrl", notifyUrlFor(reference));
		Answer answer = this.http.postJson("create_session", this.sandbox ? "/api/sandbox/c2b/session" : "/api/checkout/session",
				auth(), ProviderJson.write(body));
		JsonNode json = ProviderJson.parse(answer.body());
		if (!answer.ok() || !noError(json)) {
			throw new ProviderUnavailableException(answer.ok() ? "arifpay_checkout_failed" : "arifpay_checkout_refused");
		}
		JsonNode data = ProviderJson.object(json, "data");
		String sessionId = ProviderJson.token(data, "sessionId");
		String url = ProviderJson.text(data, "paymentUrl");
		if (sessionId == null || url == null || !url.startsWith("https://") || url.length() > MAX_CHECKOUT_URL) {
			throw new ProviderUnavailableException("arifpay_answer_malformed");
		}
		JsonNode total = (data != null) ? data.get("totalAmount") : null;
		if (total != null && !total.isNull()) {
			Long minor = this.amounts.toMinor(total, request.currencyCode());
			if (minor == null || minor != request.amountMinor()) {
				// a session for another amount is not handed to the payer
				throw new ProviderUnavailableException("arifpay_checkout_amount_mismatch");
			}
		}
		return new CheckoutSession(sessionId, url);
	}

	@Override
	public ProviderStatus queryStatus(StatusQuery query) {
		requireToken(query.merchantReference());
		if (query.providerReference() == null) {
			// no session was ever handed to us, so the payer never had a link to pay with
			return ProviderStatus.notFound();
		}
		String sessionId = requireToken(query.providerReference());
		Answer answer = this.http.get("get_session",
				(this.sandbox ? "/api/sandbox/checkout/session/" : "/api/checkout/session/") + sessionId, auth());
		if (answer.status() == 404) {
			return ProviderStatus.notFound();
		}
		if (!answer.ok()) {
			throw new ProviderUnavailableException("arifpay_status_refused");
		}
		JsonNode json = ProviderJson.parse(answer.body());
		if (json == null) {
			throw new ProviderUnavailableException("arifpay_answer_malformed");
		}
		if (!noError(json)) {
			// HTTP 200 with an error envelope: nothing in it is read
			throw new ProviderUnavailableException("arifpay_status_failed");
		}
		JsonNode data = ProviderJson.object(json, "data");
		if (data == null) {
			throw new ProviderUnavailableException("arifpay_answer_malformed");
		}
		JsonNode transaction = ProviderJson.object(data, "transaction");
		String currency = reportedCurrency(data, transaction);
		String conversion = (currency != null) ? currency : query.currencyCode();
		Long amount = (conversion != null) ? this.amounts.toMinor(data.get("totalAmount"), conversion) : null;
		return new ProviderStatus(status(ProviderJson.text(transaction, "transactionStatus")), ProviderJson.token(data, "nonce"),
				ProviderJson.token(data, "uuid"), ProviderJson.token(transaction, "transactionId"), amount, currency);
	}

	/** A currency the answer itself names (on the session or its transaction); never filled in from the request. */
	private static String reportedCurrency(JsonNode data, JsonNode transaction) {
		String currency = ProviderJson.text(data, "currency");
		if (currency == null) {
			currency = ProviderJson.text(transaction, "currency");
		}
		return (currency != null) ? currency.trim().toUpperCase(Locale.ROOT) : null;
	}

	static ProviderPaymentStatus status(String value) {
		if (value == null) {
			return ProviderPaymentStatus.PENDING;
		}
		return switch (value.trim().toUpperCase(Locale.ROOT)) {
			case "SUCCESS" -> ProviderPaymentStatus.SUCCEEDED;
			case "FAILED" -> ProviderPaymentStatus.FAILED;
			case "CANCELLED", "CANCELED", "EXPIRED" -> ProviderPaymentStatus.CANCELLED;
			default -> ProviderPaymentStatus.PENDING;
		};
	}

	@Override
	public WebhookNotice verifyWebhook(WebhookRequest request) {
		String reference = request.query().get(REF_PARAMETER);
		String sig = request.query().get(SIG_PARAMETER);
		if (reference == null || sig == null || !ProviderJson.TOKEN.matcher(reference).matches() || !SIG.matcher(sig).matches()) {
			throw new InvalidWebhookException(Reason.SIGNATURE_MISSING);
		}
		byte[] provided = Base64.getUrlDecoder().decode(sig);
		if (!MessageDigest.isEqual(token(reference), provided)) {
			throw new InvalidWebhookException(Reason.SIGNATURE_MISMATCH);
		}
		JsonNode json = ProviderJson.parse(request.body());
		String nonce = ProviderJson.text(json, "nonce");
		if (nonce == null || !nonce.equals(reference)) {
			throw new InvalidWebhookException(Reason.MALFORMED);
		}
		String session = ProviderJson.token(json, "sessionId");
		return new WebhookNotice("sha256:" + ProviderJson.sha256Hex(request.body()), reference,
				(session != null) ? session : ProviderJson.token(json, "uuid"));
	}

	/** The notification URL of one payment: ours, with its reference and token. */
	String notifyUrlFor(String reference) {
		return this.notifyUrl + "?" + REF_PARAMETER + "=" + reference + "&" + SIG_PARAMETER + "="
				+ Base64.getUrlEncoder().withoutPadding().encodeToString(token(reference));
	}

	private byte[] token(String reference) {
		return ProviderJson.hmacSha256(this.webhookKey, ProviderJson.utf8(TOKEN_CONTEXT + reference));
	}

	/** ArifPay's envelope: {@code error} must be the boolean false. */
	private static boolean noError(JsonNode json) {
		if (json == null || !json.isObject()) {
			return false;
		}
		JsonNode error = json.get("error");
		return error != null && error.isBoolean() && !error.booleanValue();
	}

	private Map<String, String> auth() {
		return Map.of("x-arifpay-key", this.apiKey);
	}

	private static String requireToken(String reference) {
		if (reference == null || !ProviderJson.TOKEN.matcher(reference).matches()) {
			throw new ProviderUnavailableException("arifpay_reference_invalid");
		}
		return reference;
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

	@Override
	public String toString() {
		return "ArifPayPaymentProvider[redacted]";
	}

}
