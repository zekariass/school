package com.nemaz.school.system.email;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ZeptoMail's bounce and complaint webhook ({@code POST /api/v1/email/webhooks/zeptomail}), public by design: the HMAC-SHA256
 * signature over the raw body ({@code producer-signature: ts=..;s=..;s-algorithm=HmacSHA256}) comes first and nothing is
 * recorded before it. This class is the named test of the endpoint's entry in {@code MatrixAllowList}.
 */
@IntegrationTest
class ZeptoMailWebhookTest extends AuthTestSupport {

	private static final String PATH = "/api/v1/email/webhooks/zeptomail";

	private static final String KEY = "test-zeptomail-webhook-key-not-a-secret-0123456789";

	@Autowired
	EmailSuppressions suppressions;

	@Autowired
	ControllableRateLimitStore rateLimits;

	@BeforeEach
	@AfterEach
	void clean() {
		this.rateLimits.restore();
		this.jdbc.update("delete from email_suppressions where address like 'hook-%'");
	}

	private static String address() {
		return "hook-" + Ids.newId().toString().substring(24) + "@example.org";
	}

	private static String event(String name, String address) {
		return """
				{"event_name":["%s"],"event_message":{"email_info":{"email_reference":"r","client_reference":"c","subject":"secret subject",
				"to":{"email_address":[{"address":"%s"}]},"processed_time":"2026-12-23T10:00:00Z"},
				"event_data":{"details":[{"reason":"mailbox does not exist","time":"2026-12-23T10:00:01Z","diagnostic_message":"550 5.1.1"}],
				"object":"%s"},"request_id":"q"},"mailagent_key":"k","webhook_request_id":"w"}""".formatted(name, address, name.replace(" ", ""));
	}

	private static String sign(byte[] body, String key) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		return URLEncoder.encode(Base64.getEncoder().encodeToString(mac.doFinal(body)), StandardCharsets.UTF_8);
	}

	private String header(String body, long ts) throws Exception {
		return "ts=" + ts + ";s=" + sign(body.getBytes(StandardCharsets.UTF_8), KEY) + ";s-algorithm=HmacSHA256";
	}

	private int send(String body, String signatureHeader, String ip) throws Exception {
		MockHttpServletRequestBuilder request = post(PATH).with(ClientAddress.from(ip))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body.getBytes(StandardCharsets.UTF_8));
		if (signatureHeader != null) {
			request = request.header("producer-signature", signatureHeader);
		}
		return this.mvc.perform(request).andReturn().getResponse().getStatus();
	}

	private int signed(String body) throws Exception {
		return send(body, header(body, this.clock.millis()), ClientAddress.random());
	}

	private int count(String address) {
		return this.jdbc.queryForObject("select count(*) from email_suppressions where address = ?", Integer.class, address);
	}

	@Test
	void aSignedHardBounceMarksEveryRecipientUndeliverableOnceAndAReplayOnlyCounts() throws Exception {
		String address = address();
		String body = event("hardbounce", address);

		assertThat(signed(body)).isEqualTo(200);
		assertThat(signed(body)).isEqualTo(200);

		assertThat(count(address)).isEqualTo(1);
		assertThat(this.jdbc.queryForMap("select reason, source, event_count from email_suppressions where address = ?", address))
			.containsEntry("reason", "HARD_BOUNCE")
			.containsEntry("source", "WEBHOOK")
			.containsEntry("event_count", 2);
		assertThat(this.suppressions.contains(address.toUpperCase())).isTrue();
		// nothing of the notice is stored but the address and a code: not the subject, the reason or the diagnostic text
		assertThat(this.jdbc.queryForObject("select cast(e as text) from email_suppressions e where address = ?", String.class, address))
			.doesNotContain("secret subject").doesNotContain("mailbox does not exist").doesNotContain("550");
	}

	@Test
	void aSpamComplaintIsRecordedAsAComplaintAndOtherEventsAreIgnored() throws Exception {
		String complaint = address();
		String soft = address();
		String delivered = address();

		assertThat(signed(event("feedbackloop", complaint))).isEqualTo(200);
		assertThat(signed(event("softbounce", soft))).isEqualTo(200);
		assertThat(signed(event("email_delivered", delivered))).isEqualTo(200);

		assertThat(this.jdbc.queryForObject("select reason from email_suppressions where address = ?", String.class, complaint))
			.isEqualTo("COMPLAINT");
		assertThat(count(soft)).isZero();
		assertThat(count(delivered)).isZero();
	}

	@Test
	void aNoticeThatIsNotSignedCorrectlyIsRefusedBeforeAnythingIsRecorded() throws Exception {
		String address = address();
		String body = event("hardbounce", address);
		long now = this.clock.millis();
		String good = header(body, now);
		String ip = ClientAddress.random();

		assertThat(send(body, good.replace(";s=", ";s=AAAA"), ip)).isEqualTo(401);
		assertThat(send(body, "ts=" + now + ";s=" + sign(body.getBytes(StandardCharsets.UTF_8), "another-key-0123456789") + ";s-algorithm=HmacSHA256", ip))
			.isEqualTo(401);
		// tampered body under a good signature
		assertThat(send(body.replace("hardbounce", "hardbounc3"), good, ip)).isEqualTo(401);
		assertThat(send(body + " ", good, ip)).isEqualTo(401);
		// the algorithm is never taken from the header
		assertThat(send(body, good.replace("HmacSHA256", "HmacSHA1"), ip)).isEqualTo(401);
		assertThat(send(body, good.replace("HmacSHA256", "none"), ip)).isEqualTo(401);
		// stale and future timestamps (a replay of an old capture)
		assertThat(send(body, header(body, now - 11 * 60_000L), ip)).isEqualTo(401);
		assertThat(send(body, header(body, now + 11 * 60_000L), ip)).isEqualTo(401);
		// missing parts, garbage
		assertThat(send(body, "s=" + sign(body.getBytes(StandardCharsets.UTF_8), KEY) + ";s-algorithm=HmacSHA256", ip)).isEqualTo(401);
		assertThat(send(body, "ts=" + now + ";s-algorithm=HmacSHA256", ip)).isEqualTo(401);
		assertThat(send(body, "ts=abc;s=!!;s-algorithm=HmacSHA256", ip)).isEqualTo(401);
		assertThat(send(body, "garbage", ip)).isEqualTo(401);

		assertThat(count(address)).isZero();
	}

	@Test
	void aRequestWithNoSignatureAtAllIsAnsweredButChangesNothing() throws Exception {
		String address = address();

		// the console's URL check when a webhook is added sends no signature: 200, and it must not be able to mark anything
		assertThat(send(event("hardbounce", address), null, ClientAddress.random())).isEqualTo(200);

		assertThat(count(address)).isZero();
	}

	@Test
	void aSignedNoticeThatIsNotAnEventIsAnsweredAndIgnored() throws Exception {
		assertThat(signed("not json at all")).isEqualTo(200);
		assertThat(signed("{}")).isEqualTo(200);
		assertThat(signed("[]")).isEqualTo(200);
	}

	@Test
	void anOversizedBodyIsRefusedWithoutBeingRead() throws Exception {
		String big = "x".repeat(70_000);

		assertThat(send(big, header(big, this.clock.millis()), ClientAddress.random())).isEqualTo(413);
	}

	@Test
	void theBearerTokenIsIgnoredAndTheEndpointNeedsNoSession() throws Exception {
		String address = address();
		String body = event("hardbounce", address);

		// a request with a garbage bearer header still reaches the signature check (and passes it)
		this.mvc.perform(post(PATH).with(ClientAddress.fromRandom())
			.header("Authorization", "Bearer not-a-token")
			.header("producer-signature", header(body, this.clock.millis()))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body.getBytes(StandardCharsets.UTF_8))).andExpect(status().isOk());

		assertThat(count(address)).isEqualTo(1);
	}

	@Test
	void theRateLimitPerAddressAppliesAndFailsClosedWhenTheLimiterIsDown() throws Exception {
		String ip = ClientAddress.random();
		int last = 0;
		for (int i = 0; i < 125; i++) {
			last = send("{}", null, ip);
		}
		assertThat(last).isEqualTo(429);

		this.rateLimits.set(State.DOWN);
		assertThat(send("{}", null, ClientAddress.random())).isEqualTo(503);
	}

}
