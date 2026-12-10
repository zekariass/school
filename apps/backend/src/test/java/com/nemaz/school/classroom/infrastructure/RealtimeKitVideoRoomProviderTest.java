package com.nemaz.school.classroom.infrastructure;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoRoomProvider.IssuedParticipant;
import com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantReport;
import com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantSpec;
import com.nemaz.school.classroom.domain.VideoRoomProvider.RoomSpec;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The RealtimeKit adapter against a mock server on this machine (no network, no account): the documented requests field by field
 * (and nothing more: no picture, never {@code record_on_start: true}), the documented answers, and every failure: 4xx, 5xx, 429,
 * timeout (a write is never repeated, a read once), malformed JSON, a failure envelope, the wrong content type, an oversized answer,
 * a redirect, a missing token variable and a host outside the allow-list. The API token never reaches a log or an exception.
 */
@ExtendWith(OutputCaptureExtension.class)
class RealtimeKitVideoRoomProviderTest {

	private static final String CANARY_A = "CANARYapiTOKENrealtimekit-0123456789";

	/** Three base64url parts like a JWT, deliberately not a real one. */
	private static final String ISSUED = "hdrTestToken.bodyTestToken.sigTestToken";

	private static final String SEAT = "seatRefRandomValue0123456789abcdef";

	private final JsonMapper json = JsonMapper.builder().build();

	private HttpServer server;

	private final List<Recorded> requests = new CopyOnWriteArrayList<>();

	private final AtomicReference<Answer> answer = new AtomicReference<>();

	private record Recorded(String method, String path, String authorization, String contentType, String body) {
	}

	private record Answer(int status, String contentType, String body, long delayMillis) {
	}

	@BeforeEach
	void start() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.createContext("/", this::handle);
		this.server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
		this.server.start();
	}

	@AfterEach
	void stop() {
		this.server.stop(0);
	}

	private void handle(HttpExchange exchange) throws IOException {
		byte[] body = exchange.getRequestBody().readAllBytes();
		this.requests.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
				exchange.getRequestHeaders().getFirst("Authorization"), exchange.getRequestHeaders().getFirst("Content-Type"),
				new String(body, StandardCharsets.UTF_8)));
		Answer a = this.answer.get();
		if (a.delayMillis() > 0) {
			try {
				Thread.sleep(a.delayMillis());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
		byte[] out = a.body().getBytes(StandardCharsets.UTF_8);
		if (a.contentType() != null) {
			exchange.getResponseHeaders().add("Content-Type", a.contentType());
		}
		if (a.status() == 302) {
			exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
		}
		exchange.sendResponseHeaders(a.status(), (out.length == 0) ? -1 : out.length);
		if (out.length > 0) {
			exchange.getResponseBody().write(out);
		}
		exchange.close();
	}

	private void answer(int status, String body) {
		this.answer.set(new Answer(status, "application/json; charset=utf-8", body, 0));
	}

	private RealtimeKitProperties props(URI base) {
		return new RealtimeKitProperties(true, base, "acc0123456789abcdef", "app-0000-1111", "SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN",
				URI.create("http://127.0.0.1/keys"), null, Duration.ofMinutes(10), Duration.ofSeconds(2), Duration.ofMillis(800), true);
	}

	private RealtimeKitVideoRoomProvider adapter() {
		return new RealtimeKitVideoRoomProvider(props(URI.create("http://127.0.0.1:" + this.server.getAddress().getPort() + "/client/v4")),
				(name) -> "SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN".equals(name) ? Optional.of(CANARY_A) : Optional.empty());
	}

	private static ParticipantSpec spec() {
		return new ParticipantSpec(SEAT, "learner_video", "Selam", Instant.parse("2026-12-10T09:59:00Z"),
				Instant.parse("2026-12-10T11:15:00Z"));
	}

	private static final String ROOT = "/client/v4/accounts/acc0123456789abcdef/realtime/kit/app-0000-1111/";

	@Test
	void createMeetingSendsATitleAndNeverRecords() {
		answer(201, "{\"success\":true,\"data\":{\"id\":\"bbb1c2d3-meeting\",\"title\":\"x\",\"record_on_start\":false}}");
		assertThat(adapter().createRoom(new RoomSpec("room-ref-1")).meetingId()).isEqualTo("bbb1c2d3-meeting");
		Recorded sent = this.requests.getFirst();
		assertThat(sent.method()).isEqualTo("POST");
		assertThat(sent.path()).isEqualTo(ROOT + "meetings");
		assertThat(sent.authorization()).isEqualTo("Bearer " + CANARY_A);
		assertThat(sent.contentType()).startsWith("application/json");
		JsonNode body = this.json.readTree(sent.body());
		assertThat(body.propertyNames()).containsExactlyInAnyOrder("title", "record_on_start");
		assertThat(body.get("title").asString()).isEqualTo("room-ref-1");
		assertThat(body.get("record_on_start").asBoolean()).isFalse();
	}

	@Test
	void addParticipantSendsTheDocumentedFieldsOnlyAndReadsTheToken() {
		answer(201, "{\"success\":true,\"data\":{\"id\":\"part-123\",\"token\":\"" + ISSUED
				+ "\",\"preset_name\":\"learner_video\",\"custom_participant_id\":\"" + SEAT + "\",\"expires_on\":\"2026-12-10T11:15:00Z\"}}");
		IssuedParticipant issued = adapter().addParticipant("meeting-1", spec());
		assertThat(issued.participantId()).isEqualTo("part-123");
		assertThat(issued.token()).isEqualTo(ISSUED);
		assertThat(issued.expiresOn()).isEqualTo(Instant.parse("2026-12-10T11:15:00Z"));
		Recorded sent = this.requests.getFirst();
		assertThat(sent.path()).isEqualTo(ROOT + "meetings/meeting-1/participants");
		JsonNode body = this.json.readTree(sent.body());
		assertThat(body.propertyNames()).containsExactlyInAnyOrder("custom_participant_id", "preset_name", "name", "token");
		assertThat(body.get("custom_participant_id").asString()).isEqualTo(SEAT);
		assertThat(body.get("preset_name").asString()).isEqualTo("learner_video");
		assertThat(body.get("name").asString()).isEqualTo("Selam");
		assertThat(body.get("token").propertyNames()).containsExactlyInAnyOrder("not_before", "expires_on");
		assertThat(body.get("token").get("not_before").asString()).isEqualTo("2026-12-10T09:59:00Z");
		assertThat(body.get("token").get("expires_on").asString()).isEqualTo("2026-12-10T11:15:00Z");
	}

	@Test
	void revokeKickAllDisableAndTheSessionReportUseTheDocumentedCalls() {
		answer(200, "{\"success\":true,\"data\":{}}");
		RealtimeKitVideoRoomProvider adapter = adapter();
		adapter.revokeToken("meeting-1", "part-1", ISSUED);
		adapter.endSession("meeting-1");
		adapter.disable("meeting-1");
		assertThat(this.requests).extracting(Recorded::method, Recorded::path)
			.containsExactly(org.assertj.core.groups.Tuple.tuple("DELETE", ROOT + "meetings/meeting-1/participants/part-1/token"),
					org.assertj.core.groups.Tuple.tuple("POST", ROOT + "meetings/meeting-1/active-session/kick-all"),
					org.assertj.core.groups.Tuple.tuple("PATCH", ROOT + "meetings/meeting-1"));
		assertThat(this.json.readTree(this.requests.get(0).body()).get("token").asString()).isEqualTo(ISSUED);
		assertThat(this.json.readTree(this.requests.get(2).body()).get("status").asString()).isEqualTo("INACTIVE");
		// already gone is fine for the three
		answer(404, "{\"success\":false}");
		adapter.endSession("meeting-1");
		adapter.disable("meeting-1");
		// the session report
		answer(200, "{\"success\":true,\"data\":{\"participant\":{\"custom_participant_id\":\"" + SEAT
				+ "\",\"joined_at\":\"2026-12-10T10:00:05Z\",\"left_at\":\"2026-12-10T10:30:05.500Z\",\"duration\":30.0,"
				+ "\"preset_name\":\"learner_video\"}}}");
		ParticipantReport report = adapter.sessionParticipant("session-9", "part-1").orElseThrow();
		assertThat(report.customParticipantId()).isEqualTo(SEAT);
		assertThat(report.joinedAt()).isEqualTo(Instant.parse("2026-12-10T10:00:05Z"));
		assertThat(report.leftAt()).isEqualTo(Instant.parse("2026-12-10T10:30:05.500Z"));
		assertThat(report.durationMinutes()).isEqualTo(30.0);
		assertThat(this.requests.getLast().method()).isEqualTo("GET");
		assertThat(this.requests.getLast().path()).isEqualTo(ROOT + "sessions/session-9/participants/part-1");
		// a participant the provider has no record of (a no-show)
		answer(404, "{\"success\":false}");
		assertThat(adapter.sessionParticipant("session-9", "part-2")).isEmpty();
	}

	@Test
	void everyFailureIsACodeAndAWriteIsNeverRepeated(CapturedOutput output) {
		RealtimeKitVideoRoomProvider adapter = adapter();
		assertFailure(adapter, 400, "application/json", "{\"success\":false,\"error\":\"" + CANARY_A + " is wrong\"}",
				"realtimekit_http_4xx", VideoProviderException.Kind.REJECTED);
		assertFailure(adapter, 401, "application/json", "{}", "realtimekit_unauthorized", VideoProviderException.Kind.REJECTED);
		assertFailure(adapter, 500, "application/json", "{}", "realtimekit_http_5xx", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 429, "application/json", "{}", "realtimekit_rate_limited", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 302, "application/json", "", "realtimekit_redirect", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 201, "application/json", "{not json", "realtimekit_malformed", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 201, "application/json", "{\"success\":false,\"data\":{\"id\":\"p\",\"token\":\"" + ISSUED + "\"}}",
				"realtimekit_malformed", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 201, "application/json", "{\"success\":true,\"data\":{\"id\":\"p\",\"token\":\"not a jwt\"}}",
				"realtimekit_malformed", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 201, "application/json", "{\"success\":true,\"data\":{\"id\":\"../../x\",\"token\":\"" + ISSUED
				+ "\"}}", "realtimekit_malformed", VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 201, "text/html", "<html>" + ISSUED + "</html>", "realtimekit_bad_content_type",
				VideoProviderException.Kind.UNAVAILABLE);
		assertFailure(adapter, 201, "application/json", "{\"pad\":\"" + "x".repeat(70_000) + "\"}", "realtimekit_answer_too_large",
				VideoProviderException.Kind.UNAVAILABLE);
		// a timeout of a write: reported, and the create is not sent a second time
		this.requests.clear();
		this.answer.set(new Answer(201, "application/json", "{}", 2_000));
		assertThatThrownBy(() -> adapter.addParticipant("meeting-1", spec())).isInstanceOf(VideoProviderException.class)
			.hasMessage("realtimekit_timeout");
		assertThat(this.requests).hasSize(1);
		// a timeout of a read is tried once more
		this.requests.clear();
		assertThatThrownBy(() -> adapter.sessionParticipant("s", "p")).isInstanceOf(VideoProviderException.class)
			.hasMessage("realtimekit_timeout");
		assertThat(this.requests).hasSize(2);
		// the API token and the participant token never reach a log line
		assertThat(output.getAll()).doesNotContain(CANARY_A).doesNotContain(ISSUED);
	}

	private void assertFailure(RealtimeKitVideoRoomProvider adapter, int status, String type, String body, String code,
			VideoProviderException.Kind kind) {
		this.answer.set(new Answer(status, type, body, 0));
		assertThatThrownBy(() -> adapter.addParticipant("meeting-1", spec())).as(code)
			.isInstanceOfSatisfying(VideoProviderException.class, (ex) -> {
				assertThat(ex.code()).isEqualTo(code);
				assertThat(ex.kind()).isEqualTo(kind);
				assertThat(ex.getMessage()).doesNotContain(CANARY_A).doesNotContain(ISSUED).doesNotContain("127.0.0.1");
			});
	}

	@Test
	void aMissingTokenVariableAndUnsafeConfigurationAreRefused() {
		RealtimeKitVideoRoomProvider noToken = new RealtimeKitVideoRoomProvider(
				props(URI.create("http://127.0.0.1:" + this.server.getAddress().getPort())), (name) -> Optional.empty());
		assertThatThrownBy(() -> noToken.createRoom(new RoomSpec("r"))).isInstanceOfSatisfying(VideoProviderException.class,
				(ex) -> assertThat(ex.kind()).isEqualTo(VideoProviderException.Kind.NOT_CONFIGURED));
		assertThat(this.requests).isEmpty();
		// deployed rules (no insecure URLs): only https on the provider's own host
		for (String url : new String[] { "http://api.cloudflare.com/client/v4", "https://evil.example.com/client/v4",
				"https://user@api.cloudflare.com/client/v4" }) {
			RealtimeKitProperties deployed = new RealtimeKitProperties(true, URI.create(url), "acc", "app",
					"SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN", URI.create("https://api.realtime.cloudflare.com/k"), null, Duration.ofMinutes(1),
					Duration.ofSeconds(1), Duration.ofSeconds(1), false);
			assertThatThrownBy(() -> new RealtimeKitVideoRoomProvider(deployed, (name) -> Optional.of(CANARY_A))).as(url)
				.isInstanceOf(IllegalStateException.class)
				.hasMessageNotContaining(CANARY_A);
		}
		RealtimeKitProperties good = new RealtimeKitProperties(true, URI.create("https://api.cloudflare.com/client/v4"), "acc", "app",
				"SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN", URI.create("https://api.realtime.cloudflare.com/k"), null, Duration.ofMinutes(1),
				Duration.ofSeconds(1), Duration.ofSeconds(1), false);
		assertThat(new RealtimeKitVideoRoomProvider(good, (name) -> Optional.of(CANARY_A)).toString()).doesNotContain(CANARY_A);
		// a token reference that is not a SCHOOL_CLASSROOM_SECRET_ name, a missing account
		assertThatThrownBy(() -> new RealtimeKitVideoRoomProvider(new RealtimeKitProperties(true, URI.create("https://api.cloudflare.com"),
				"acc", "app", "DB_PASSWORD", URI.create("https://api.realtime.cloudflare.com/k"), null, Duration.ofMinutes(1),
				Duration.ofSeconds(1), Duration.ofSeconds(1), false), (name) -> Optional.of(CANARY_A)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("API_TOKEN_REF");
		assertThatThrownBy(() -> new RealtimeKitVideoRoomProvider(new RealtimeKitProperties(true, URI.create("https://api.cloudflare.com"),
				null, "app", "SCHOOL_CLASSROOM_SECRET_X", URI.create("https://api.realtime.cloudflare.com/k"), null, Duration.ofMinutes(1),
				Duration.ofSeconds(1), Duration.ofSeconds(1), false), (name) -> Optional.of(CANARY_A)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("ACCOUNT_ID");
		// ids from a caller are never put in a path unchecked
		assertThatThrownBy(() -> adapter().endSession("../../accounts")).isInstanceOf(VideoProviderException.class);
		assertThat(this.requests).isEmpty();
	}

}
