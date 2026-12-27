package com.nemaz.school.system.email;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.system.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The ZeptoMail webhook (hard bounces and spam complaints). Public by design: the provider's HMAC signature is the credential.
 * In this order, and nothing is written before step 4:
 * <ol>
 * <li>a rate limit per client address (fails closed);</li>
 * <li>no {@code school.mail.zeptomail.webhook-key}: 404;</li>
 * <li>the body is read up to {@code webhook-max-bytes} (more: 413), as bytes, never bound or logged;</li>
 * <li>{@code producer-signature: ts=<ms>;s=<url-encoded base64>;s-algorithm=HmacSHA256}: the algorithm must be exactly
 * {@code HmacSHA256} (never taken from the header into {@code Mac.getInstance}), {@code ts} within
 * {@code webhook-tolerance} of now (past or future), and {@code s} must equal the HMAC-SHA256 of the raw body under the Mail
 * Agent's Authentication Key, compared in constant time; otherwise 401 {@code email.webhook_invalid}. A request with no signature
 * header at all (the console's URL check when a webhook is added) is answered 200 and ignored: it changes nothing;</li>
 * <li>{@code hardbounce} and {@code feedbackloop} events put each recipient on the undeliverable list (idempotent: a replay only
 * counts); every other event is ignored. The answer is 200 for any signed notice, so the provider does not retry what we ignore.</li>
 * </ol>
 * Nothing but counts is logged (never an address, the body or the signature).
 */
@Component
class ZeptoMailWebhooks {

	private static final Logger log = LoggerFactory.getLogger(ZeptoMailWebhooks.class);

	static final String SIGNATURE_HEADER = "producer-signature";

	private final EmailProperties props;

	private final EmailSuppressions suppressions;

	private final RateLimiter limiter;

	private final JsonMapper json;

	private final Clock clock;

	ZeptoMailWebhooks(EmailProperties props, EmailSuppressions suppressions, RateLimiter limiter, JsonMapper json, Clock clock) {
		this.props = props;
		this.suppressions = suppressions;
		this.limiter = limiter;
		this.json = json;
		this.clock = clock;
	}

	/** What a notice came to. */
	enum Outcome {

		/** Signed and understood: addresses were recorded. */
		RECORDED,
		/** Signed, but an event we do not act on (a soft bounce, a delivery...). */
		IGNORED,
		/** No signature header: ignored (the console's URL check). */
		UNSIGNED

	}

	Outcome receive(HttpServletRequest request) {
		String address = ClientRequests.addressBucket(ClientRequests.ip());
		this.limiter.consume("email-webhook-ip", address, this.props.zeptomail().webhookPerMinute(), Duration.ofMinutes(1),
				"email.webhook_rate_limited", RateLimiter.FailureMode.CLOSED);
		String key = this.props.zeptomail().webhookKey();
		if (key.isBlank()) {
			throw ApiException.notFound("email.webhook_unknown");
		}
		byte[] body = readBounded(request, this.props.zeptomail().webhookMaxBytes());
		String header = request.getHeader(SIGNATURE_HEADER);
		if (header == null || header.isBlank()) {
			return Outcome.UNSIGNED;
		}
		if (!validSignature(header, body, key)) {
			log.warn("E-mail webhook refused: signature not valid");
			throw ApiException.unauthorized("email.webhook_invalid");
		}
		return apply(body);
	}

	boolean validSignature(String header, byte[] body, String key) {
		String ts = null;
		String signature = null;
		String algorithm = null;
		for (String part : header.split(";")) {
			int eq = part.indexOf('=');
			if (eq <= 0) {
				continue;
			}
			String name = part.substring(0, eq).trim();
			String value = part.substring(eq + 1);
			switch (name) {
				case "ts" -> ts = value.trim();
				case "s" -> signature = value;
				case "s-algorithm" -> algorithm = value.trim();
				default -> {
				}
			}
		}
		if (ts == null || signature == null || !"HmacSHA256".equals(algorithm)) {
			return false;
		}
		long millis;
		try {
			millis = Long.parseLong(ts);
		}
		catch (NumberFormatException ex) {
			return false;
		}
		long skew = Math.abs(this.clock.millis() - millis);
		if (skew > this.props.zeptomail().webhookTolerance().toMillis()) {
			return false;
		}
		byte[] given;
		try {
			given = Base64.getDecoder().decode(URLDecoder.decode(signature, StandardCharsets.UTF_8));
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return MessageDigest.isEqual(mac.doFinal(body), given);
		}
		catch (GeneralSecurityException ex) {
			return false;
		}
	}

	private Outcome apply(byte[] body) {
		JsonNode root;
		try {
			root = this.json.readTree(body);
		}
		catch (RuntimeException ex) {
			return Outcome.IGNORED;
		}
		EmailSuppressions.Reason reason = reasonOf(root);
		if (reason == null) {
			return Outcome.IGNORED;
		}
		List<String> addresses = new ArrayList<>();
		JsonNode recipients = root.path("event_message").path("email_info").path("to").path("email_address");
		if (recipients.isArray()) {
			for (JsonNode recipient : recipients) {
				JsonNode value = recipient.get("address");
				if (value != null && value.isString()) {
					addresses.add(value.asString());
				}
			}
		}
		addresses.forEach((a) -> this.suppressions.record(a, reason, EmailSuppressions.Source.WEBHOOK));
		log.info("E-mail webhook: {} address(es) marked undeliverable ({})", addresses.size(), reason);
		return Outcome.RECORDED;
	}

	/** {@code event_name} (a string or a list) or {@code event_data.object}: hard bounce and feedback loop only. */
	private static EmailSuppressions.Reason reasonOf(JsonNode root) {
		StringBuilder names = new StringBuilder();
		JsonNode event = root.path("event_name");
		if (event.isArray()) {
			event.forEach((e) -> names.append(e.asString()).append(' '));
		}
		else if (event.isString()) {
			names.append(event.asString());
		}
		JsonNode object = root.path("event_message").path("event_data").path("object");
		if (object.isString()) {
			names.append(' ').append(object.asString());
		}
		String normalized = names.toString().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
		if (normalized.contains("hardbounce")) {
			return EmailSuppressions.Reason.HARD_BOUNCE;
		}
		if (normalized.contains("feedbackloop") || normalized.contains("spamcomplaint")) {
			return EmailSuppressions.Reason.COMPLAINT;
		}
		return null;
	}

	private static byte[] readBounded(HttpServletRequest request, int max) {
		if (request.getContentLengthLong() > max) {
			throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "email.webhook_too_large");
		}
		try (InputStream in = request.getInputStream()) {
			byte[] body = in.readNBytes(max + 1);
			if (body.length > max) {
				throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "email.webhook_too_large");
			}
			return body;
		}
		catch (IOException ex) {
			throw ApiException.badRequest("email.webhook_invalid");
		}
	}

}
