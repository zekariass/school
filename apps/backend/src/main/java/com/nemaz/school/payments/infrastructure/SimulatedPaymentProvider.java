package com.nemaz.school.payments.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.payments.domain.InvalidWebhookException;
import com.nemaz.school.payments.domain.InvalidWebhookException.Reason;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.ProviderStatus;
import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * A payment provider that exists only in memory, for local development and the tests (M22a; the real adapter is M22b). It
 * behaves like a hosted checkout provider: it opens a checkout per merchant reference, answers status queries, and signs its
 * webhooks ({@code X-Simulated-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(key, t + "." + body)>}, refused when older than
 * the tolerance). Tests drive every outcome through the public methods: success, failure, cancellation, a success reported with
 * another amount, currency or reference, an outage, and signed or forged webhooks.
 * <p>
 * <b>It can never run deployed:</b> the bean exists only in the {@code local} and {@code test} profiles and only with
 * {@code school.payments.simulated.enabled=true}; {@code DeploymentConfigValidator} refuses that property in every other
 * profile; and the provider registry refuses a {@link #simulated()} adapter outside local and test.
 */
@Component
@Profile({ "local", "test" })
@ConditionalOnBooleanProperty("school.payments.simulated.enabled")
public class SimulatedPaymentProvider implements PaymentProvider {

	public static final String CODE = "SIMULATED";

	/** The signature header (lower case: the intake hands adapters lower-case header names). */
	public static final String SIGNATURE_HEADER = "x-simulated-signature";

	private static final Pattern SIGNATURE = Pattern.compile("^t=(\\d{1,12}),v1=([0-9a-f]{64})$");

	private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{1,200}$");

	private static final SecureRandom RANDOM = new SecureRandom();

	private final Map<String, Checkout> checkouts = new ConcurrentHashMap<>();

	private final AtomicInteger statusQueries = new AtomicInteger();

	private final byte[] key;

	private final Duration tolerance;

	private final Clock clock;

	private final JsonMapper json;

	private volatile boolean outage;

	SimulatedPaymentProvider(SimulatedPaymentProperties props, Clock clock, JsonMapper json) {
		if (props.webhookSecret() == null || props.webhookSecret().isBlank()) {
			throw new IllegalStateException("school.payments.simulated.webhook-secret is required when the simulated provider is on");
		}
		this.key = props.webhookSecret().getBytes(StandardCharsets.UTF_8);
		this.tolerance = props.tolerance();
		this.clock = clock;
		this.json = json;
	}

	/** One checkout as the simulated provider holds it, with what its status query will report. */
	static final class Checkout {

		final String providerReference;

		final long amountMinor;

		final String currencyCode;

		volatile ProviderPaymentStatus status = ProviderPaymentStatus.PENDING;

		volatile Long reportedAmount;

		volatile String reportedCurrency;

		volatile String reportedReference;

		Checkout(String providerReference, long amountMinor, String currencyCode) {
			this.providerReference = providerReference;
			this.amountMinor = amountMinor;
			this.currencyCode = currencyCode;
		}

	}

	@Override
	public String code() {
		return CODE;
	}

	@Override
	public boolean simulated() {
		return true;
	}

	@Override
	public boolean supportsCurrency(String currencyCode) {
		return currencyCode != null && currencyCode.matches("^[A-Z]{3}$");
	}

	@Override
	public CheckoutSession createCheckout(CheckoutRequest request) {
		if (this.outage) {
			throw new ProviderUnavailableException("simulated_outage");
		}
		Checkout checkout = this.checkouts.computeIfAbsent(request.merchantReference(),
				(ref) -> new Checkout("sim_" + random(), request.amountMinor(), request.currencyCode()));
		return new CheckoutSession(checkout.providerReference,
				"https://checkout.simulated.invalid/pay/" + checkout.providerReference);
	}

	@Override
	public ProviderStatus queryStatus(StatusQuery query) {
		this.statusQueries.incrementAndGet();
		if (this.outage) {
			throw new ProviderUnavailableException("simulated_outage");
		}
		Checkout checkout = this.checkouts.get(query.merchantReference());
		if (checkout == null) {
			return ProviderStatus.notFound();
		}
		String reference = (checkout.reportedReference != null) ? checkout.reportedReference : query.merchantReference();
		Long amount = (checkout.reportedAmount != null) ? checkout.reportedAmount : Long.valueOf(checkout.amountMinor);
		String currency = (checkout.reportedCurrency != null) ? checkout.reportedCurrency : checkout.currencyCode;
		return new ProviderStatus(checkout.status, reference, checkout.providerReference, "simtx_" + checkout.providerReference,
				amount, currency);
	}

	@Override
	public WebhookNotice verifyWebhook(WebhookRequest request) {
		String header = request.headers().get(SIGNATURE_HEADER);
		Matcher signature = (header != null) ? SIGNATURE.matcher(header.trim()) : null;
		if (signature == null || !signature.matches()) {
			throw new InvalidWebhookException(Reason.SIGNATURE_MISSING);
		}
		long timestamp = Long.parseLong(signature.group(1));
		byte[] expected = mac(timestamp, request.body());
		byte[] provided = HexFormat.of().parseHex(signature.group(2));
		if (!MessageDigest.isEqual(expected, provided)) {
			throw new InvalidWebhookException(Reason.SIGNATURE_MISMATCH);
		}
		Instant signedAt = Instant.ofEpochSecond(timestamp);
		Instant now = request.receivedAt();
		if (Duration.between(signedAt, now).abs().compareTo(this.tolerance) > 0) {
			throw new InvalidWebhookException(Reason.STALE);
		}
		JsonNode node;
		try {
			node = this.json.readTree(request.body());
		}
		catch (RuntimeException ex) {
			// never rethrow: a parser's message quotes the body
			throw new InvalidWebhookException(Reason.MALFORMED);
		}
		String eventId = text(node, "eventId");
		String reference = text(node, "reference");
		String providerReference = text(node, "providerReference");
		if (eventId == null || reference == null || !TOKEN.matcher(eventId).matches() || !TOKEN.matcher(reference).matches()
				|| (providerReference != null && !TOKEN.matcher(providerReference).matches())) {
			throw new InvalidWebhookException(Reason.MALFORMED);
		}
		return new WebhookNotice(eventId, reference, providerReference);
	}

	private static String text(JsonNode node, String field) {
		if (node == null || !node.isObject()) {
			return null;
		}
		JsonNode value = node.get(field);
		return (value != null && value.isString()) ? value.asString() : null;
	}

	// ------------------------------------------------------------------------------------------- test and local controls

	/** The provider confirms the payment (its status query answers SUCCEEDED). */
	public void succeed(String merchantReference) {
		checkout(merchantReference).status = ProviderPaymentStatus.SUCCEEDED;
	}

	public void fail(String merchantReference) {
		checkout(merchantReference).status = ProviderPaymentStatus.FAILED;
	}

	public void cancel(String merchantReference) {
		checkout(merchantReference).status = ProviderPaymentStatus.CANCELLED;
	}

	/** Local demo controls by the provider's own reference (the end of the checkout link): false when no checkout has it. */
	boolean succeedByProviderReference(String providerReference) {
		return settle(providerReference, ProviderPaymentStatus.SUCCEEDED);
	}

	boolean failByProviderReference(String providerReference) {
		return settle(providerReference, ProviderPaymentStatus.FAILED);
	}

	boolean cancelByProviderReference(String providerReference) {
		return settle(providerReference, ProviderPaymentStatus.CANCELLED);
	}

	private boolean settle(String providerReference, ProviderPaymentStatus status) {
		for (Checkout checkout : this.checkouts.values()) {
			if (checkout.providerReference.equals(providerReference)) {
				checkout.status = status;
				return true;
			}
		}
		return false;
	}

	/** What the status query reports instead of the real amount or currency (a mismatch); null keeps the real value. */
	public void report(String merchantReference, Long amountMinor, String currencyCode) {
		Checkout checkout = checkout(merchantReference);
		checkout.reportedAmount = amountMinor;
		checkout.reportedCurrency = currencyCode;
	}

	/** The status query names another merchant reference (a provider answering about the wrong payment). */
	public void reportReference(String merchantReference, String otherReference) {
		checkout(merchantReference).reportedReference = otherReference;
	}

	/** The provider no longer knows the payment (its status query answers NOT_FOUND): a reconciliation case (M29). */
	public void forget(String merchantReference) {
		this.checkouts.remove(merchantReference);
	}

	/**
	 * The provider holds a checkout for a payment opened elsewhere (a test fixture that inserts the payment row itself), with what its status
	 * query reports.
	 */
	public void remember(String merchantReference, String providerReference, long amountMinor, String currencyCode,
			ProviderPaymentStatus status) {
		Checkout checkout = new Checkout(providerReference, amountMinor, currencyCode);
		checkout.status = status;
		this.checkouts.put(merchantReference, checkout);
	}

	/** Every call fails as an unreachable provider does, until switched back. */
	public void outage(boolean down) {
		this.outage = down;
	}

	public int statusQueries() {
		return this.statusQueries.get();
	}

	/** Forgets every checkout and ends an outage. */
	public void reset() {
		this.checkouts.clear();
		this.outage = false;
	}

	/** A webhook body naming a payment, with whatever status and amount it claims (the core must not believe either). */
	public String webhookBody(String eventId, String merchantReference, String claimedStatus, long claimedAmountMinor) {
		return this.json.createObjectNode()
			.put("eventId", eventId)
			.put("reference", merchantReference)
			.put("status", claimedStatus)
			.put("amountMinor", claimedAmountMinor)
			.toString();
	}

	/** The signature header value for {@code body} signed at {@code at} with the configured key. */
	public String signature(String body, Instant at) {
		long timestamp = at.getEpochSecond();
		return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(mac(timestamp, body.getBytes(StandardCharsets.UTF_8)));
	}

	/** The signature header value for {@code body} signed now. */
	public String signature(String body) {
		return signature(body, this.clock.instant());
	}

	private Checkout checkout(String merchantReference) {
		Checkout checkout = this.checkouts.get(merchantReference);
		if (checkout == null) {
			throw new IllegalArgumentException("No simulated checkout for this reference");
		}
		return checkout;
	}

	private byte[] mac(long timestamp, byte[] body) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(this.key, "HmacSHA256"));
			mac.update((timestamp + ".").getBytes(StandardCharsets.US_ASCII));
			return mac.doFinal((body != null) ? body : new byte[0]);
		}
		catch (NoSuchAlgorithmException | InvalidKeyException ex) {
			throw new IllegalStateException("HMAC-SHA256 is not available", ex);
		}
	}

	private static String random() {
		byte[] bytes = new byte[12];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	@Override
	public String toString() {
		return "SimulatedPaymentProvider[redacted]";
	}

}
