package com.nemaz.school.sms.infrastructure;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import com.nemaz.school.communications.SmsAdapter.SmsMessage;
import com.nemaz.school.communications.SmsAdapter.SmsResult;
import com.nemaz.school.sms.application.OutboundUrlPolicy;
import com.nemaz.school.sms.application.SmsProperties;
import com.nemaz.school.sms.application.SmsSecrets;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.MockSmsGateway.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The two adapters against a mock HTTP server on this machine (no network): requests are built as configured, secrets come from
 * the named variable only, answers are read by status and JSON path, a transient failure is marked retryable and a clear
 * rejection is not, a malformed answer is never retried, and a slow server ends in a timeout.
 */
class SmsAdaptersTest {

	private static final String SECRET_NAME = "SCHOOL_SMS_SECRET_GW_TOKEN";

	private static final String SECRET_VALUE = "canary-secret-value-9f3a";

	private static final String PHONE = "+254700123456";

	private final JsonMapper json = JsonMapper.builder().build();

	private final SmsSecrets secrets = (name) -> SECRET_NAME.equals(name) ? Optional.of(SECRET_VALUE) : Optional.empty();

	private final OutboundUrlPolicy relaxed = new OutboundUrlPolicy(new SmsProperties(Duration.ofMillis(10), true, List.of(), false,
			Duration.ofDays(1)));

	private MockSmsGateway gateway;

	@BeforeEach
	void start() {
		this.gateway = new MockSmsGateway();
	}

	@AfterEach
	void stop() {
		this.gateway.close();
	}

	private JsonNode gatewayConfig(String extra) {
		return this.json.readTree("""
				{"url": "%s", "method": "POST",
				 "headers": {"Authorization": "Bearer {secret:%s}"},
				 "bodyFormat": "JSON", "bodyTemplate": "{\\"to\\": \\"{to}\\", \\"text\\": \\"{text}\\", \\"from\\": \\"{sender}\\"}",
				 "successStatuses": [200, 202], "successJsonPath": "$.status", "successJsonValues": ["queued"],
				 "messageIdJsonPath": "$.data.id", "errorCodeJsonPath": "$.error.code",
				 "connectTimeoutMs": 1000, "readTimeoutMs": 600 %s}""".formatted(this.gateway.url("/send"), SECRET_NAME, extra));
	}

	private GatewaySmsAdapter gateway(String extra) {
		return new GatewaySmsAdapter("gw", gatewayConfig(extra), this.secrets, this.relaxed, this.json);
	}

	private static SmsMessage message(String text) {
		return new SmsMessage(PHONE, text, "en", "SCHOOL", "ref-1");
	}

	@Test
	void gatewayBuildsTheConfiguredRequestWithEncodedValuesAndTheSecretOnlyInTheHeader() {
		this.gateway.respondWith(200, "{\"status\": \"queued\", \"data\": {\"id\": \"m-77\"}}");
		SmsResult result = gateway("").send(message("Hi \"you\"\nline 2 \\ end"));
		assertThat(result.accepted()).isTrue();
		assertThat(result.providerRef()).isEqualTo("m-77");
		MockSmsGateway.Received r = this.gateway.received().get(0);
		assertThat(r.method()).isEqualTo("POST");
		assertThat(r.headers().get("authorization")).isEqualTo("Bearer " + SECRET_VALUE);
		assertThat(r.headers().get("content-type")).startsWith("application/json");
		JsonNode body = this.json.readTree(r.body());
		assertThat(body.path("to").asString()).isEqualTo(PHONE);
		assertThat(body.path("text").asString()).isEqualTo("Hi \"you\"\nline 2 \\ end");
		assertThat(body.path("from").asString()).isEqualTo("SCHOOL");
		assertThat(r.body()).doesNotContain(SECRET_VALUE);
	}

	@Test
	void gatewayCanSendAFormBodyAndTheNumberWithoutThePlus() {
		JsonNode config = this.json.readTree("""
				{"url": "%s", "bodyFormat": "FORM", "bodyTemplate": "to={to}&msg={text}", "toFormat": "DIGITS", "headers": {"X-Key": "{secret:%s}"}}"""
			.formatted(this.gateway.url("/f"), SECRET_NAME));
		SmsResult result = new GatewaySmsAdapter("gw", config, this.secrets, this.relaxed, this.json).send(message("a b&c"));
		assertThat(result.accepted()).isTrue();
		assertThat(this.gateway.received().get(0).body()).isEqualTo("to=254700123456&msg=a+b%26c");
		assertThat(this.gateway.received().get(0).headers().get("x-key")).isEqualTo(SECRET_VALUE);
		assertThat(this.gateway.received().get(0).headers().get("content-type")).startsWith("application/x-www-form-urlencoded");
	}

	@Test
	void gatewayTransientStatusesAreRetryableAndRejectionsAreNot() {
		this.gateway.respondWith(503, "");
		SmsResult transientFailure = gateway("").send(message("x"));
		assertThat(transientFailure.accepted()).isFalse();
		assertThat(transientFailure.retryable()).isTrue();
		assertThat(transientFailure.error()).isEqualTo("http_503");

		this.gateway.respondWith(429, "{}");
		assertThat(gateway("").send(message("x")).retryable()).isTrue();

		this.gateway.respondWith(400, "{\"error\": {\"code\": \"INVALID_NUMBER\"}}");
		SmsResult rejected = gateway("").send(message("x"));
		assertThat(rejected.retryable()).isFalse();
		assertThat(rejected.error()).isEqualTo("invalid_number");

		this.gateway.respondWith(401, "{}");
		assertThat(gateway("").send(message("x")).error()).isEqualTo("auth_failed");
	}

	@Test
	void gatewayAnswerThatLooksLikeASuccessButIsNotIsARejectionNotARetry() {
		this.gateway.respondWith(200, "{\"status\": \"rejected\", \"error\": {\"code\": \"BLOCKED\"}}");
		SmsResult result = gateway("").send(message("x"));
		assertThat(result.accepted()).isFalse();
		assertThat(result.retryable()).isFalse();
		assertThat(result.error()).isEqualTo("blocked");
		// a malformed answer after a 200 may mean the message was sent: never retried, never handed to another provider blindly
		this.gateway.respondWith(200, "<html>not json");
		SmsResult malformed = gateway("").send(message("x"));
		assertThat(malformed.accepted()).isFalse();
		assertThat(malformed.retryable()).isFalse();
		assertThat(malformed.error()).isEqualTo("unparseable_response");
	}

	@Test
	void gatewayErrorCodesThatCouldCarryANumberOrFreeTextAreNeverKept() {
		this.gateway.respondWith(400, "{\"error\": {\"code\": \"bad number +254700123456\"}}");
		assertThat(gateway("").send(message("x")).error()).isEqualTo("http_400");
		this.gateway.respondWith(400, "{\"error\": {\"code\": \"254700123456\"}}");
		assertThat(gateway("").send(message("x")).error()).isEqualTo("http_400");
	}

	@Test
	void gatewayTimesOutOnASlowServerAsATransientFailure() {
		this.gateway.respondWith((r) -> new Answer(200, "{}", 3000));
		long start = System.nanoTime();
		SmsResult result = gateway("").send(message("x"));
		// the request was written: the message may have been sent, so it is never retried at this provider
		assertThat(result.retryable()).isFalse();
		assertThat(result.ambiguous()).isTrue();
		assertThat(result.error()).isEqualTo("timeout");
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
	}

	@Test
	void gatewayRefusesToSendWithoutItsSecretAndNeverCallsTheServer() {
		SmsSecrets none = (name) -> Optional.empty();
		SmsResult result = new GatewaySmsAdapter("gw", gatewayConfig(""), none, this.relaxed, this.json).send(message("x"));
		assertThat(result.accepted()).isFalse();
		assertThat(result.error()).isEqualTo("secret_missing");
		assertThat(this.gateway.calls()).isZero();
	}

	@Test
	void gatewayDoesNotFollowRedirects() {
		this.gateway.respondWith((r) -> new Answer(302, "", 0));
		SmsResult result = gateway("").send(message("x"));
		assertThat(result.accepted()).isFalse();
		assertThat(this.gateway.calls()).isEqualTo(1);
	}

	@Test
	void gatewayConfigurationIsValidatedWithoutEchoingValues() {
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(""), this.relaxed)).isEmpty();
		assertThat(GatewaySmsAdapter.validate(this.json.readTree("{\"url\": \"http://x.example/\"}"),
				new OutboundUrlPolicy(new SmsProperties(Duration.ofMillis(10), false, List.of("x.example"), false, Duration.ofDays(1)))))
			.contains("url_not_https");
		OutboundUrlPolicy strict = new OutboundUrlPolicy(
				new SmsProperties(Duration.ofMillis(10), false, List.of("gw.example.org"), false, Duration.ofDays(1)));
		assertThat(GatewaySmsAdapter.validate(this.json.readTree("""
				{"url": "https://other.example.org/send", "bodyTemplate": "{\\"to\\": \\"{to}\\"}"}"""), strict))
			.contains("url_host_not_allowed");
		assertThat(GatewaySmsAdapter.validate(this.json.readTree("""
				{"url": "https://gw.example.org/send", "headers": {"X-To": "{to}"}, "bodyTemplate": "{\\"to\\": \\"{nope}\\"}"}"""),
				this.relaxed)).contains("header_credential_invalid", "body_placeholder_invalid");
		// a secret reference must have the SCHOOL_SMS_SECRET_ shape: nothing else of the environment is readable
		assertThat(GatewaySmsAdapter.validate(this.json.readTree("""
				{"url": "https://gw.example.org/send", "headers": {"Authorization": "{secret:DB_PASSWORD}"},
				 "bodyTemplate": "{\\"to\\": \\"{to}\\"}"}"""), this.relaxed)).contains("header_credential_invalid");
		assertThat(GatewaySmsAdapter.validate(this.json.readTree("""
				{"url": "https://gw.example.org/send", "bodyTemplate": "{\\"to\\": \\"{to}\\"}", "readTimeoutMs": 5}"""), this.relaxed))
			.contains("read_timeout_invalid");
	}

	@Test
	void gatewayInternalAddressesAreRefusedInADeployedConfiguration() {
		OutboundUrlPolicy strict = new OutboundUrlPolicy(
				new SmsProperties(Duration.ofMillis(10), false, List.of("localhost", "127.0.0.1"), false, Duration.ofDays(1)));
		assertThat(strict.problem("https://localhost/send", false)).isEqualTo("url_host_internal");
		assertThat(strict.problem("https://127.0.0.1/send", false)).isEqualTo("url_host_internal");
		assertThat(strict.problem("https://user:pw@localhost/send", false)).isEqualTo("url_invalid");
	}

	@Test
	void gatewayReadsAReceiptWithTheConfiguredPaths() {
		JsonNode config = this.json.readTree("""
				{"receipt": {"messageIdJsonPath": "$.id", "statusJsonPath": "$.state", "deliveredValues": ["DELIVRD"],
				             "failedValues": ["UNDELIV"], "errorCodeJsonPath": "$.err"}}""");
		assertThat(GatewaySmsAdapter.parseReceipt(config, this.json.readTree("{\"id\": \"m1\", \"state\": \"delivrd\"}")))
			.contains(new GatewaySmsAdapter.Receipt("m1", "DELIVERED", null));
		assertThat(GatewaySmsAdapter.parseReceipt(config, this.json.readTree("{\"id\": \"m1\", \"state\": \"UNDELIV\", \"err\": \"EXPIRED\"}")))
			.contains(new GatewaySmsAdapter.Receipt("m1", "UNDELIVERED", "expired"));
		assertThat(GatewaySmsAdapter.parseReceipt(config, this.json.readTree("{\"id\": \"m1\", \"state\": \"ENROUTE\"}"))).isEmpty();
	}

	/**
	 * Review round 2, finding 1: only 425, 429 and 503 ("not now", nothing queued) are retried at the same provider; any other 5xx or a
	 * 408 may come from a front end that already queued the text, so it is ambiguous (never retried there, at most one other provider).
	 */
	@Test
	void round2_finding1_onlyStatusesThatQueuedNothingAreRetriedAtTheSameProvider() {
		for (int status : new int[] { 425, 429, 503 }) {
			this.gateway.respondWith(status, "");
			SmsResult result = gateway("").send(message("x"));
			assertThat(result.retryable()).as("status %s", status).isTrue();
			assertThat(result.ambiguous()).as("status %s", status).isFalse();
		}
		for (int status : new int[] { 408, 500, 502, 504, 501, 599 }) {
			this.gateway.respondWith(status, "");
			SmsResult result = gateway("").send(message("x"));
			assertThat(result.retryable()).as("status %s", status).isFalse();
			assertThat(result.ambiguous()).as("status %s", status).isTrue();
			assertThat(result.error()).isEqualTo("http_" + status);
		}
		for (int status : new int[] { 425, 429, 503 }) {
			this.gateway.respondWith(status, "");
			SmsResult result = at().send(message("x"));
			assertThat(result.retryable()).as("AT status %s", status).isTrue();
		}
		for (int status : new int[] { 408, 500, 502, 504 }) {
			this.gateway.respondWith(status, "");
			assertThat(at().send(message("x")).ambiguous()).as("AT status %s", status).isTrue();
		}
		// per-recipient codes inside a parsed answer may stay transient
		this.gateway.respondWith(201, recipient(500, ""));
		assertThat(at().send(message("x")).retryable()).isTrue();
	}

	@Test
	void round2_finding1_aConfiguredTransientListMustBeFailureStatusesThatDoNotOverlapSuccess() {
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(", \"transientStatuses\": [429, 503]"), this.relaxed)).isEmpty();
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(", \"transientStatuses\": [200]"), this.relaxed))
			.contains("transientStatuses_invalid");
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(", \"transientStatuses\": [202, 503]"), this.relaxed))
			.contains("transientStatuses_invalid");
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(", \"transientStatuses\": [400]"), this.relaxed))
			.contains("transientStatuses_invalid");
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(", \"transientStatuses\": [404, 503]"), this.relaxed))
			.contains("transientStatuses_invalid");
	}

	/** Review round 2, finding 6: unknown keys and literal credentials in a URL query or a body are refused. */
	@Test
	void round2_finding6_unknownKeysAndLiteralCredentialsInTheRequestAreRefused() {
		assertThat(GatewaySmsAdapter.validate(gatewayConfig(", \"extra\": 1"), this.relaxed)).contains("unknown_key");
		assertThat(AfricasTalkingSmsAdapter.validate(this.json.readTree("{\"username\": \"u\", \"apiKeySecretRef\": \"" + SECRET_NAME
				+ "\", \"apiKey\": \"literal\"}"), this.relaxed)).contains("unknown_key");
		JsonNode inUrl = this.json.readTree("""
				{"url": "https://gw.example.org/send?api_key=abc123&to={to}", "bodyTemplate": "{\\"to\\": \\"{to}\\"}"}""");
		assertThat(GatewaySmsAdapter.validate(inUrl, this.relaxed)).contains("credential_in_request_invalid");
		JsonNode inBody = this.json.readTree("""
				{"url": "https://gw.example.org/send", "bodyTemplate": "{\\"to\\": \\"{to}\\", \\"password\\": \\"hunter2\\"}"}""");
		assertThat(GatewaySmsAdapter.validate(inBody, this.relaxed)).contains("credential_in_request_invalid");
		JsonNode inForm = this.json.readTree("""
				{"url": "https://gw.example.org/send", "bodyFormat": "FORM", "bodyTemplate": "to={to}&token=abc"}""");
		assertThat(GatewaySmsAdapter.validate(inForm, this.relaxed)).contains("credential_in_request_invalid");
		// a placeholder or a harmless key is fine
		JsonNode fine = this.json.readTree("""
				{"url": "https://gw.example.org/send?to={to}&lang=en", "bodyTemplate": "{\\"to\\": \\"{to}\\", \\"from\\": \\"{sender}\\"}"}""");
		assertThat(GatewaySmsAdapter.validate(fine, this.relaxed)).isEmpty();
	}

	// ------------------------------------------------------------------ Africa's Talking

	private AfricasTalkingSmsAdapter at() {
		JsonNode config = this.json.readTree("""
				{"username": "school", "apiKeySecretRef": "%s", "baseUrl": "%s", "connectTimeoutMs": 1000, "readTimeoutMs": 600}"""
			.formatted(SECRET_NAME, this.gateway.url("/version1/messaging")));
		return new AfricasTalkingSmsAdapter("at", config, this.secrets, this.relaxed, this.json);
	}

	private static String recipient(int code, String extra) {
		return "{\"SMSMessageData\": {\"Message\": \"Sent to 1/1\", \"Recipients\": [{\"statusCode\": " + code + ", \"number\": \""
				+ PHONE + "\", \"status\": \"x\", \"cost\": \"KES 0.8000\"" + extra + "}]}}";
	}

	@Test
	void africasTalkingSendsTheDocumentedRequestAndReadsTheRecipient() {
		this.gateway.respondWith(201, recipient(101, ", \"messageId\": \"ATXid_1\""));
		SmsResult result = at().send(message("Hello & welcome"));
		assertThat(result.accepted()).isTrue();
		assertThat(result.providerRef()).isEqualTo("ATXid_1");
		assertThat(result.cost()).isEqualTo("KES 0.8000");
		MockSmsGateway.Received r = this.gateway.received().get(0);
		assertThat(r.method()).isEqualTo("POST");
		assertThat(r.path()).isEqualTo("/version1/messaging");
		assertThat(r.headers().get("apikey")).isEqualTo(SECRET_VALUE);
		assertThat(r.headers().get("accept")).isEqualTo("application/json");
		assertThat(r.body()).isEqualTo("username=school&to=%2B254700123456&message=Hello+%26+welcome&from=SCHOOL");
	}

	@Test
	void africasTalkingMapsItsStatusCodes() {
		java.util.Map<Integer, String> rejections = java.util.Map.of(401, "risk_hold", 403, "invalid_number", 404, "unsupported_number",
				406, "blacklisted", 502, "rejected_by_gateway", 402, "invalid_sender_id", 405, "insufficient_balance");
		rejections.forEach((code, expected) -> {
			this.gateway.respondWith(201, recipient(code, ""));
			SmsResult result = at().send(message("x"));
			assertThat(result.accepted()).as("code %s", code).isFalse();
			assertThat(result.retryable()).as("code %s", code).isFalse();
			assertThat(result.error()).isEqualTo(expected);
		});
		for (int code : new int[] { 407, 500, 501 }) {
			this.gateway.respondWith(201, recipient(code, ""));
			assertThat(at().send(message("x")).retryable()).as("code %s", code).isTrue();
		}
		this.gateway.respondWith(401, "The supplied authentication is invalid");
		assertThat(at().send(message("x")).error()).isEqualTo("auth_failed");
		this.gateway.respondWith(500, "");
		SmsResult serverError = at().send(message("x"));
		// a 500 may come from a front end that already queued the text: never retried at this provider
		assertThat(serverError.retryable()).isFalse();
		assertThat(serverError.ambiguous()).isTrue();
		this.gateway.respondWith(503, "");
		assertThat(at().send(message("x")).retryable()).isTrue();
		this.gateway.respondWith(201, "not json");
		SmsResult malformed = at().send(message("x"));
		assertThat(malformed.accepted()).isFalse();
		assertThat(malformed.retryable()).isFalse();
	}

	@Test
	void africasTalkingTimesOutAndNeedsItsKey() {
		this.gateway.respondWith((r) -> new Answer(201, recipient(101, ""), 3000));
		SmsResult slow = at().send(message("x"));
		assertThat(slow.retryable()).isFalse();
		assertThat(slow.ambiguous()).isTrue();
		assertThat(slow.error()).isEqualTo("timeout");
		SmsSecrets none = (name) -> Optional.empty();
		JsonNode config = this.json.readTree("{\"username\": \"school\", \"apiKeySecretRef\": \"" + SECRET_NAME + "\"}");
		SmsResult result = new AfricasTalkingSmsAdapter("at", config, none, this.relaxed, this.json).send(message("x"));
		assertThat(result.error()).isEqualTo("secret_missing");
	}

	@Test
	void africasTalkingConfigurationAndReceiptStatuses() {
		assertThat(AfricasTalkingSmsAdapter.validate(this.json.readTree("{\"username\": \"school\", \"apiKeySecretRef\": \"" + SECRET_NAME
				+ "\"}"), this.relaxed)).isEmpty();
		assertThat(AfricasTalkingSmsAdapter.validate(this.json.readTree("{\"username\": \"school\", \"apiKeySecretRef\": \"API_KEY\"}"),
				this.relaxed)).contains("api_key_secret_ref_invalid");
		assertThat(AfricasTalkingSmsAdapter.receiptStatus("Success")).isEqualTo("DELIVERED");
		assertThat(AfricasTalkingSmsAdapter.receiptStatus("Failed")).isEqualTo("UNDELIVERED");
		assertThat(AfricasTalkingSmsAdapter.receiptStatus("Sent")).isNull();
	}

}
