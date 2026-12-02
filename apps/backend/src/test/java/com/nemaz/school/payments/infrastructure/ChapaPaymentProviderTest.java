package com.nemaz.school.payments.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.nemaz.school.payments.domain.InvalidWebhookException;
import com.nemaz.school.payments.domain.InvalidWebhookException.Reason;
import com.nemaz.school.payments.domain.PaymentMatch;
import com.nemaz.school.payments.domain.PaymentMatch.Decision;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutRequest;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutSession;
import com.nemaz.school.payments.domain.PaymentProvider.StatusQuery;
import com.nemaz.school.payments.domain.PaymentProvider.WebhookNotice;
import com.nemaz.school.payments.domain.PaymentProvider.WebhookRequest;
import com.nemaz.school.payments.domain.ProviderStatus;
import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import com.nemaz.school.payments.infrastructure.StubProvider.Reply;
import com.nemaz.school.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract tests of the Chapa adapter against Chapa's documented answers (test resources {@code payments/chapa}, sources in
 * their {@code SOURCES.txt}), served by a stub on the loopback interface. The adapter only maps; whether a payment succeeded is
 * decided by {@link PaymentMatch} on what it reports, so the money cases are asserted through it.
 */
@ExtendWith(OutputCaptureExtension.class)
class ChapaPaymentProviderTest {

	/** The documentation example's reference, amount (100.00) and currency. */
	private static final String REF = "chewatatest-6669";

	private static final PaymentMatch.Expected EXPECTED = new PaymentMatch.Expected(REF, null, 10_000, "ETB");

	private static final String SECRET_KEY = "CHASECK_TEST-unitTestSecretKeyValue0000000001";

	private static final String WEBHOOK_SECRET = "unit-test-chapa-secret-hash-4f9a1c7e2b8d6a3f";

	private final JsonMapper json = new JsonMapper();

	private final MutableClock clock = new MutableClock();

	private final StubProvider stub = new StubProvider();

	@AfterEach
	void stop() {
		this.stub.close();
	}

	private ChapaPaymentProvider adapter(String expectedMode) {
		return adapter(this.stub.baseUrl(), expectedMode, Duration.ofSeconds(2));
	}

	private ChapaPaymentProvider adapter(URI base, String expectedMode, Duration timeout) {
		ChapaProperties props = new ChapaProperties(true, base, SECRET_KEY, WEBHOOK_SECRET, List.of("ETB", "USD"), expectedMode,
				Duration.ofSeconds(1), timeout, 120, 3, Duration.ofSeconds(30));
		return new ChapaPaymentProvider(props, TestCurrencies.amounts(), this.clock);
	}

	private static CheckoutRequest checkout(long amountMinor, String currency) {
		return new CheckoutRequest(REF, amountMinor, currency, "ET", "https://app.example.org/payments/return",
				Instant.now().plus(Duration.ofMinutes(30)));
	}

	private Reply verifyWith(String field, Object value) {
		ObjectNode body = (ObjectNode) resource("verify-success.json");
		ObjectNode data = (ObjectNode) body.get("data");
		if (value == null) {
			data.putNull(field);
		}
		else if (value instanceof String text) {
			data.put(field, text);
		}
		else if (value instanceof Integer number) {
			data.put(field, number);
		}
		return Reply.json(200, body.toString());
	}

	private JsonNode resource(String name) {
		try (InputStream in = getClass().getResourceAsStream("/payments/chapa/" + name)) {
			return this.json.readTree(in);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private ProviderStatus query(ChapaPaymentProvider adapter) {
		return adapter.queryStatus(new StatusQuery(REF, null, "ETB"));
	}

	// ------------------------------------------------------------------------------------------------------------ checkout

	@Test
	void opensACheckoutWithOnlyTheReferenceAmountCurrencyAndReturnUrl() throws Exception {
		this.stub.reply(Reply.resource(200, "/payments/chapa/initialize-success.json"));
		CheckoutSession session = adapter(null).createCheckout(checkout(12_345, "ETB"));

		assertThat(session.checkoutUrl()).isEqualTo("https://checkout.chapa.co/checkout/payment/V38JyhpTygC9QimkJrdful9oEjih0heIv53eJ1MsJS6xG");
		assertThat(session.providerReference()).isNull();
		StubProvider.Seen request = this.stub.lastSeen();
		assertThat(request.method()).isEqualTo("POST");
		assertThat(request.path()).isEqualTo("/v1/transaction/initialize");
		assertThat(request.header("Authorization")).isEqualTo("Bearer " + SECRET_KEY);
		assertThat(request.header("Content-Type")).isEqualTo("application/json");
		JsonNode sent = this.json.readTree(request.body());
		// exactly these fields: no payer name, e-mail or phone, no callback URL (Chapa's GET callback is unauthenticated)
		assertThat(sent.propertyNames()).containsExactlyInAnyOrder("amount", "currency", "tx_ref", "return_url");
		assertThat(sent.get("amount").asString()).isEqualTo("123.45");
		assertThat(sent.get("currency").asString()).isEqualTo("ETB");
		assertThat(sent.get("tx_ref").asString()).isEqualTo(REF);
	}

	@Test
	void aRefusedOrFailedCreateIsUnavailableAndNeverRepeated() {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(Reply.resource(400, "/payments/chapa/initialize-duplicate.json"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(100, "ETB"))).isInstanceOf(ProviderUnavailableException.class)
			.hasMessage("chapa_checkout_refused");
		this.stub.reply(Reply.resource(401, "/payments/chapa/initialize-failure.json"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(100, "ETB"))).hasMessage("chapa_checkout_refused");
		// HTTP 200 with a failure body
		this.stub.reply(Reply.resource(200, "/payments/chapa/initialize-failure.json"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(100, "ETB"))).hasMessage("chapa_checkout_failed");
		// a success without an https link
		this.stub.reply(Reply.json(200, "{\"status\":\"success\",\"data\":{\"checkout_url\":\"http://evil.example/x\"}}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(100, "ETB"))).hasMessage("chapa_answer_malformed");
		// a 5xx is not retried for a create (it may have reached Chapa)
		int before = this.stub.seen().size();
		this.stub.reply(Reply.json(502, "{}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(100, "ETB"))).hasMessage("chapa_http_502");
		assertThat(this.stub.seen()).hasSize(before + 1);
	}

	@Test
	void aCurrencyTheMerchantAccountDoesNotCollectIsNeverSent() {
		ChapaPaymentProvider adapter = adapter(null);
		assertThat(adapter.supportsCurrency("ETB")).isTrue();
		assertThat(adapter.supportsCurrency("KES")).isFalse();
		assertThat(adapter.supportsCurrency(null)).isFalse();
		assertThatThrownBy(() -> adapter.createCheckout(checkout(100, "KES"))).hasMessage("chapa_currency_not_supported");
		assertThat(this.stub.seen()).isEmpty();
	}

	// -------------------------------------------------------------------------------------------------------------- status

	@Test
	void theDocumentedSuccessMatchesOnlyTheExactPayment() {
		this.stub.reply(Reply.resource(200, "/payments/chapa/verify-success.json"));
		ProviderStatus answer = query(adapter("test"));

		assertThat(answer.status()).isEqualTo(ProviderPaymentStatus.SUCCEEDED);
		assertThat(answer.merchantReference()).isEqualTo(REF);
		assertThat(answer.providerReference()).isEqualTo("6jnheVKQEmy");
		assertThat(answer.amountMinor()).isEqualTo(10_000L);
		assertThat(answer.currencyCode()).isEqualTo("ETB");
		assertThat(PaymentMatch.decide(EXPECTED, answer)).isEqualTo(Decision.SUCCEEDED);
		assertThat(this.stub.lastSeen().method()).isEqualTo("GET");
		assertThat(this.stub.lastSeen().path()).isEqualTo("/v1/transaction/verify/" + REF);
		assertThat(this.stub.lastSeen().header("Authorization")).isEqualTo("Bearer " + SECRET_KEY);
		// other amounts, currencies or references of the same answer are never a success
		assertThat(PaymentMatch.decide(new PaymentMatch.Expected(REF, null, 10_001, "ETB"), answer)).isEqualTo(Decision.AMOUNT_MISMATCH);
		assertThat(PaymentMatch.decide(new PaymentMatch.Expected(REF, null, 10_000, "USD"), answer)).isEqualTo(Decision.CURRENCY_MISMATCH);
		assertThat(PaymentMatch.decide(new PaymentMatch.Expected("pOther000000000000000", null, 10_000, "ETB"), answer))
			.isEqualTo(Decision.REFERENCE_MISMATCH);
	}

	@Test
	void pendingFailedCancelledAndUnknownStatuses() {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(verifyWith("status", "pending"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.PENDING);
		this.stub.reply(verifyWith("status", "failed"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.FAILED);
		this.stub.reply(verifyWith("status", "failed/cancelled"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.FAILED);
		this.stub.reply(verifyWith("status", "cancelled"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.CANCELLED);
		// an unknown or missing status is never success
		this.stub.reply(verifyWith("status", "successful-ish"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.PENDING);
		this.stub.reply(verifyWith("status", null));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.PENDING);
	}

	@Test
	void amountsAreExactOrMissingNeverRounded() {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(verifyWith("amount", "100.00"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.SUCCEEDED);
		this.stub.reply(verifyWith("amount", "99.995"));
		ProviderStatus fraction = query(adapter);
		assertThat(fraction.amountMinor()).isNull();
		assertThat(PaymentMatch.decide(EXPECTED, fraction)).isEqualTo(Decision.AMOUNT_MISMATCH);
		this.stub.reply(verifyWith("amount", 99));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.AMOUNT_MISMATCH);
		this.stub.reply(verifyWith("amount", "-100"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.AMOUNT_MISMATCH);
		this.stub.reply(verifyWith("amount", null));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.AMOUNT_MISMATCH);
	}

	@Test
	void anotherCurrencyOrReferenceIsAMismatch() {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(verifyWith("currency", "USD"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.CURRENCY_MISMATCH);
		this.stub.reply(verifyWith("currency", null));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isIn(Decision.AMOUNT_MISMATCH, Decision.CURRENCY_MISMATCH);
		this.stub.reply(verifyWith("tx_ref", "chewatatest-0001"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.REFERENCE_MISMATCH);
		this.stub.reply(verifyWith("tx_ref", null));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.REFERENCE_MISMATCH);
	}

	@Test
	void notFoundAndNotPaidYetArePending() {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(Reply.resource(404, "/payments/chapa/verify-not-found.json"));
		assertThat(query(adapter).status()).isEqualTo(ProviderPaymentStatus.NOT_FOUND);
		this.stub.reply(Reply.resource(404, "/payments/chapa/verify-not-paid.json"));
		assertThat(PaymentMatch.decide(EXPECTED, query(adapter))).isEqualTo(Decision.PENDING);
	}

	@Test
	void anythingElseIsUnavailableAndNeverRead() {
		ChapaPaymentProvider adapter = adapter(null);
		// HTTP 200 whose body says failed (and whose data claims a success)
		this.stub.reply(Reply.resource(200, "/payments/chapa/verify-200-failure.json"));
		assertThatThrownBy(() -> query(adapter)).isInstanceOf(ProviderUnavailableException.class).hasMessage("chapa_verify_failed");
		// a body that is not JSON
		this.stub.reply(Reply.json(200, "<html>maintenance</html>"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("chapa_answer_malformed");
		// success without data
		this.stub.reply(Reply.json(200, "{\"status\":\"success\"}"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("chapa_answer_malformed");
		// test key against a live transaction (and the converse): 401
		this.stub.reply(Reply.json(401, "{\"message\":\"Test secret keys can't be used to verify a live transaction\",\"status\":\"failed\",\"data\":null}"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("chapa_verify_refused");
	}

	@Test
	void aSuccessOfTheOtherModeIsNeverTaken() {
		this.stub.reply(verifyWith("mode", "test"));
		assertThatThrownBy(() -> query(adapter("live"))).hasMessage("chapa_mode_mismatch");
		this.stub.reply(verifyWith("mode", null));
		assertThatThrownBy(() -> query(adapter("live"))).hasMessage("chapa_mode_mismatch");
		this.stub.reply(verifyWith("mode", "live"));
		assertThat(query(adapter("live")).status()).isEqualTo(ProviderPaymentStatus.SUCCEEDED);
	}

	@Test
	void aServerErrorIsUnavailableWithoutARetry() {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(Reply.json(503, "{}"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("chapa_http_503");
		// 5xx is not a network error: no retry
		assertThat(this.stub.seen()).hasSize(1);
	}

	@Test
	void aTimeoutIsUnavailableAfterOneRetry() {
		ChapaPaymentProvider adapter = adapter(this.stub.baseUrl(), null, Duration.ofMillis(300));
		this.stub.reply(Reply.resource(200, "/payments/chapa/verify-success.json").delayed(1_500));
		assertThatThrownBy(() -> query(adapter)).isInstanceOf(ProviderUnavailableException.class).hasMessage("chapa_timeout");
		assertThat(this.stub.seen()).hasSize(2);
	}

	@Test
	void aReferenceThatCouldEscapeThePathIsNeverSent() {
		ChapaPaymentProvider adapter = adapter(null);
		assertThatThrownBy(() -> adapter.queryStatus(new StatusQuery("../admin", null, "ETB"))).hasMessage("chapa_reference_invalid");
		assertThatThrownBy(() -> adapter.queryStatus(new StatusQuery("a/b", null, "ETB"))).hasMessage("chapa_reference_invalid");
		assertThat(this.stub.seen()).isEmpty();
	}

	// ------------------------------------------------------------------------------------------------------------- webhook

	private String sign(byte[] body) {
		return HexFormat.of().formatHex(ProviderJson.hmacSha256(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), body));
	}

	private WebhookRequest webhook(byte[] body, Map<String, String> headers) {
		return new WebhookRequest(headers, body, Instant.now());
	}

	private byte[] webhookBody() throws IOException {
		try (InputStream in = getClass().getResourceAsStream("/payments/chapa/webhook-charge-success.json")) {
			return in.readAllBytes();
		}
	}

	@Test
	void aWebhookSignedOverItsRawBodyIsADoorbellForItsReference() throws Exception {
		byte[] body = webhookBody();
		WebhookNotice notice = adapter(null).verifyWebhook(webhook(body, Map.of("x-chapa-signature", sign(body))));
		assertThat(notice.merchantReference()).isEqualTo("4FGFF4FFGD3");
		assertThat(notice.providerReference()).isEqualTo("AP634JFwEbxd");
		assertThat(notice.eventId()).startsWith("sha256:").hasSize(71);
		// the same delivery again has the same event id (a replay, answered once by the core)
		assertThat(adapter(null).verifyWebhook(webhook(body, Map.of("x-chapa-signature", sign(body).toUpperCase()))).eventId())
			.isEqualTo(notice.eventId());
	}

	@Test
	void missingInvalidTamperedOrStaticSignaturesAreRefused() throws Exception {
		ChapaPaymentProvider adapter = adapter(null);
		byte[] body = webhookBody();
		String signature = sign(body);
		assertThatThrownBy(() -> adapter.verifyWebhook(webhook(body, Map.of())))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISSING));
		assertThatThrownBy(() -> adapter.verifyWebhook(webhook(body, Map.of("x-chapa-signature", "not-hex"))))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISSING));
		assertThatThrownBy(() -> adapter.verifyWebhook(webhook(body, Map.of("x-chapa-signature", "0".repeat(64)))))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISMATCH));
		// one byte of the body changed (another amount)
		byte[] tampered = new String(body, StandardCharsets.UTF_8).replace("400.00", "900.00").getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> adapter.verifyWebhook(webhook(tampered, Map.of("x-chapa-signature", signature))))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISMATCH));
		// re-serialized JSON is not the signed body
		byte[] reformatted = this.json.readTree(body).toPrettyString().getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> adapter.verifyWebhook(webhook(reformatted, Map.of("x-chapa-signature", signature))))
			.isInstanceOf(InvalidWebhookException.class);
		// chapa-signature (an HMAC of the secret by itself, the same for every notice) is not accepted on its own
		String staticSignature = HexFormat.of().formatHex(ProviderJson.hmacSha256(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8),
				WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8)));
		assertThatThrownBy(() -> adapter.verifyWebhook(webhook(body, Map.of("chapa-signature", staticSignature))))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISSING));
		// signed with another key
		ChapaPaymentProvider other = new ChapaPaymentProvider(new ChapaProperties(true, this.stub.baseUrl(), SECRET_KEY,
				"another-secret-hash-of-another-account-99", List.of("ETB"), null, Duration.ofSeconds(1), Duration.ofSeconds(1), 10, 3,
				Duration.ofSeconds(30)), TestCurrencies.amounts(), this.clock);
		assertThatThrownBy(() -> other.verifyWebhook(webhook(body, Map.of("x-chapa-signature", signature))))
			.isInstanceOf(InvalidWebhookException.class);
	}

	@Test
	void aSignedNoticeThatNamesNoPaymentIsMalformed() {
		ChapaPaymentProvider adapter = adapter(null);
		for (String text : new String[] { "{\"event\":\"payout.success\",\"tx_ref\":\"abc\"}", "{\"event\":\"charge.success\"}",
				"{\"event\":\"charge.success\",\"tx_ref\":\"../x\"}", "[1,2]", "not json" }) {
			byte[] body = text.getBytes(StandardCharsets.UTF_8);
			assertThatThrownBy(() -> adapter.verifyWebhook(webhook(body, Map.of("x-chapa-signature", sign(body))))).as(text)
				.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.MALFORMED));
		}
	}

	@Test
	void keysBodiesAndPayerDataStayOutOfLogsErrorsAndAnswers(CapturedOutput output) throws Exception {
		ChapaPaymentProvider adapter = adapter(null);
		this.stub.reply(Reply.resource(200, "/payments/chapa/verify-200-failure.json"), Reply.json(500, "{\"secret\":\"" + SECRET_KEY + "\"}"));
		Throwable first = org.assertj.core.api.Assertions.catchThrowable(() -> query(adapter));
		Throwable second = org.assertj.core.api.Assertions.catchThrowable(() -> query(adapter));
		this.stub.reply(Reply.resource(200, "/payments/chapa/verify-success.json"));
		ProviderStatus answer = query(adapter);
		for (Object value : new Object[] { first.getMessage(), second.getMessage(), answer.toString(), adapter.toString(), output.getAll() }) {
			assertThat(String.valueOf(value)).doesNotContain(SECRET_KEY, WEBHOOK_SECRET, "Bilen", "abebech", "Invalid API Key");
		}
	}

}
