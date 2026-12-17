package com.nemaz.school.classroom.infrastructure;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.WebhookNotice;
import com.nemaz.school.classroom.domain.WebhookVerifier.InvalidWebhookException;
import com.nemaz.school.support.ClassroomTestKeys;
import com.nemaz.school.support.MutableClock;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The webhook signature of RealtimeKit: Base64 RSA-SHA256 (PKCS#1 v1.5) over the raw body, checked before parsing; the public key
 * pinned or fetched from the allow-listed well-known URL (a mock server here), cached, fetched again after a failed check at most
 * once per refresh interval (a key rotation is followed, a flood of forgeries does not hammer the provider), and a 5xx-worthy
 * failure when no key can be had.
 */
class RealtimeKitWebhookVerifierTest {

	private static final String BODY = "{\"event\":\"meeting.participantJoined\",\"meeting\":{\"id\":\"m-1\",\"sessionId\":\"s-1\"},"
			+ "\"participant\":{\"peerId\":\"peer-1\",\"customParticipantId\":\"seatRefRandomValue0123456789abcdef\","
			+ "\"joinedAt\":\"2026-12-10T10:00:00.123Z\"}}";

	private HttpServer server;

	private final AtomicReference<String> publishedPem = new AtomicReference<>();

	private final AtomicInteger fetches = new AtomicInteger();

	private final MutableClock clock = new MutableClock();

	@BeforeEach
	void start() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.createContext("/.well-known/webhooks.json", (exchange) -> {
			this.fetches.incrementAndGet();
			String pem = this.publishedPem.get();
			byte[] out = ((pem != null) ? "{\"success\":true,\"data\":{\"publicKey\":" + quote(pem) + "}}" : "{}")
				.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders((pem != null) ? 200 : 503, out.length);
			exchange.getResponseBody().write(out);
			exchange.close();
		});
		this.server.start();
	}

	@AfterEach
	void stop() {
		this.server.stop(0);
	}

	private static String quote(String value) {
		return "\"" + value.replace("\n", "\\n") + "\"";
	}

	private RealtimeKitWebhookVerifier fetching() {
		return new RealtimeKitWebhookVerifier(new RealtimeKitProperties(true, URI.create("https://api.cloudflare.com/client/v4"), "a", "b",
				"SCHOOL_CLASSROOM_SECRET_X",
				URI.create("http://127.0.0.1:" + this.server.getAddress().getPort() + "/.well-known/webhooks.json"), null,
				Duration.ofMinutes(10), Duration.ofSeconds(2), Duration.ofSeconds(2), true), this.clock);
	}

	private RealtimeKitWebhookVerifier pinned(String pem) {
		return new RealtimeKitWebhookVerifier(new RealtimeKitProperties(false, URI.create("https://api.cloudflare.com/client/v4"), null,
				null, null, URI.create("https://api.realtime.cloudflare.com/.well-known/webhooks.json"), pem, Duration.ofMinutes(10),
				Duration.ofSeconds(2), Duration.ofSeconds(2), false), this.clock);
	}

	private static Map<String, String> headers(String signature, String eventId) {
		Map<String, String> headers = new HashMap<>();
		if (signature != null) {
			headers.put("rtk-signature", signature);
		}
		if (eventId != null) {
			headers.put("rtk-uuid", eventId);
		}
		return headers;
	}

	private static byte[] bytes(String body) {
		return body.getBytes(StandardCharsets.UTF_8);
	}

	@Test
	void aCorrectSignatureOverTheRawBodyGivesTheNormalizedNotice() {
		RealtimeKitWebhookVerifier verifier = pinned(ClassroomTestKeys.publicPem());
		assertThat(verifier.configured()).isTrue();
		WebhookNotice notice = verifier.verify(headers(ClassroomTestKeys.sign(bytes(BODY)), "evt-1"), bytes(BODY));
		assertThat(notice.eventId()).isEqualTo("evt-1");
		assertThat(notice.type()).isEqualTo(WebhookNotice.Type.PARTICIPANT_JOINED);
		assertThat(notice.meetingId()).isEqualTo("m-1");
		assertThat(notice.sessionId()).isEqualTo("s-1");
		assertThat(notice.peerId()).isEqualTo("peer-1");
		assertThat(notice.seatRef()).isEqualTo("seatRefRandomValue0123456789abcdef");
		assertThat(notice.joinedAt()).hasToString("2026-12-10T10:00:00.123Z");
		assertThat(notice.leftAt()).isNull();
	}

	@Test
	void tamperedReserializedWrongKeyAndMissingHeadersAreRefused() {
		RealtimeKitWebhookVerifier verifier = pinned(ClassroomTestKeys.publicPem());
		String signature = ClassroomTestKeys.sign(bytes(BODY));
		assertReason(() -> verifier.verify(headers(null, "e"), bytes(BODY)), InvalidWebhookException.Reason.MISSING_SIGNATURE);
		assertReason(() -> verifier.verify(headers("  ", "e"), bytes(BODY)), InvalidWebhookException.Reason.MISSING_SIGNATURE);
		assertReason(() -> verifier.verify(headers("%%%", "e"), bytes(BODY)), InvalidWebhookException.Reason.BAD_SIGNATURE);
		assertReason(() -> verifier.verify(headers(signature, "e"), bytes(BODY.replace("peer-1", "peer-2"))),
				InvalidWebhookException.Reason.BAD_SIGNATURE);
		// the same JSON with other whitespace or key order is another body
		assertReason(() -> verifier.verify(headers(signature, "e"), bytes(BODY.replace(",", ", "))),
				InvalidWebhookException.Reason.BAD_SIGNATURE);
		KeyPair other = ClassroomTestKeys.generate();
		assertReason(() -> verifier.verify(headers(ClassroomTestKeys.sign(other.getPrivate(), bytes(BODY)), "e"), bytes(BODY)),
				InvalidWebhookException.Reason.BAD_SIGNATURE);
		// the signature is checked first: an unsigned event id or body problem is never reached
		assertReason(() -> verifier.verify(headers(signature, null), bytes(BODY)), InvalidWebhookException.Reason.MISSING_EVENT_ID);
		assertReason(() -> verifier.verify(headers(signature, "bad id with spaces"), bytes(BODY)),
				InvalidWebhookException.Reason.MISSING_EVENT_ID);
		String notJson = "not json at all";
		assertReason(() -> verifier.verify(headers(ClassroomTestKeys.sign(bytes(notJson)), "e"), bytes(notJson)),
				InvalidWebhookException.Reason.MALFORMED);
		// an exception never carries the body
		assertThatThrownBy(() -> verifier.verify(headers(signature, "e"), bytes(BODY + "x"))).hasMessageNotContaining("peer-1");
	}

	@Test
	void aPinnedKeyMustBeAnRsaPublicKey() {
		assertThatThrownBy(() -> pinned("-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> pinned("not a pem")).isInstanceOf(IllegalStateException.class);
		assertThat(pinned(null).configured()).isFalse();
	}

	@Test
	void theKeyIsFetchedLazilyCachedAndRefreshedOnARotationAtMostOncePerInterval() {
		KeyPair first = ClassroomTestKeys.generate();
		KeyPair second = ClassroomTestKeys.generate();
		this.publishedPem.set(ClassroomTestKeys.pem(first.getPublic()));
		RealtimeKitWebhookVerifier verifier = fetching();
		assertThat(this.fetches.get()).isZero();
		verifier.verify(headers(ClassroomTestKeys.sign(first.getPrivate(), bytes(BODY)), "e1"), bytes(BODY));
		verifier.verify(headers(ClassroomTestKeys.sign(first.getPrivate(), bytes(BODY)), "e2"), bytes(BODY));
		assertThat(this.fetches.get()).isEqualTo(1);
		// the provider rotates its key: the first notice signed with the new key makes us fetch again (the interval passed)
		this.publishedPem.set(ClassroomTestKeys.pem(second.getPublic()));
		this.clock.advance(Duration.ofMinutes(11));
		verifier.verify(headers(ClassroomTestKeys.sign(second.getPrivate(), bytes(BODY)), "e3"), bytes(BODY));
		assertThat(this.fetches.get()).isEqualTo(2);
		// forgeries right after do not fetch again within the interval
		KeyPair forger = ClassroomTestKeys.generate();
		for (int i = 0; i < 5; i++) {
			assertReason(() -> verifier.verify(headers(ClassroomTestKeys.sign(forger.getPrivate(), bytes(BODY)), "f"), bytes(BODY)),
					InvalidWebhookException.Reason.BAD_SIGNATURE);
		}
		assertThat(this.fetches.get()).isEqualTo(2);
		// and the old key no longer verifies
		assertReason(() -> verifier.verify(headers(ClassroomTestKeys.sign(first.getPrivate(), bytes(BODY)), "old"), bytes(BODY)),
				InvalidWebhookException.Reason.BAD_SIGNATURE);
	}

	@Test
	void withoutAnyKeyTheNoticeCannotBeDecidedAndTheProviderShouldRetry() {
		this.publishedPem.set(null);
		RealtimeKitWebhookVerifier verifier = fetching();
		assertThatThrownBy(() -> verifier.verify(headers(ClassroomTestKeys.sign(bytes(BODY)), "e"), bytes(BODY)))
			.isInstanceOfSatisfying(VideoProviderException.class,
					(ex) -> assertThat(ex.code()).isEqualTo("realtimekit_key_unavailable"));
		// the key URL must be on the allow-listed host when insecure URLs are not allowed
		RealtimeKitWebhookVerifier offList = new RealtimeKitWebhookVerifier(new RealtimeKitProperties(true,
				URI.create("https://api.cloudflare.com/client/v4"), "a", "b", "SCHOOL_CLASSROOM_SECRET_X",
				URI.create("https://keys.example.com/.well-known/webhooks.json"), null, Duration.ofMinutes(10), Duration.ofSeconds(2),
				Duration.ofSeconds(2), false), this.clock);
		int before = this.fetches.get();
		assertThatThrownBy(() -> offList.verify(headers(ClassroomTestKeys.sign(bytes(BODY)), "e"), bytes(BODY)))
			.isInstanceOf(VideoProviderException.class);
		assertThat(this.fetches.get()).isEqualTo(before);
	}

	private static void assertReason(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, InvalidWebhookException.Reason reason) {
		assertThatThrownBy(call).isInstanceOfSatisfying(InvalidWebhookException.class, (ex) -> assertThat(ex.reason()).isEqualTo(reason));
	}

}
