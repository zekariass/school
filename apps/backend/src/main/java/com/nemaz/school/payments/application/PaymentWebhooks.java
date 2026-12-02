package com.nemaz.school.payments.application;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.payments.application.PaymentVerifier.Trigger;
import com.nemaz.school.payments.domain.InvalidWebhookException;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.PaymentProvider.WebhookNotice;
import com.nemaz.school.payments.domain.PaymentProvider.WebhookRequest;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import com.nemaz.school.system.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The provider webhook (unauthenticated by design: the provider's signature is the credential). In this order, and nothing is
 * written before step 4:
 * <ol>
 * <li>rate limit per provider and client address (fails closed: a provider retries, and the poller asks about every open
 * payment anyway);</li>
 * <li>the provider must have an adapter on this instance (else 404);</li>
 * <li>the body is read up to {@code school.payments.webhook-max-bytes} (more: 413) and the adapter verifies the signature
 * (constant time) and freshness (else 401 {@code payment.webhook_invalid}, logged as a reason code, never the body or a
 * header);</li>
 * <li>the event is recorded once per (provider, event id); an event already PROCESSED or IGNORED is a replay and is answered
 * 200 with no further effect;</li>
 * <li>the payment it names is checked with the provider by the server ({@link PaymentVerifier}): the webhook's own status or
 * amount is never read. A provider outage leaves the event FAILED and answers 503, so the provider retries and the retry is
 * processed.</li>
 * </ol>
 */
@Component
public class PaymentWebhooks {

	private static final Logger log = LoggerFactory.getLogger(PaymentWebhooks.class);

	private static final Pattern PROVIDER_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	private static final int MAX_HEADERS = 64;

	private static final int MAX_HEADER_VALUE = 1024;

	private static final int MAX_QUERY_LENGTH = 2048;

	private static final int MAX_QUERY_PARAMETERS = 16;

	/** What happened to a webhook (for the caller's answer and the tests). */
	public enum Outcome {

		PROCESSED, REPLAYED, IGNORED

	}

	private final PaymentProviders providers;

	private final PaymentStore store;

	private final PaymentVerifier verifier;

	private final RateLimiter limiter;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final JsonMapper json;

	private final Clock clock;

	private final PaymentProperties props;

	PaymentWebhooks(PaymentProviders providers, PaymentStore store, PaymentVerifier verifier, RateLimiter limiter, JdbcClient jdbc,
			TransactionTemplate tx, JsonMapper json, Clock clock, PaymentProperties props) {
		this.providers = providers;
		this.store = store;
		this.verifier = verifier;
		this.limiter = limiter;
		this.jdbc = jdbc;
		this.tx = tx;
		this.json = json;
		this.clock = clock;
		this.props = props;
	}

	public Outcome receive(String providerCode, HttpServletRequest request) {
		String code = (providerCode != null) ? providerCode.toUpperCase(Locale.ROOT) : "";
		PaymentProvider adapter = PROVIDER_CODE.matcher(code).matches() ? this.providers.adapter(code).orElse(null) : null;
		// one bucket per real provider and address; every unknown path shares one, so varying the path buys nothing
		String address = ClientRequests.addressBucket(ClientRequests.ip());
		this.limiter.consume("payment-webhook-ip", ((adapter != null) ? adapter.code() : "?") + "|" + address,
				this.props.webhookPerMinute(), Duration.ofMinutes(1), "payment.webhook_rate_limited", RateLimiter.FailureMode.CLOSED);
		if (adapter == null) {
			throw ApiException.notFound("payment.webhook_provider_unknown");
		}
		byte[] body = readBounded(request, this.props.webhookMaxBytes());
		WebhookNotice notice;
		try {
			notice = adapter.verifyWebhook(new WebhookRequest(headers(request), query(request), body, this.clock.instant()));
		}
		catch (InvalidWebhookException ex) {
			log.warn("Payment webhook refused: provider={} reason={}", adapter.code(), ex.reason());
			throw ApiException.unauthorized("payment.webhook_invalid");
		}
		if (notice == null || blank(notice.eventId()) || notice.eventId().length() > 200 || blank(notice.merchantReference())) {
			log.warn("Payment webhook refused: provider={} reason={}", adapter.code(), InvalidWebhookException.Reason.MALFORMED);
			throw ApiException.unauthorized("payment.webhook_invalid");
		}
		return process(adapter.code(), notice);
	}

	private Outcome process(String providerCode, WebhookNotice notice) {
		Instant now = this.clock.instant();
		Optional<UUID> paymentId = this.store.findIdByMerchantReference(providerCode, notice.merchantReference());
		ObjectNode payload = this.json.createObjectNode();
		payload.put("merchantReference", PaymentStore.truncate(notice.merchantReference(), 200));
		if (notice.providerReference() != null) {
			payload.put("providerReference", PaymentStore.truncate(notice.providerReference(), 200));
		}
		EventRow event = this.tx.execute((status) -> {
			this.jdbc.sql("""
					insert into payment_webhook_events (provider_code, provider_event_id, payment_id, payload, received_at)
					values (:provider, :event, :payment, cast(:payload as jsonb), :now)
					on conflict (provider_code, provider_event_id) do nothing""")
				.param("provider", providerCode)
				.param("event", notice.eventId())
				.param("payment", paymentId.orElse(null))
				.param("payload", payload.toString())
				.param("now", Timestamp.from(now))
				.update();
			return this.jdbc.sql("""
					select id, status, payment_id from payment_webhook_events
					where provider_code = :provider and provider_event_id = :event""")
				.param("provider", providerCode)
				.param("event", notice.eventId())
				.query((rs, i) -> new EventRow(rs.getObject("id", UUID.class), rs.getString("status"),
						rs.getObject("payment_id", UUID.class)))
				.single();
		});
		if ("PROCESSED".equals(event.status()) || "IGNORED".equals(event.status())) {
			return Outcome.REPLAYED;
		}
		if (event.paymentId() == null) {
			// a correctly signed notice about a payment this platform never opened (another environment, or a probe): kept, ignored
			finish(event.id(), "IGNORED", "UNKNOWN_PAYMENT", null);
			return Outcome.IGNORED;
		}
		PaymentVerifier.Result result;
		try {
			result = this.verifier.verify(event.paymentId(), Trigger.WEBHOOK);
		}
		catch (ProviderUnavailableException ex) {
			finish(event.id(), "FAILED", "PROVIDER_UNAVAILABLE", null);
			throw ApiException.serviceUnavailable("payment.provider_unavailable", 60);
		}
		// a SUCCEEDED payment's amount is what the provider's status query confirmed (PaymentMatch requires equality)
		finish(event.id(), "PROCESSED", null, result.payment().status().settled() ? result.payment().amountMinor() : null);
		return Outcome.PROCESSED;
	}

	private void finish(UUID eventId, String status, String failureCode, Long verifiedAmount) {
		this.jdbc.sql("""
				update payment_webhook_events
				set status = case when status in ('PROCESSED', 'IGNORED') then status else :status end,
				    failure_code = case when status in ('PROCESSED', 'IGNORED') then failure_code else :failure end,
				    verified_amount_minor = coalesce(verified_amount_minor, :verified),
				    attempts = attempts + 1, processed_at = :now
				where id = :id""")
			.param("id", eventId)
			.param("status", status)
			.param("failure", failureCode)
			.param("verified", verifiedAmount)
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
	}

	private record EventRow(UUID id, String status, UUID paymentId) {
	}

	/** At most {@code max} bytes; a longer body is refused before anything else reads it. */
	static byte[] readBounded(HttpServletRequest request, int max) {
		long declared = request.getContentLengthLong();
		if (declared > max) {
			throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "payment.webhook_too_large");
		}
		try (InputStream in = request.getInputStream()) {
			byte[] body = in.readNBytes(max + 1);
			if (body.length > max) {
				throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "payment.webhook_too_large");
			}
			return body;
		}
		catch (IOException ex) {
			throw ApiException.badRequest("payment.webhook_invalid");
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

	/**
	 * The query parameters of the URL, first value of each, bounded (M22b: a provider that signs nothing is authenticated by a
	 * per-payment token in the notification URL we gave it). Parsed from the raw query string only, never through
	 * {@code getParameter}, which would read a form-encoded body before the adapter has checked it.
	 */
	static Map<String, String> query(HttpServletRequest request) {
		String raw = request.getQueryString();
		if (raw == null || raw.isEmpty() || raw.length() > MAX_QUERY_LENGTH) {
			return Map.of();
		}
		Map<String, String> query = new LinkedHashMap<>();
		for (String pair : raw.split("&", MAX_QUERY_PARAMETERS + 1)) {
			if (query.size() >= MAX_QUERY_PARAMETERS) {
				break;
			}
			int equals = pair.indexOf('=');
			try {
				String name = URLDecoder.decode((equals >= 0) ? pair.substring(0, equals) : pair, StandardCharsets.UTF_8);
				String value = (equals >= 0) ? URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8) : "";
				if (!name.isEmpty()) {
					query.putIfAbsent(name, value);
				}
			}
			catch (IllegalArgumentException ex) {
				// a malformed escape: the parameter is left out (the adapter then refuses a missing token)
			}
		}
		return Collections.unmodifiableMap(query);
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

}
