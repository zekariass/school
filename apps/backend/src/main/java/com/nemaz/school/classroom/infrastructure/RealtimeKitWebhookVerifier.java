package com.nemaz.school.classroom.infrastructure;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Pattern;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoProviderException.Kind;
import com.nemaz.school.classroom.domain.WebhookNotice;
import com.nemaz.school.classroom.domain.WebhookNotice.Type;
import com.nemaz.school.classroom.domain.WebhookVerifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * RealtimeKit webhooks: header {@code rtk-signature} = Base64 RSASSA-PKCS1-v1_5 with SHA-256 over the <b>raw</b> body, checked
 * before anything of the body is parsed; header {@code rtk-uuid} is the event id (once per id, enforced by the intake). The provider
 * sends no timestamp, so a replay is stopped by the event id only.
 * <p>
 * The public key: a PEM pinned in configuration ({@code webhook-public-key}) wins; otherwise the key published at the allow-listed
 * {@code webhook-key-url} ({@code data.publicKey}) is fetched lazily, cached in memory and fetched again only when a signature does
 * not verify, at most once every {@code webhook-key-refresh} (a forged notice cannot make us hammer the provider). When no key can
 * be had, the notice is answered 503 so the provider retries.
 */
@Component
public class RealtimeKitWebhookVerifier implements WebhookVerifier {

	static final String SIGNATURE_HEADER = "rtk-signature";

	static final String EVENT_ID_HEADER = "rtk-uuid";

	private static final Logger log = LoggerFactory.getLogger(RealtimeKitWebhookVerifier.class);

	private static final Pattern EVENT_ID = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");

	private static final int MAX_SIGNATURE_LENGTH = 2048;

	private final RealtimeKitProperties props;

	private final Clock clock;

	private final RealtimeKitHttp http;

	private final PublicKey pinned;

	private PublicKey cached;

	private Instant lastFetch;

	@Autowired
	RealtimeKitWebhookVerifier(RealtimeKitProperties props, Clock clock) {
		this.props = props;
		this.clock = clock;
		this.http = new RealtimeKitHttp(props.connectTimeout(), props.requestTimeout());
		this.pinned = props.pinnedKey() ? parsePem(props.webhookPublicKey()) : null;
		if (props.pinnedKey() && this.pinned == null) {
			throw new IllegalStateException("school.classroom.realtimekit.webhook-public-key is not an RSA public key in PEM "
					+ "(-----BEGIN PUBLIC KEY-----)");
		}
	}

	@Override
	public String providerCode() {
		return RealtimeKitVideoRoomProvider.CODE;
	}

	@Override
	public boolean configured() {
		return this.pinned != null || this.props.enabled();
	}

	@Override
	public WebhookNotice verify(Map<String, String> headers, byte[] body) {
		String signature = headers.get(SIGNATURE_HEADER);
		if (signature == null || signature.isBlank()) {
			throw new InvalidWebhookException(InvalidWebhookException.Reason.MISSING_SIGNATURE);
		}
		byte[] signed;
		try {
			signed = (signature.length() <= MAX_SIGNATURE_LENGTH) ? Base64.getDecoder().decode(signature.trim()) : null;
		}
		catch (IllegalArgumentException ex) {
			signed = null;
		}
		if (signed == null || signed.length == 0 || !verified(body, signed)) {
			throw new InvalidWebhookException(InvalidWebhookException.Reason.BAD_SIGNATURE);
		}
		String eventId = headers.get(EVENT_ID_HEADER);
		if (eventId == null || !EVENT_ID.matcher(eventId.trim()).matches()) {
			throw new InvalidWebhookException(InvalidWebhookException.Reason.MISSING_EVENT_ID);
		}
		return normalize(eventId.trim(), body);
	}

	/** True when {@code signature} verifies with the key we hold, or with a freshly fetched one (rate limited). */
	private boolean verified(byte[] body, byte[] signature) {
		if (this.pinned != null) {
			return check(this.pinned, body, signature);
		}
		PublicKey key = currentKey();
		if (key != null && check(key, body, signature)) {
			return true;
		}
		PublicKey fresh = refresh(key == null);
		if (fresh == null) {
			if (key == null) {
				// no key at all: our side cannot decide now; the provider retries a 5xx
				throw new VideoProviderException(Kind.UNAVAILABLE, "realtimekit_key_unavailable");
			}
			return false;
		}
		return check(fresh, body, signature);
	}

	private synchronized PublicKey currentKey() {
		return this.cached;
	}

	/**
	 * Fetches the published key when none is cached, or when the last fetch is older than the refresh interval; returns it when it
	 * differs from the one we had (null otherwise).
	 */
	private synchronized PublicKey refresh(boolean noKey) {
		Instant now = this.clock.instant();
		if (!noKey && this.lastFetch != null && now.isBefore(this.lastFetch.plus(this.props.webhookKeyRefresh()))) {
			return null;
		}
		if (noKey && this.lastFetch != null && now.isBefore(this.lastFetch.plusSeconds(10))) {
			// a failed first fetch is not repeated for every notice of a burst
			return null;
		}
		this.lastFetch = now;
		PublicKey fetched = fetch();
		if (fetched == null || (this.cached != null && this.cached.equals(fetched))) {
			return null;
		}
		boolean rotated = this.cached != null;
		this.cached = fetched;
		log.info("Classroom webhook key of realtimekit {}", rotated ? "rotated" : "loaded");
		return fetched;
	}

	private PublicKey fetch() {
		String problem = RealtimeKitHttp.urlProblem(this.props.webhookKeyUrl(), this.props.allowInsecureUrls());
		if (!problem.isEmpty()) {
			log.error("Classroom webhook key URL refused: {}", problem);
			return null;
		}
		try {
			RealtimeKitHttp.Answer answer = this.http.send("webhook_key", this.http.request(this.props.webhookKeyUrl()).GET().build(),
					true);
			if (!answer.ok() || !answer.json()) {
				log.warn("Classroom webhook key fetch failed: HTTP {}", answer.status());
				return null;
			}
			PublicKey key = parsePem(RtkJson.text(RtkJson.object(RtkJson.parse(answer.body()), "data"), "publicKey"));
			if (key == null) {
				log.warn("Classroom webhook key fetch failed: malformed");
			}
			return key;
		}
		catch (VideoProviderException ex) {
			return null;
		}
	}

	private static boolean check(PublicKey key, byte[] body, byte[] signature) {
		try {
			Signature verifier = Signature.getInstance("SHA256withRSA");
			verifier.initVerify(key);
			verifier.update(body);
			return verifier.verify(signature);
		}
		catch (GeneralSecurityException | RuntimeException ex) {
			return false;
		}
	}

	/** An RSA public key from a PEM SubjectPublicKeyInfo, else {@code null}. */
	static PublicKey parsePem(String pem) {
		if (pem == null || pem.length() > 16_384 || !pem.contains("-----BEGIN PUBLIC KEY-----")) {
			return null;
		}
		String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "")
			.replace("-----END PUBLIC KEY-----", "")
			.replace("\\n", "")
			.replaceAll("\\s", "");
		try {
			PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
			return (key instanceof RSAPublicKey rsa && rsa.getModulus().bitLength() >= 2048) ? key : null;
		}
		catch (GeneralSecurityException | IllegalArgumentException ex) {
			return null;
		}
	}

	/**
	 * The notice as the classroom uses it. Shapes from the provider's documentation: {@code event} ({@code meeting.started},
	 * {@code meeting.ended}, {@code meeting.participantJoined}, {@code meeting.participantLeft}), {@code meeting} ({@code id},
	 * {@code sessionId}, {@code startedAt}, {@code endedAt}), {@code participant} ({@code peerId}, {@code customParticipantId},
	 * {@code joinedAt}, {@code leftAt}). Anything not of the expected shape is left out; a body that is not a JSON object is
	 * malformed.
	 */
	private static WebhookNotice normalize(String eventId, byte[] body) {
		JsonNode root = RtkJson.parse(body);
		if (root == null || !root.isObject()) {
			throw new InvalidWebhookException(InvalidWebhookException.Reason.MALFORMED);
		}
		String event = RtkJson.text(root, "event");
		Type type = switch ((event != null) ? event : "") {
			case "meeting.started" -> Type.MEETING_STARTED;
			case "meeting.ended" -> Type.MEETING_ENDED;
			case "meeting.participantJoined" -> Type.PARTICIPANT_JOINED;
			case "meeting.participantLeft" -> Type.PARTICIPANT_LEFT;
			default -> Type.OTHER;
		};
		JsonNode meeting = RtkJson.object(root, "meeting");
		JsonNode participant = RtkJson.object(root, "participant");
		return new WebhookNotice(eventId, type, RtkJson.matching(meeting, "id", RtkJson.ID),
				RtkJson.matching(meeting, "sessionId", RtkJson.ID),
				RtkJson.matching(participant, "customParticipantId", RtkJson.SEAT_REF),
				RtkJson.matching(participant, "peerId", RtkJson.ID), RtkJson.instant(participant, "joinedAt"),
				RtkJson.instant(participant, "leftAt"), RtkJson.instant(meeting, "startedAt"), RtkJson.instant(meeting, "endedAt"));
	}

	/** Test hook: the key fetch is due again at once. */
	synchronized void forgetLastFetch() {
		this.lastFetch = null;
	}

	@Override
	public String toString() {
		return "RealtimeKitWebhookVerifier[pinned=" + (this.pinned != null) + "]";
	}

}
