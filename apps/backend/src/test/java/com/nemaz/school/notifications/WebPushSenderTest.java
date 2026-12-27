package com.nemaz.school.notifications;

import com.nemaz.school.support.TestVapidKeys;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.notifications.domain.PushSender.PushMessage;
import com.nemaz.school.notifications.domain.PushSender.PushResult;
import com.nemaz.school.notifications.domain.PushSender.PushResult.Outcome;
import com.nemaz.school.notifications.domain.PushSender.WebKeys;
import com.nemaz.school.notifications.domain.WebPushEndpoints;
import com.nemaz.school.notifications.infrastructure.PushProperties;
import com.nemaz.school.notifications.infrastructure.RoutingPushSender;
import com.nemaz.school.notifications.infrastructure.WebPushCrypto;
import com.nemaz.school.notifications.infrastructure.WebPushSender;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** The Web Push sender against a stub push service (no network), the endpoint guard and the router. */
class WebPushSenderTest {

	private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

	private final JsonMapper json = JsonMapper.builder().build();

	private final KeyPair browser = WebPushCrypto.generateKeyPair();

	private final byte[] browserPublic = WebPushCrypto.encodePublicKey((ECPublicKey) this.browser.getPublic());

	private final byte[] auth = new byte[16];

	private final List<Map<String, String>> headers = new CopyOnWriteArrayList<>();

	private final List<byte[]> bodies = new CopyOnWriteArrayList<>();

	private final AtomicInteger status = new AtomicInteger(201);

	private HttpServer server;

	@BeforeEach
	void start() throws IOException {
		new SecureRandom().nextBytes(this.auth);
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.createContext("/push", (exchange) -> {
			Map<String, String> seen = new java.util.HashMap<>();
			exchange.getRequestHeaders().forEach((k, v) -> seen.put(k.toLowerCase(), v.getFirst()));
			this.headers.add(seen);
			this.bodies.add(exchange.getRequestBody().readAllBytes());
			exchange.sendResponseHeaders(this.status.get(), -1);
			exchange.close();
		});
		this.server.start();
	}

	@AfterEach
	void stop() {
		this.server.stop(0);
	}

	private WebPushSender sender() {
		PushProperties.WebPush props = new PushProperties.WebPush(TestVapidKeys.PUBLIC, TestVapidKeys.PRIVATE,
				"mailto:tests@school.example", List.of("push.example"),
				Duration.ofSeconds(2), Duration.ofHours(24));
		// the stub listens on plain http on this machine: only its own address passes the policy
		return new WebPushSender(props, this.json, Clock.systemUTC(),
				(endpoint) -> endpoint.startsWith("http://127.0.0.1:" + this.server.getAddress().getPort()) ? "push.example"
						: null);
	}

	private PushMessage message(boolean urgent) {
		String endpoint = "http://127.0.0.1:" + this.server.getAddress().getPort() + "/push/abc";
		return new PushMessage("WEBPUSH", endpoint, "New message", "Open the app", Map.of("path", "/messages", "notificationId",
				"11111111-1111-1111-1111-111111111111", "studentName", "Sara"), urgent, null,
				new WebKeys(B64.encodeToString(this.browserPublic), B64.encodeToString(this.auth)));
	}

	@Test
	void sendsAnEncryptedVapidSignedRequestWithOnlyTheGenericPayload() throws Exception {
		List<PushResult> results = sender().send(List.of(message(true)));

		assertThat(results).singleElement().satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.SENT));
		Map<String, String> h = this.headers.getFirst();
		assertThat(h.get("authorization")).startsWith("vapid t=").contains(", k=");
		assertThat(h.get("content-encoding")).isEqualTo("aes128gcm");
		assertThat(h.get("ttl")).isEqualTo("86400");
		assertThat(h.get("urgency")).isEqualTo("high");
		byte[] plain = WebPushCryptoTest.decrypt(this.bodies.getFirst(), this.browser, this.browserPublic, this.auth);
		JsonNode payload = this.json.readTree(new String(plain, StandardCharsets.UTF_8));
		assertThat(payload.get("title").asString()).isEqualTo("New message");
		assertThat(payload.get("body").asString()).isEqualTo("Open the app");
		assertThat(payload.get("path").asString()).isEqualTo("/messages");
		assertThat(payload.get("notificationId").asString()).isEqualTo("11111111-1111-1111-1111-111111111111");
		assertThat(payload.get("urgent").asBoolean()).isTrue();
		// nothing else of the notification's data goes to a browser vendor
		assertThat(payload.propertyNames()).containsExactlyInAnyOrder("title", "body", "path", "notificationId", "urgent");
		assertThat(new String(this.bodies.getFirst(), StandardCharsets.ISO_8859_1)).doesNotContain("Sara");
	}

	@Test
	void aNormalPushUsesNormalUrgency() {
		sender().send(List.of(message(false)));
		assertThat(this.headers.getFirst().get("urgency")).isEqualTo("normal");
	}

	@Test
	void goneSubscriptionsAreDeadAndOtherStatusesRetry() {
		this.status.set(410);
		assertThat(sender().send(List.of(message(false)))).singleElement()
			.satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.DEVICE_NOT_REGISTERED));
		this.status.set(404);
		assertThat(sender().send(List.of(message(false)))).singleElement()
			.satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.DEVICE_NOT_REGISTERED));
		this.status.set(429);
		assertThat(sender().send(List.of(message(false)))).singleElement().satisfies((r) -> {
			assertThat(r.outcome()).isEqualTo(Outcome.FAILED);
			assertThat(r.error()).isEqualTo("webpush_http_429");
		});
		this.status.set(503);
		assertThat(sender().send(List.of(message(false)))).singleElement()
			.satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.FAILED));
	}

	@Test
	void redirectsAreNeverFollowed() {
		this.status.set(307);
		assertThat(sender().send(List.of(message(false)))).singleElement()
			.satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.FAILED));
		assertThat(this.bodies).hasSize(1);
	}

	@Test
	void anEndpointOutsideThePushServicesIsNeverCalled() {
		PushMessage elsewhere = new PushMessage("WEBPUSH", "https://internal.example/hook", "T", "B", Map.of(), false, null,
				new WebKeys(B64.encodeToString(this.browserPublic), B64.encodeToString(this.auth)));
		assertThat(sender().send(List.of(elsewhere))).singleElement()
			.satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.DEVICE_NOT_REGISTERED));
		assertThat(this.bodies).isEmpty();
	}

	@Test
	void badKeysAreADeadSubscription() {
		PushMessage bad = new PushMessage("WEBPUSH", message(false).token(), "T", "B", Map.of(), false, null,
				new WebKeys(B64.encodeToString(new byte[65]), B64.encodeToString(this.auth)));
		assertThat(sender().send(List.of(bad))).singleElement()
			.satisfies((r) -> assertThat(r.outcome()).isEqualTo(Outcome.DEVICE_NOT_REGISTERED));
	}

	@Test
	void theEndpointGuardAcceptsOnlyPushServices() {
		List<String> hosts = List.of("fcm.googleapis.com", "push.services.mozilla.com", "push.apple.com", "notify.windows.com");
		assertThat(WebPushEndpoints.allowed("https://fcm.googleapis.com/fcm/send/abc", hosts)).isTrue();
		assertThat(WebPushEndpoints.allowed("https://updates.push.services.mozilla.com/wpush/v2/abc", hosts)).isTrue();
		assertThat(WebPushEndpoints.allowed("https://web.push.apple.com/Qabc", hosts)).isTrue();
		assertThat(WebPushEndpoints.allowed("https://wns2-par02p.notify.windows.com/w/?token=x", hosts)).isTrue();
		assertThat(WebPushEndpoints.allowed("http://fcm.googleapis.com/fcm/send/abc", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://evilfcm.googleapis.com.example/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://notfcm.googleapis.com/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://xfcm.googleapis.com.evil.test/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://fcm.googleapis.com@evil.test/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://user:pw@fcm.googleapis.com/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://fcm.googleapis.com:8443/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://127.0.0.1/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://localhost/x", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("https://169.254.169.254/latest/meta-data", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed("not a url", hosts)).isFalse();
		assertThat(WebPushEndpoints.allowed(null, hosts)).isFalse();
	}

	@Test
	void theRouterGivesEachProviderToItsOwnSender() {
		WebPushSender web = sender();
		com.nemaz.school.notifications.domain.PushSender phone = new com.nemaz.school.notifications.domain.PushSender() {
			@Override
			public List<PushResult> send(List<PushMessage> messages) {
				return messages.stream().map((m) -> PushResult.sent("phone")).toList();
			}

			@Override
			public boolean supports(String provider) {
				return "EXPO".equals(provider);
			}
		};
		RoutingPushSender router = new RoutingPushSender(List.of(web, phone));
		PushMessage expo = new PushMessage("EXPO", "ExponentPushToken[a]", "T", "B", Map.of(), false);

		List<PushResult> results = router.send(List.of(expo, message(false), expo));

		assertThat(results).extracting(PushResult::providerMessageId).containsExactly("phone", "webpush", "phone");
		assertThat(router.supports("WEBPUSH")).isTrue();
		assertThat(router.supports("EXPO")).isTrue();
		assertThat(router.supports("APNS")).isFalse();
		assertThat(new RoutingPushSender(List.of(phone)).supports("WEBPUSH")).isFalse();
	}

}
