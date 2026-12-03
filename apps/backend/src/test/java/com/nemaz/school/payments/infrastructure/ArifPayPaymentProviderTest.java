package com.nemaz.school.payments.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Contract tests of the ArifPay adapter against ArifPay's documented answers (test resources {@code payments/arifpay}, sources
 * in their {@code SOURCES.txt}), served by a stub on the loopback interface. The adapter only maps; whether a payment succeeded
 * is decided by {@link PaymentMatch} on what it reports.
 */
@ExtendWith(OutputCaptureExtension.class)
class ArifPayPaymentProviderTest {

	/** The documentation example's nonce (our merchant reference), session and amount (100.0). */
	private static final String REF = "AAAa123asds";

	private static final String SESSION = "ED54BDB4D5BF2D";

	private static final String API_KEY = "unit-test-arifpay-merchant-api-key-000001";

	private static final String WEBHOOK_SECRET = "unit-test-our-own-arifpay-notify-key-7c1e9a4f";

	private static final String NOTIFY = "https://api.example.org/api/v1/payments/webhooks/ARIFPAY";

	private final JsonMapper json = new JsonMapper();

	private final MutableClock clock = new MutableClock();

	private final StubProvider stub = new StubProvider();

	@AfterEach
	void stop() {
		this.stub.close();
	}

	private ArifPayPaymentProvider adapter() {
		return adapter(this.stub.baseUrl(), false, WEBHOOK_SECRET);
	}

	private ArifPayPaymentProvider adapter(URI base, boolean sandbox, String webhookSecret) {
		ArifPayProperties props = new ArifPayProperties(true, base, API_KEY, webhookSecret, URI.create(NOTIFY), List.of("ETB"), sandbox,
				"School payment", Duration.ofSeconds(1), Duration.ofSeconds(2), 120, 3, Duration.ofSeconds(30));
		return new ArifPayPaymentProvider(props, TestCurrencies.amounts(), this.clock);
	}

	private static CheckoutRequest checkout(long amountMinor) {
		return new CheckoutRequest(REF, amountMinor, "ETB", "ET", "https://app.example.org/payments/return",
				Instant.now().plus(Duration.ofMinutes(30)));
	}

	private ObjectNode session() {
		try (InputStream in = getClass().getResourceAsStream("/payments/arifpay/get-session-pending.json")) {
			return (ObjectNode) this.json.readTree(in);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private Reply sessionWith(String status) {
		ObjectNode body = session();
		ObjectNode transaction = (ObjectNode) body.get("data").get("transaction");
		transaction.put("transactionStatus", status);
		transaction.put("transactionId", "BCI6FETYVI");
		return Reply.json(200, body.toString());
	}

	private ProviderStatus query(ArifPayPaymentProvider adapter) {
		return adapter.queryStatus(new StatusQuery(REF, SESSION, "ETB"));
	}

	private static PaymentMatch.Expected expected() {
		return new PaymentMatch.Expected(REF, SESSION, 10_000, "ETB");
	}

	// ------------------------------------------------------------------------------------------------------------ checkout

	@Test
	void opensASessionWithOurNonceOneItemAndAPerPaymentNotifyUrl() throws Exception {
		this.stub.reply(Reply.resource(200, "/payments/arifpay/create-session-success.json"));
		CheckoutSession session = adapter().createCheckout(checkout(10_000));

		assertThat(session.providerReference()).isEqualTo(SESSION);
		assertThat(session.checkoutUrl()).isEqualTo("https://checkout.arifpay.org/checkout/ED54BDB4D5BF2D");
		StubProvider.Seen request = this.stub.lastSeen();
		assertThat(request.method()).isEqualTo("POST");
		assertThat(request.path()).isEqualTo("/api/checkout/session");
		assertThat(request.header("x-arifpay-key")).isEqualTo(API_KEY);
		JsonNode sent = this.json.readTree(request.body());
		// no phone, no e-mail, no expiry, no beneficiaries or payment methods (the gateway fills them from the merchant account)
		assertThat(sent.propertyNames()).containsExactlyInAnyOrder("nonce", "items", "currency", "successUrl", "errorUrl",
				"cancelUrl", "notifyUrl");
		assertThat(sent.get("nonce").asString()).isEqualTo(REF);
		assertThat(sent.get("currency").asString()).isEqualTo("ETB");
		assertThat(sent.get("items")).hasSize(1);
		assertThat(sent.get("items").get(0).get("name").asString()).isEqualTo("School payment");
		assertThat(sent.get("items").get(0).get("quantity").asInt()).isEqualTo(1);
		assertThat(sent.get("items").get(0).get("price").decimalValue()).isEqualByComparingTo("100.00");
		String notify = sent.get("notifyUrl").asString();
		assertThat(notify).startsWith(NOTIFY + "?ref=" + REF + "&sig=");
		// the token in it is accepted by the adapter's own webhook check
		Map<String, String> query = UriComponentsBuilder.fromUriString(notify).build().getQueryParams().toSingleValueMap();
		byte[] body = webhookBody();
		assertThat(adapter().verifyWebhook(new WebhookRequest(Map.of(), query, body, Instant.now())).merchantReference()).isEqualTo(REF);
	}

	@Test
	void sandboxRoutesOnlyWhenSwitchedOn() {
		this.stub.reply(Reply.resource(200, "/payments/arifpay/create-session-success.json"), sessionWith("PENDING"));
		ArifPayPaymentProvider sandbox = adapter(this.stub.baseUrl(), true, WEBHOOK_SECRET);
		sandbox.createCheckout(checkout(10_000));
		assertThat(this.stub.lastSeen().path()).isEqualTo("/api/sandbox/c2b/session");
		query(sandbox);
		assertThat(this.stub.lastSeen().path()).isEqualTo("/api/sandbox/checkout/session/" + SESSION);
	}

	@Test
	void aRefusedFailedOrWrongSessionIsNeverHandedToThePayer() {
		ArifPayPaymentProvider adapter = adapter();
		// the nonce was used before (a repeated create): error envelope with HTTP 200
		this.stub.reply(Reply.resource(200, "/payments/arifpay/error-envelope.json"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_000))).isInstanceOf(ProviderUnavailableException.class)
			.hasMessage("arifpay_checkout_failed");
		this.stub.reply(Reply.json(401, "{\"error\":true,\"msg\":\"API Key Not found\",\"data\":null}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_000))).hasMessage("arifpay_checkout_refused");
		// a session for another amount
		this.stub.reply(Reply.resource(200, "/payments/arifpay/create-session-success.json"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_001))).hasMessage("arifpay_checkout_amount_mismatch");
		// no session id or no https link
		this.stub.reply(Reply.json(200, "{\"error\":false,\"data\":{\"paymentUrl\":\"https://checkout.arifpay.org/x\"}}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_000))).hasMessage("arifpay_answer_malformed");
		this.stub.reply(Reply.json(200, "{\"error\":false,\"data\":{\"sessionId\":\"S1\",\"paymentUrl\":\"http://x.example/\"}}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_000))).hasMessage("arifpay_answer_malformed");
		// "error" missing or not a boolean is not a success
		this.stub.reply(Reply.json(200, "{\"data\":{\"sessionId\":\"S1\",\"paymentUrl\":\"https://x.example/\"}}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_000))).hasMessage("arifpay_checkout_failed");
		// a create is never repeated
		int before = this.stub.seen().size();
		this.stub.reply(Reply.json(504, "{}"));
		assertThatThrownBy(() -> adapter.createCheckout(checkout(10_000))).hasMessage("arifpay_http_504");
		assertThat(this.stub.seen()).hasSize(before + 1);
	}

	@Test
	void withoutAReturnUrlOrInAnotherCurrencyNothingIsSent() {
		ArifPayPaymentProvider adapter = adapter();
		assertThatThrownBy(() -> adapter.createCheckout(new CheckoutRequest(REF, 100, "ETB", "ET", null, Instant.now())))
			.hasMessage("arifpay_return_url_missing");
		assertThatThrownBy(() -> adapter.createCheckout(new CheckoutRequest(REF, 100, "USD", "ET", "https://r.example/", Instant.now())))
			.hasMessage("arifpay_currency_not_supported");
		assertThat(this.stub.seen()).isEmpty();
	}

	// -------------------------------------------------------------------------------------------------------------- status

	@Test
	void theDocumentedPendingSessionIsPending() {
		this.stub.reply(Reply.resource(200, "/payments/arifpay/get-session-pending.json"));
		ProviderStatus answer = query(adapter());
		assertThat(answer.status()).isEqualTo(ProviderPaymentStatus.PENDING);
		assertThat(this.stub.lastSeen().method()).isEqualTo("GET");
		assertThat(this.stub.lastSeen().path()).isEqualTo("/api/checkout/session/" + SESSION);
		assertThat(this.stub.lastSeen().header("x-arifpay-key")).isEqualTo(API_KEY);
		assertThat(PaymentMatch.decide(expected(), answer)).isEqualTo(Decision.PENDING);
	}

	@Test
	void aSuccessWithoutACurrencyInTheAnswerIsNeverASuccess() {
		this.stub.reply(sessionWith("SUCCESS"));
		ProviderStatus answer = query(adapter());
		assertThat(answer.status()).isEqualTo(ProviderPaymentStatus.SUCCEEDED);
		assertThat(answer.merchantReference()).isEqualTo(REF);
		assertThat(answer.providerReference()).isEqualTo(SESSION);
		assertThat(answer.providerTransactionRef()).isEqualTo("BCI6FETYVI");
		assertThat(answer.amountMinor()).isEqualTo(10_000L);
		// the documented session answer names no currency: the adapter never fills in the one we asked for
		assertThat(answer.currencyCode()).isNull();
		assertThat(PaymentMatch.decide(expected(), answer)).isEqualTo(Decision.CURRENCY_MISMATCH);
	}

	@Test
	void aSuccessThatNamesItsCurrencyMatchesOnlyTheExactPayment() {
		ArifPayPaymentProvider adapter = adapter();
		ObjectNode body = session();
		((ObjectNode) body.get("data")).put("currency", "ETB");
		((ObjectNode) body.get("data").get("transaction")).put("transactionStatus", "SUCCESS");
		this.stub.reply(Reply.json(200, body.toString()));
		ProviderStatus answer = query(adapter);
		assertThat(PaymentMatch.decide(expected(), answer)).isEqualTo(Decision.SUCCEEDED);
		assertThat(PaymentMatch.decide(new PaymentMatch.Expected(REF, SESSION, 9_999, "ETB"), answer)).isEqualTo(Decision.AMOUNT_MISMATCH);
		assertThat(PaymentMatch.decide(new PaymentMatch.Expected(REF, SESSION, 10_000, "USD"), answer))
			.isEqualTo(Decision.CURRENCY_MISMATCH);
		assertThat(PaymentMatch.decide(new PaymentMatch.Expected(REF, "OTHERSESSION", 10_000, "ETB"), answer))
			.isEqualTo(Decision.REFERENCE_MISMATCH);
		// another nonce: another payment
		((ObjectNode) body.get("data")).put("nonce", "someone-elses-nonce");
		this.stub.reply(Reply.json(200, body.toString()));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.REFERENCE_MISMATCH);
		// another total
		((ObjectNode) body.get("data")).put("nonce", REF).put("totalAmount", 1.0);
		this.stub.reply(Reply.json(200, body.toString()));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.AMOUNT_MISMATCH);
	}

	@Test
	void failedCancelledExpiredAndUnknownStatuses() {
		ArifPayPaymentProvider adapter = adapter();
		this.stub.reply(sessionWith("FAILED"));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.FAILED);
		this.stub.reply(sessionWith("CANCELED"));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.CANCELLED);
		this.stub.reply(sessionWith("CANCELLED"));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.CANCELLED);
		this.stub.reply(sessionWith("EXPIRED"));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.CANCELLED);
		this.stub.reply(sessionWith("UNAUTHORIZED"));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.PENDING);
		ObjectNode noTransaction = session();
		((ObjectNode) noTransaction.get("data")).remove("transaction");
		this.stub.reply(Reply.json(200, noTransaction.toString()));
		assertThat(PaymentMatch.decide(expected(), query(adapter))).isEqualTo(Decision.PENDING);
	}

	@Test
	void unknownSessionsAndPaymentsWithoutASessionAreNotFound() {
		ArifPayPaymentProvider adapter = adapter();
		this.stub.reply(Reply.json(404, "{\"error\":true,\"msg\":\"Session Not Found\",\"data\":null}"));
		assertThat(query(adapter).status()).isEqualTo(ProviderPaymentStatus.NOT_FOUND);
		// no session was ever handed to us: nothing to ask, and the payer never had a link
		int before = this.stub.seen().size();
		assertThat(adapter.queryStatus(new StatusQuery(REF, null, "ETB")).status()).isEqualTo(ProviderPaymentStatus.NOT_FOUND);
		assertThat(this.stub.seen()).hasSize(before);
	}

	@Test
	void errorEnvelopesMalformedAnswersOutagesAndTimeoutsAreUnavailable() {
		ArifPayPaymentProvider adapter = adapter();
		this.stub.reply(Reply.resource(200, "/payments/arifpay/error-envelope.json"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("arifpay_status_failed");
		this.stub.reply(Reply.json(200, "{\"error\":false}"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("arifpay_answer_malformed");
		this.stub.reply(Reply.json(200, "not json"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("arifpay_answer_malformed");
		this.stub.reply(Reply.json(403, "{\"error\":true,\"msg\":\"Forbidden\",\"data\":null}"));
		assertThatThrownBy(() -> query(adapter)).hasMessage("arifpay_status_refused");
		ArifPayPaymentProvider fresh = adapter();
		this.stub.reply(Reply.json(500, "{}"));
		assertThatThrownBy(() -> query(fresh)).hasMessage("arifpay_http_500");
		ArifPayPaymentProvider slow = adapter();
		this.stub.reply(sessionWith("SUCCESS").delayed(3_000));
		int before = this.stub.seen().size();
		assertThatThrownBy(() -> query(slow)).hasMessage("arifpay_timeout");
		assertThat(this.stub.seen()).hasSize(before + 2);
	}

	// ------------------------------------------------------------------------------------------------------------- webhook

	private byte[] webhookBody() throws IOException {
		try (InputStream in = getClass().getResourceAsStream("/payments/arifpay/webhook-success.json")) {
			return in.readAllBytes();
		}
	}

	private Map<String, String> tokenFor(ArifPayPaymentProvider adapter, String reference) {
		return UriComponentsBuilder.fromUriString(adapter.notifyUrlFor(reference)).build().getQueryParams().toSingleValueMap();
	}

	@Test
	void aNoticeWithItsPaymentsTokenIsADoorbellForThatPayment() throws Exception {
		ArifPayPaymentProvider adapter = adapter();
		byte[] body = webhookBody();
		WebhookNotice notice = adapter.verifyWebhook(new WebhookRequest(Map.of(), tokenFor(adapter, REF), body, Instant.now()));
		assertThat(notice.merchantReference()).isEqualTo(REF);
		assertThat(notice.providerReference()).isEqualTo(SESSION);
		assertThat(notice.eventId()).startsWith("sha256:");
		// a redelivery of the same body is the same event (a replay)
		assertThat(adapter.verifyWebhook(new WebhookRequest(Map.of(), tokenFor(adapter, REF), body, Instant.now())).eventId())
			.isEqualTo(notice.eventId());
	}

	@Test
	void missingForgedOrOtherPaymentsTokensAreRefused() throws Exception {
		ArifPayPaymentProvider adapter = adapter();
		byte[] body = webhookBody();
		assertThatThrownBy(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), Map.of(), body, Instant.now())))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISSING));
		assertThatThrownBy(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), Map.of("ref", REF), body, Instant.now())))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISSING));
		assertThatThrownBy(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), Map.of("ref", REF, "sig", "A".repeat(43)), body,
				Instant.now())))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISMATCH));
		// the token of another payment does not open this one
		Map<String, String> other = tokenFor(adapter, "anotherPaymentRef01");
		assertThatThrownBy(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), Map.of("ref", REF, "sig", other.get("sig")), body,
				Instant.now())))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISMATCH));
		// a token made with another key
		ArifPayPaymentProvider otherKey = adapter(this.stub.baseUrl(), false, "a-different-deployment-notify-key-31x9");
		assertThatThrownBy(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), tokenFor(otherKey, REF), body, Instant.now())))
			.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.SIGNATURE_MISMATCH));
	}

	@Test
	void aValidTokenWithABodyAboutAnotherPaymentIsMalformed() {
		ArifPayPaymentProvider adapter = adapter();
		Map<String, String> token = tokenFor(adapter, REF);
		for (String text : new String[] { "{\"nonce\":\"someone-else\",\"sessionId\":\"X\"}", "{\"sessionId\":\"X\"}", "not json", "[]" }) {
			byte[] body = text.getBytes(StandardCharsets.UTF_8);
			assertThatThrownBy(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), token, body, Instant.now()))).as(text)
				.isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(Reason.MALFORMED));
		}
	}

	@Test
	void misconfigurationStopsTheStart() {
		assertThatThrownBy(() -> adapter(this.stub.baseUrl(), false, "short")).isInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining("short");
		ArifPayProperties withQuery = new ArifPayProperties(true, this.stub.baseUrl(), API_KEY, WEBHOOK_SECRET,
				URI.create(NOTIFY + "?x=1"), List.of("ETB"), false, "P", Duration.ofSeconds(1), Duration.ofSeconds(1), 1, 1,
				Duration.ofSeconds(1));
		assertThatThrownBy(() -> new ArifPayPaymentProvider(withQuery, TestCurrencies.amounts(), this.clock))
			.isInstanceOf(IllegalStateException.class);
		ArifPayProperties noKey = new ArifPayProperties(true, this.stub.baseUrl(), null, WEBHOOK_SECRET, URI.create(NOTIFY), List.of("ETB"),
				false, "P", Duration.ofSeconds(1), Duration.ofSeconds(1), 1, 1, Duration.ofSeconds(1));
		assertThatThrownBy(() -> new ArifPayPaymentProvider(noKey, TestCurrencies.amounts(), this.clock))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void keysTokensBodiesAndPayerDataStayOutOfLogsErrorsAndAnswers(CapturedOutput output) throws Exception {
		ArifPayPaymentProvider adapter = adapter();
		String sig = tokenFor(adapter, REF).get("sig");
		this.stub.reply(Reply.resource(200, "/payments/arifpay/error-envelope.json"),
				Reply.json(500, "{\"echo\":\"" + API_KEY + "\"}"));
		Throwable first = catchThrowable(() -> query(adapter));
		Throwable second = catchThrowable(() -> query(adapter));
		Throwable forged = catchThrowable(() -> adapter.verifyWebhook(new WebhookRequest(Map.of(), Map.of("ref", REF, "sig", "B".repeat(43)),
				webhookBody(), Instant.now())));
		this.stub.reply(sessionWith("SUCCESS"));
		ProviderStatus answer = query(adapter);
		for (Object value : new Object[] { first.getMessage(), second.getMessage(), forged.getMessage(), answer.toString(),
				adapter.toString(), output.getAll() }) {
			assertThat(String.valueOf(value)).doesNotContain(API_KEY, WEBHOOK_SECRET, sig, "251912345678", "session already exist");
		}
	}

}
