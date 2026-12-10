package com.nemaz.school.sms;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.sms.application.CircuitBreaker;
import com.nemaz.school.sms.application.ProviderRegistry;
import com.nemaz.school.sms.application.SmsAdminService;
import com.nemaz.school.sms.application.SmsDispatcher;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.TestSmsSecrets;
import com.nemaz.school.system.SmsSender.Purpose;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Delivery receipts: the signature (or the shared token) is checked in constant time over the raw body before anything is read;
 * unknown providers, providers without a webhook and a missing secret are one 404; a forged, unsigned, truncated or oversized
 * receipt changes nothing; a valid one is appended once and a replay is a no-op; a receipt for an unknown message is ignored.
 */
@IntegrationTest
class SmsReceiptTest {

	private static final String HOOK_SECRET = "SCHOOL_SMS_SECRET_TEST_HOOK";

	private static final String HOOK_VALUE = "webhook-canary-secret-5d9e1b27";

	@Autowired
	MockMvc mvc;

	@Autowired
	SmsDispatcher dispatcher;

	@Autowired
	SmsAdminService admin;

	@Autowired
	ProviderRegistry registry;

	@Autowired
	CircuitBreaker breaker;

	@Autowired
	TestSmsSecrets secrets;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	JsonMapper json;

	SmsTestHarness harness;

	MockSmsGateway server;

	@BeforeEach
	void setUp() {
		this.harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis,
				this.json);
		this.harness.reset();
		this.server = new MockSmsGateway();
		this.server.respondWith(200, "{\"status\": \"queued\", \"id\": \"msg-100\"}");
		this.secrets.put(HOOK_SECRET, HOOK_VALUE);
		this.harness.gatewayProvider("hook-hmac", this.server, true, WebhookMode.HMAC_SHA256, "X-Signature", HOOK_SECRET);
		this.harness.gatewayProvider("hook-token", this.server, true, WebhookMode.TOKEN_HEADER, "X-Hook-Token", HOOK_SECRET);
		this.harness.gatewayProvider("no-hook", this.server, true);
		this.harness.routeCountry(null, "hook-hmac");
		assertThat(this.dispatcher.dispatch(this.harness.phone(), "x", Purpose.NOTICE, "en", null).sent()).isTrue();
	}

	@AfterEach
	void tearDown() {
		this.server.close();
		this.harness.reset();
	}

	private static String sign(String body, String secret) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
	}

	private static String stripRequestId(String problem) {
		return problem.replaceAll("\"requestId\":\"[^\"]*\"", "");
	}

	private int receiptRows() {
		return this.jdbc.queryForObject("select count(*) from sms_delivery_attempts where event_type = 'RECEIPT'", Integer.class);
	}

	private org.springframework.test.web.servlet.ResultActions send(String provider, String body, String header, String value)
			throws Exception {
		var request = post("/api/v1/sms/receipts/" + provider).contentType(MediaType.APPLICATION_JSON).content(body)
			.with(ClientAddress.fromRandom());
		if (header != null) {
			request = request.header(header, value);
		}
		return this.mvc.perform(request);
	}

	@Test
	void aSignedReceiptIsAppendedOnceAndAReplayChangesNothing() throws Exception {
		String body = "{\"id\": \"msg-100\", \"state\": \"DELIVERED\"}";
		send("hook-hmac", body, "X-Signature", sign(body, HOOK_VALUE)).andExpect(status().isNoContent());
		assertThat(receiptRows()).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from sms_delivery_attempts where event_type = 'RECEIPT'", String.class))
			.isEqualTo("DELIVERED");
		send("hook-hmac", body, "X-Signature", "sha256=" + sign(body, HOOK_VALUE)).andExpect(status().isNoContent());
		assertThat(receiptRows()).isEqualTo(1);
		// the SEND row is untouched (append-only) and the receipt points at it
		assertThat(this.jdbc.queryForObject("select count(*) from sms_delivery_attempts r join sms_delivery_attempts s on s.id = r.attempt_id "
				+ "where r.event_type = 'RECEIPT' and s.event_type = 'SEND' and s.status = 'ACCEPTED'", Integer.class)).isEqualTo(1);
	}

	@Test
	void aFailedReceiptRecordsACleanCode() throws Exception {
		String body = "{\"id\": \"msg-100\", \"state\": \"FAILED\", \"reason\": \"EXPIRED\"}";
		send("hook-hmac", body, "X-Signature", sign(body, HOOK_VALUE)).andExpect(status().isNoContent());
		assertThat(this.jdbc.queryForObject("select status || ':' || error_code from sms_delivery_attempts where event_type = 'RECEIPT'",
				String.class)).isEqualTo("UNDELIVERED:expired");
	}

	@Test
	void forgedUnsignedAndTamperedReceiptsAreRefusedAndChangeNothing() throws Exception {
		String body = "{\"id\": \"msg-100\", \"state\": \"DELIVERED\"}";
		send("hook-hmac", body, null, null).andExpect(status().isUnauthorized());
		send("hook-hmac", body, "X-Signature", sign(body, "another-secret")).andExpect(status().isUnauthorized());
		send("hook-hmac", body, "X-Signature", "not hex or base64 !!").andExpect(status().isUnauthorized());
		send("hook-hmac", body, "X-Signature", sign(body.replace("DELIVERED", "FAILED"), HOOK_VALUE)).andExpect(status().isUnauthorized());
		send("hook-hmac", body, "X-Signature", "").andExpect(status().isUnauthorized());
		assertThat(receiptRows()).isZero();
	}

	@Test
	void theSharedTokenModeComparesTheTokenExactly() throws Exception {
		String body = "{\"id\": \"msg-100\", \"state\": \"DELIVERED\"}";
		send("hook-token", body, "X-Hook-Token", HOOK_VALUE + "x").andExpect(status().isUnauthorized());
		send("hook-token", body, "X-Hook-Token", HOOK_VALUE.substring(1)).andExpect(status().isUnauthorized());
		send("hook-token", body, null, null).andExpect(status().isUnauthorized());
		// a valid token for a message of another provider is simply an unknown message: accepted and ignored
		send("hook-token", body, "X-Hook-Token", HOOK_VALUE).andExpect(status().isNoContent());
		assertThat(receiptRows()).isZero();
	}

	@Test
	void unknownProvidersProvidersWithoutAWebhookAndAMissingSecretAreTheSame404() throws Exception {
		String body = "{\"id\": \"msg-100\", \"state\": \"DELIVERED\"}";
		String unknown = stripRequestId(send("nobody", body, "X-Signature", sign(body, HOOK_VALUE)).andExpect(status().isNotFound())
			.andReturn().getResponse().getContentAsString());
		assertThat(stripRequestId(send("no-hook", body, "X-Signature", sign(body, HOOK_VALUE)).andExpect(status().isNotFound())
			.andReturn().getResponse().getContentAsString())).isEqualTo(unknown);
		assertThat(stripRequestId(send("BAD_ID", body, null, null).andExpect(status().isNotFound()).andReturn().getResponse()
			.getContentAsString())).isEqualTo(unknown);
		this.secrets.clear();
		assertThat(stripRequestId(send("hook-hmac", body, "X-Signature", sign(body, HOOK_VALUE)).andExpect(status().isNotFound())
			.andReturn().getResponse().getContentAsString())).isEqualTo(unknown);
		assertThat(receiptRows()).isZero();
	}

	@Test
	void anOversizedOrMalformedBodyIsRefusedBeforeItChangesAnything() throws Exception {
		String big = "{\"id\": \"msg-100\", \"state\": \"DELIVERED\", \"pad\": \"" + "x".repeat(20_000) + "\"}";
		send("hook-hmac", big, "X-Signature", sign(big, HOOK_VALUE)).andExpect(status().isUnauthorized());
		String broken = "{\"id\": ";
		send("hook-hmac", broken, "X-Signature", sign(broken, HOOK_VALUE)).andExpect(status().isBadRequest());
		assertThat(receiptRows()).isZero();
	}

	/** Finding 10: Africa's Talking posts a form body; no filter may have consumed it before the receipt service reads the raw bytes. */
	@Test
	void finding10_aFormEncodedAfricasTalkingReceiptIsReadAndApplied() throws Exception {
		tools.jackson.databind.JsonNode config = this.json.readTree("""
				{"username": "u", "apiKeySecretRef": "%s", "baseUrl": "%s"}""".formatted(SmsTestHarness.SECRET_NAME,
				this.server.url("/version1/messaging")));
		this.admin.saveProvider("at-hook", com.nemaz.school.sms.domain.SmsProviderConfig.Kind.AFRICASTALKING, "AT", true, config,
				WebhookMode.TOKEN_HEADER, "X-Hook-Token", HOOK_SECRET, null);
		this.harness.routeCountry(null, "at-hook");
		this.server.respondWith(201, "{\"SMSMessageData\": {\"Recipients\": [{\"statusCode\": 101, \"messageId\": \"ATXid_5\", \"cost\": \"KES 0.8000\"}]}}");
		assertThat(this.dispatcher.dispatch(this.harness.phone(), "x", Purpose.NOTICE, "en", null).sent()).isTrue();
		this.mvc.perform(post("/api/v1/sms/receipts/at-hook").contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.content("id=ATXid_5&status=Failed&failureReason=InvalidPhoneNumber&phoneNumber=%2B254700000000").header("X-Hook-Token", HOOK_VALUE)
			.with(ClientAddress.fromRandom())).andExpect(status().isNoContent());
		assertThat(this.jdbc.queryForObject("select status || ':' || error_code from sms_delivery_attempts where event_type = 'RECEIPT'", String.class))
			.isEqualTo("UNDELIVERED:provider_error");
		// the phone number of the report is never kept
		assertThat(String.join("\n", this.jdbc.queryForList("select row_to_json(t)::text from sms_delivery_attempts t", String.class)))
			.doesNotContain("254700000000");
	}

	@Test
	void aReceiptForAMessageThePlatformDoesNotKnowIsIgnored() throws Exception {
		String body = "{\"id\": \"someone-elses\", \"state\": \"DELIVERED\"}";
		send("hook-hmac", body, "X-Signature", sign(body, HOOK_VALUE)).andExpect(status().isNoContent());
		String notFinal = "{\"id\": \"msg-100\", \"state\": \"ENROUTE\"}";
		send("hook-hmac", notFinal, "X-Signature", sign(notFinal, HOOK_VALUE)).andExpect(status().isNoContent());
		assertThat(receiptRows()).isZero();
	}

}
