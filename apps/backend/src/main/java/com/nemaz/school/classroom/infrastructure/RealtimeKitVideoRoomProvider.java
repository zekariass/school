package com.nemaz.school.classroom.infrastructure;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoProviderException.Kind;
import com.nemaz.school.classroom.domain.VideoRoomProvider;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The Cloudflare RealtimeKit adapter (M45). Only the calls and fields of the provider's documentation as read on 10 December 2026
 * (base {@code .../accounts/{account}/realtime/kit/{app}/}, bearer API token):
 * <ul>
 * <li>create a meeting: {@code POST meetings} with an opaque {@code title} and {@code record_on_start: false} (never true; the
 * other fields of the request are not confirmed and not sent);</li>
 * <li>add a participant: {@code POST meetings/{id}/participants} with {@code custom_participant_id} (our random seat reference),
 * {@code preset_name}, {@code name} (a first name or the tutor's display name), no picture, and {@code token.not_before} /
 * {@code token.expires_on} (RFC 3339);</li>
 * <li>revoke a token: {@code DELETE meetings/{id}/participants/{p}/token} with {@code {token}};</li>
 * <li>end the live session: {@code POST meetings/{id}/active-session/kick-all}; disable: {@code PATCH meetings/{id}}
 * {@code {"status":"INACTIVE"}};</li>
 * <li>session report: {@code GET sessions/{session}/participants/{participant}}.</li>
 * </ul>
 * Every call goes through {@link RealtimeKitHttp} (timeouts, allow-listed hosts, no redirects, no repeated writes, bounded
 * answers); the API token is read by NAME at call time and never logged; answers are mapped field by field and anything else is
 * "malformed"; ids from the provider are checked against a strict pattern before they are stored or put in a path.
 */
@Component
@ConditionalOnBooleanProperty("school.classroom.realtimekit.enabled")
public class RealtimeKitVideoRoomProvider implements VideoRoomProvider {

	public static final String CODE = "REALTIMEKIT";

	private static final Pattern PRESET = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

	private final RealtimeKitProperties props;

	private final Function<String, Optional<String>> secrets;

	private final RealtimeKitHttp http;

	private final String root;

	@Autowired
	RealtimeKitVideoRoomProvider(RealtimeKitProperties props, Environment env) {
		this(props, (name) -> Optional.ofNullable(env.getProperty(name)).filter((v) -> !v.isBlank()));
	}

	/** For the adapter tests: the token comes from {@code secrets} (a map), never the environment. */
	RealtimeKitVideoRoomProvider(RealtimeKitProperties props, Function<String, Optional<String>> secrets) {
		this.props = props;
		this.secrets = secrets;
		StringBuilder missing = new StringBuilder();
		if (props.accountId() == null || !RealtimeKitProperties.ID.matcher(props.accountId()).matches()) {
			missing.append(" SCHOOL_CLASSROOM_REALTIMEKIT_ACCOUNT_ID");
		}
		if (props.appId() == null || !RealtimeKitProperties.ID.matcher(props.appId()).matches()) {
			missing.append(" SCHOOL_CLASSROOM_REALTIMEKIT_APP_ID");
		}
		if (props.apiTokenRef() == null || !RealtimeKitProperties.TOKEN_REF.matcher(props.apiTokenRef()).matches()) {
			missing.append(" SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF");
		}
		String url = RealtimeKitHttp.urlProblem(props.baseUrl(), props.allowInsecureUrls());
		if (!url.isEmpty()) {
			missing.append(" SCHOOL_CLASSROOM_REALTIMEKIT_BASE_URL(").append(url).append(')');
		}
		if (!missing.isEmpty()) {
			throw new IllegalStateException("The RealtimeKit adapter is switched on but not configured; fix:" + missing);
		}
		this.http = new RealtimeKitHttp(props.connectTimeout(), props.requestTimeout());
		this.root = props.baseUrl().toString().replaceAll("/+$", "") + "/accounts/" + props.accountId() + "/realtime/kit/"
				+ props.appId() + "/";
	}

	@Override
	public String code() {
		return CODE;
	}

	@Override
	public CreatedRoom createRoom(RoomSpec spec) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("title", spec.title());
		// never record: the platform never starts a recording (D56)
		body.put("record_on_start", false);
		RealtimeKitHttp.Answer answer = this.http.send("create_meeting",
				json(request("meetings"), "POST", RtkJson.write(body)), false);
		JsonNode data = data("create_meeting", answer);
		String id = RtkJson.matching(data, "id", RtkJson.ID);
		if (id == null) {
			throw RealtimeKitHttp.unavailable("create_meeting", "realtimekit_malformed");
		}
		return new CreatedRoom(id);
	}

	@Override
	public IssuedParticipant addParticipant(String meetingId, ParticipantSpec spec) {
		requireId(meetingId);
		if (spec.customParticipantId() == null || !RtkJson.SEAT_REF.matcher(spec.customParticipantId()).matches()
				|| spec.presetName() == null || !PRESET.matcher(spec.presetName()).matches() || spec.name() == null
				|| spec.name().isBlank() || spec.notBefore() == null || spec.expiresOn() == null) {
			throw new VideoProviderException(Kind.NOT_CONFIGURED, "realtimekit_request_invalid");
		}
		Map<String, Object> token = new LinkedHashMap<>();
		token.put("not_before", rfc3339(spec.notBefore()));
		token.put("expires_on", rfc3339(spec.expiresOn()));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("custom_participant_id", spec.customParticipantId());
		body.put("preset_name", spec.presetName());
		body.put("name", spec.name());
		body.put("token", token);
		RealtimeKitHttp.Answer answer = this.http.send("add_participant",
				json(request("meetings/" + meetingId + "/participants"), "POST", RtkJson.write(body)), false);
		JsonNode data = data("add_participant", answer);
		String id = RtkJson.matching(data, "id", RtkJson.ID);
		String issued = RtkJson.text(data, "token");
		if (id == null || issued == null || issued.length() > RtkJson.MAX_TOKEN_LENGTH || !RtkJson.TOKEN.matcher(issued).matches()) {
			throw RealtimeKitHttp.unavailable("add_participant", "realtimekit_malformed");
		}
		Instant expires = RtkJson.instant(data, "expires_on");
		return new IssuedParticipant(id, issued, (expires != null) ? expires : spec.expiresOn());
	}

	@Override
	public void revokeToken(String meetingId, String participantId, String token) {
		requireId(meetingId);
		requireId(participantId);
		RealtimeKitHttp.Answer answer = this.http.send("revoke_token", json(request("meetings/" + meetingId + "/participants/"
				+ participantId + "/token"), "DELETE", RtkJson.write(Map.of("token", token))), false);
		done("revoke_token", answer);
	}

	@Override
	public void endSession(String meetingId) {
		requireId(meetingId);
		HttpRequest request = request("meetings/" + meetingId + "/active-session/kick-all")
			.POST(HttpRequest.BodyPublishers.noBody())
			.build();
		done("kick_all", this.http.send("kick_all", request, false));
	}

	@Override
	public void disable(String meetingId) {
		requireId(meetingId);
		done("disable_meeting", this.http.send("disable_meeting",
				json(request("meetings/" + meetingId), "PATCH", RtkJson.write(Map.of("status", "INACTIVE"))), false));
	}

	@Override
	public Optional<ParticipantReport> sessionParticipant(String sessionId, String participantId) {
		requireId(sessionId);
		requireId(participantId);
		RealtimeKitHttp.Answer answer = this.http.send("session_participant",
				request("sessions/" + sessionId + "/participants/" + participantId).GET().build(), true);
		if (answer.status() == 404) {
			return Optional.empty();
		}
		JsonNode participant = RtkJson.object(data("session_participant", answer), "participant");
		Instant joined = RtkJson.instant(participant, "joined_at");
		if (participant == null || joined == null) {
			throw RealtimeKitHttp.unavailable("session_participant", "realtimekit_malformed");
		}
		Instant left = RtkJson.instant(participant, "left_at");
		if (left != null && left.isBefore(joined)) {
			throw RealtimeKitHttp.unavailable("session_participant", "realtimekit_malformed");
		}
		return Optional.of(new ParticipantReport(RtkJson.matching(participant, "custom_participant_id", RtkJson.SEAT_REF), joined,
				left, RtkJson.number(participant, "duration")));
	}

	// -------------------------------------------------------------------------------------------------------------- helpers

	private HttpRequest.Builder request(String path) {
		String token = this.secrets.apply(this.props.apiTokenRef())
			.orElseThrow(() -> new VideoProviderException(Kind.NOT_CONFIGURED, "realtimekit_token_missing"));
		return this.http.request(URI.create(this.root + path)).header("Authorization", "Bearer " + token);
	}

	private static HttpRequest json(HttpRequest.Builder builder, String method, byte[] body) {
		return builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofByteArray(body)).build();
	}

	/** The {@code data} object of a 2xx JSON answer with {@code success: true}; anything else is a failure with a code. */
	private static JsonNode data(String operation, RealtimeKitHttp.Answer answer) {
		if (!answer.ok()) {
			throw RealtimeKitHttp.rejected(operation, answer.status());
		}
		if (!answer.json()) {
			throw RealtimeKitHttp.unavailable(operation, "realtimekit_bad_content_type");
		}
		JsonNode root = RtkJson.parse(answer.body());
		JsonNode success = (root != null && root.isObject()) ? root.get("success") : null;
		JsonNode data = RtkJson.object(root, "data");
		if (success == null || !success.isBoolean() || !success.asBoolean() || data == null) {
			throw RealtimeKitHttp.unavailable(operation, "realtimekit_malformed");
		}
		return data;
	}

	/** A write that needs no answer: 2xx, or 404 (already gone: nothing left to end, disable or revoke). */
	private static void done(String operation, RealtimeKitHttp.Answer answer) {
		if (!answer.ok() && answer.status() != 404) {
			throw RealtimeKitHttp.rejected(operation, answer.status());
		}
	}

	private static void requireId(String id) {
		if (id == null || !RtkJson.ID.matcher(id).matches()) {
			throw new VideoProviderException(Kind.NOT_CONFIGURED, "realtimekit_request_invalid");
		}
	}

	private static String rfc3339(Instant instant) {
		return instant.truncatedTo(ChronoUnit.SECONDS).toString();
	}

	@Override
	public String toString() {
		return "RealtimeKitVideoRoomProvider[redacted]";
	}

}
