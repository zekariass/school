package com.nemaz.school.classroom.application;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.WebhookNotice;
import com.nemaz.school.classroom.domain.WebhookVerifier;
import com.nemaz.school.classroom.domain.WebhookVerifier.InvalidWebhookException;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.system.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The provider's webhook (unauthenticated by design: the provider's signature is the credential). In this order, and nothing is
 * written before step 4:
 * <ol>
 * <li>rate limit per client address (fails closed: the provider retries a 5xx, and the nightly session report fills gaps);</li>
 * <li>the instance must be able to verify the provider's notices (a key pinned, or the adapter configured), else 404;</li>
 * <li>the body is read up to {@code school.classroom.webhook-max-bytes} (more: 413) and its RSA signature is checked over the raw
 * bytes before anything parses it (else 401 {@code classroom.webhook_invalid}, logged as a reason code, never the body or a
 * header); a missing event id or a body that is not a JSON object after a valid signature is 400 (the provider does not retry a
 * 4xx); when no key can be had, 503;</li>
 * <li>{@link ClassroomEventIntake} applies it once per event id in one transaction; a failure there is a 5xx, so the provider
 * retries.</li>
 * </ol>
 */
@Component
public class ClassroomWebhooks {

	private static final Logger log = LoggerFactory.getLogger(ClassroomWebhooks.class);

	private static final int MAX_HEADERS = 64;

	private static final int MAX_HEADER_VALUE = 4096;

	private final WebhookVerifier verifier;

	private final ClassroomEventIntake intake;

	private final RateLimiter limiter;

	private final ClassroomProperties props;

	ClassroomWebhooks(WebhookVerifier verifier, ClassroomEventIntake intake, RateLimiter limiter, ClassroomProperties props) {
		this.verifier = verifier;
		this.intake = intake;
		this.limiter = limiter;
		this.props = props;
	}

	public ClassroomEventIntake.Outcome receive(HttpServletRequest request) {
		String address = ClientRequests.addressBucket(ClientRequests.ip());
		this.limiter.consume("classroom-webhook-ip", address, this.props.webhookPerMinute(), Duration.ofMinutes(1),
				"classroom.webhook_rate_limited", RateLimiter.FailureMode.CLOSED);
		if (!this.verifier.configured()) {
			throw ApiException.notFound("classroom.webhook_unknown");
		}
		byte[] body = readBounded(request, this.props.webhookMaxBytes());
		WebhookNotice notice;
		try {
			notice = this.verifier.verify(headers(request), body);
		}
		catch (InvalidWebhookException ex) {
			log.warn("Classroom webhook refused: provider={} reason={}", this.verifier.providerCode(), ex.reason());
			if (ex.reason() == InvalidWebhookException.Reason.MISSING_EVENT_ID
					|| ex.reason() == InvalidWebhookException.Reason.MALFORMED) {
				throw ApiException.badRequest("classroom.webhook_invalid");
			}
			throw ApiException.unauthorized("classroom.webhook_invalid");
		}
		catch (VideoProviderException ex) {
			log.warn("Classroom webhook not verifiable now: provider={} reason={}", this.verifier.providerCode(), ex.code());
			throw ApiException.serviceUnavailable("classroom.webhook_unavailable", 60);
		}
		return this.intake.apply(this.verifier.providerCode(), notice);
	}

	/** At most {@code max} bytes; a longer body is refused before anything reads it further. */
	static byte[] readBounded(HttpServletRequest request, int max) {
		if (request.getContentLengthLong() > max) {
			throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "classroom.webhook_too_large");
		}
		try (InputStream in = request.getInputStream()) {
			byte[] body = in.readNBytes(max + 1);
			if (body.length > max) {
				throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "classroom.webhook_too_large");
			}
			return body;
		}
		catch (IOException ex) {
			throw ApiException.badRequest("classroom.webhook_invalid");
		}
	}

	/** Lower-case header names, first value each, bounded. */
	private static Map<String, String> headers(HttpServletRequest request) {
		Map<String, String> headers = new LinkedHashMap<>();
		Enumeration<String> names = request.getHeaderNames();
		while (names != null && names.hasMoreElements() && headers.size() < MAX_HEADERS) {
			String name = names.nextElement();
			String value = request.getHeader(name);
			if (value != null && value.length() <= MAX_HEADER_VALUE) {
				headers.putIfAbsent(name.toLowerCase(Locale.ROOT), value);
			}
		}
		return Collections.unmodifiableMap(headers);
	}

}
