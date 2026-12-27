package com.nemaz.school.notifications.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.nemaz.school.notifications.domain.PushSender;
import com.nemaz.school.notifications.domain.WebPushEndpoints;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends to browsers with Web Push (RFC 8030): one {@code POST} per subscription to its endpoint, the payload encrypted
 * with {@code aes128gcm} (RFC 8291) and the request signed with VAPID (RFC 8292). The payload is what the phone push
 * shows: the generic title and body and the relative app path, plus the notification id the page opens it by; never
 * message text, a child's name or any other id. {@code 201} is SENT (the push service accepted it; browsers send no
 * receipts), {@code 404}/{@code 410} mean the subscription is gone, anything else is a retryable failure. The endpoint is
 * checked against the allowed push service hosts again here, redirects are never followed, and nothing about an endpoint
 * or key is logged.
 */
public class WebPushSender implements PushSender {

	private static final Logger log = LoggerFactory.getLogger(WebPushSender.class);

	private static final Base64.Decoder B64 = Base64.getUrlDecoder();

	private final HttpClient client;

	private final JsonMapper json;

	private final Vapid vapid;

	private final PushProperties.WebPush props;

	private final Clock clock;

	private final Function<String, String> hostPolicy;

	public WebPushSender(PushProperties.WebPush props, JsonMapper json, Clock clock) {
		this(props, json, clock, (endpoint) -> WebPushEndpoints.host(endpoint, props.allowedHosts()));
	}

	/** With the endpoint policy given: it returns the endpoint's host when it may be called, else null (tests). */
	public WebPushSender(PushProperties.WebPush props, JsonMapper json, Clock clock, Function<String, String> hostPolicy) {
		this.hostPolicy = hostPolicy;
		this.props = props;
		this.json = json;
		this.clock = clock;
		this.vapid = new Vapid(props.vapidPublicKey(), props.vapidPrivateKey(), props.subject());
		this.client = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NEVER)
			.connectTimeout(props.timeout())
			.build();
	}

	@Override
	public boolean supports(String provider) {
		return "WEBPUSH".equals(provider);
	}

	@Override
	public List<PushResult> send(List<PushMessage> messages) {
		List<PushResult> results = new ArrayList<>(messages.size());
		for (PushMessage message : messages) {
			results.add(sendOne(message));
		}
		return results;
	}

	private PushResult sendOne(PushMessage m) {
		String host = this.hostPolicy.apply(m.token());
		if (host == null) {
			// not a push service we are willing to call (a subscription that predates a changed allow-list): it is dead
			return PushResult.deviceNotRegistered();
		}
		if (m.webKeys() == null) {
			return PushResult.failed("webpush_keys_missing");
		}
		byte[] body;
		try {
			body = WebPushCrypto.encrypt(payload(m), B64.decode(m.webKeys().p256dh()), B64.decode(m.webKeys().auth()));
		}
		catch (IllegalArgumentException ex) {
			// keys that are not a valid P-256 point or secret can never work
			return PushResult.deviceNotRegistered();
		}
		try {
			URI uri = URI.create(m.token());
			HttpRequest request = HttpRequest.newBuilder(uri)
				.timeout(this.props.timeout())
				.header("Authorization", this.vapid.authorization("https://" + host, this.clock.instant()))
				.header("Content-Encoding", "aes128gcm")
				.header("Content-Type", "application/octet-stream")
				.header("TTL", Long.toString(this.props.ttl().toSeconds()))
				.header("Urgency", m.urgent() ? "high" : "normal")
				.POST(HttpRequest.BodyPublishers.ofByteArray(body))
				.build();
			HttpResponse<Void> response = this.client.send(request, HttpResponse.BodyHandlers.discarding());
			int status = response.statusCode();
			if (status >= 200 && status < 300) {
				return PushResult.sent("webpush");
			}
			if (status == 404 || status == 410) {
				return PushResult.deviceNotRegistered();
			}
			log.warn("Web push service answered {}", status);
			return PushResult.failed("webpush_http_" + status);
		}
		catch (IOException ex) {
			log.warn("Web push request failed: {}", ex.getClass().getSimpleName());
			return PushResult.failed("webpush_io: " + ex.getClass().getSimpleName());
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return PushResult.failed("webpush_interrupted");
		}
		catch (RuntimeException ex) {
			log.warn("Web push request could not be made: {}", ex.getClass().getSimpleName());
			return PushResult.failed("webpush_error: " + ex.getClass().getSimpleName());
		}
	}

	/** The JSON the service worker shows: title, body, relative path and notification id, nothing else. */
	byte[] payload(PushMessage m) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("title", m.title());
		if (m.body() != null) {
			payload.put("body", m.body());
		}
		Object path = m.data().get("path");
		if (path instanceof String p && p.startsWith("/") && !p.startsWith("//")) {
			payload.put("path", p);
		}
		Object id = m.data().get("notificationId");
		if (id instanceof String s) {
			payload.put("notificationId", s);
		}
		payload.put("urgent", m.urgent());
		byte[] bytes = this.json.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
		if (bytes.length > WebPushCrypto.MAX_PLAINTEXT) {
			payload.remove("body");
			bytes = this.json.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
		}
		return bytes;
	}

}
