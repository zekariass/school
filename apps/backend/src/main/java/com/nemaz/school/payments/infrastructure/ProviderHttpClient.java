package com.nemaz.school.payments.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.nemaz.school.payments.domain.ProviderUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one HTTP client of a provider adapter (M22b). Every call to a provider goes through it, so the rules hold for every
 * adapter:
 * <ul>
 * <li><b>Bounded:</b> a connect timeout and a per-request timeout; an answer is read up to {@link #MAX_ANSWER_BYTES} and a
 * longer one is refused; TLS is the JDK's default (certificates and host names verified; nothing here weakens it).</li>
 * <li><b>No redirects</b> are followed (a provider that answers 3xx is unavailable): the credential header is never carried to
 * another host.</li>
 * <li><b>One retry, for a network error of a GET only</b> (a status query, which is idempotent). A POST is never repeated: a
 * create that may have reached the provider is answered "unavailable" and the payment stays INITIATED, so no second checkout
 * can exist for one merchant reference.</li>
 * <li><b>A circuit breaker</b>: after {@code failureThreshold} failures in a row (network errors, timeouts, 5xx, 429) the
 * provider is not called for {@code openFor}; then one trial call decides. While open, calls fail at once with
 * {@code <code>_circuit_open}.</li>
 * <li><b>The provider's rate limit</b>: at most {@code maxCallsPerMinute} calls per minute from this instance; a 429 opens the
 * circuit for its {@code Retry-After} (bounded).</li>
 * <li><b>Nothing of a body is logged</b>, request or answer: log lines carry the provider code, the operation, the HTTP status
 * and a failure class. Exceptions are {@link ProviderUnavailableException} with a fixed code.</li>
 * </ul>
 * Path segments that carry a reference are validated by the adapters against a strict token pattern before they reach a URL.
 */
public final class ProviderHttpClient {

	/** The largest answer read from a provider (their answers are a few hundred bytes). */
	public static final int MAX_ANSWER_BYTES = 64 * 1024;

	/** The longest a 429 opens the circuit for, whatever {@code Retry-After} says. */
	static final Duration MAX_RETRY_AFTER = Duration.ofMinutes(5);

	private static final Logger log = LoggerFactory.getLogger(ProviderHttpClient.class);

	private static final Pattern DIGITS = Pattern.compile("^\\d{1,6}$");

	private final String code;

	private final URI baseUrl;

	private final Duration requestTimeout;

	private final int maxCallsPerMinute;

	private final int failureThreshold;

	private final Duration openFor;

	private final Clock clock;

	private final HttpClient http;

	private final Deque<Instant> recentCalls = new ArrayDeque<>();

	private int consecutiveFailures;

	private Instant openUntil;

	private boolean trialInFlight;

	/**
	 * @param code the provider code, lower case in failure codes ({@code chapa_timeout})
	 * @param baseUrl the provider's API root (https in deployed profiles, checked by {@code DeploymentConfigValidator})
	 */
	public ProviderHttpClient(String code, URI baseUrl, Duration connectTimeout, Duration requestTimeout, int maxCallsPerMinute,
			int failureThreshold, Duration openFor, Clock clock) {
		if (baseUrl == null || baseUrl.getHost() == null
				|| !("https".equals(baseUrl.getScheme()) || "http".equals(baseUrl.getScheme()))) {
			throw new IllegalStateException("The base URL of payment provider " + code + " must be an absolute http(s) URL");
		}
		this.code = code.toLowerCase(Locale.ROOT);
		this.baseUrl = baseUrl;
		this.requestTimeout = requestTimeout;
		this.maxCallsPerMinute = Math.max(1, maxCallsPerMinute);
		this.failureThreshold = Math.max(1, failureThreshold);
		this.openFor = openFor;
		this.clock = clock;
		this.http = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)
			.followRedirects(HttpClient.Redirect.NEVER)
			.version(HttpClient.Version.HTTP_1_1)
			.build();
	}

	/** A provider's answer: the HTTP status and the body (bounded). Never logged. */
	public record Answer(int status, byte[] body) {

		public boolean ok() {
			return this.status >= 200 && this.status < 300;
		}

		@Override
		public String toString() {
			return "Answer[" + this.status + ", redacted]";
		}

	}

	/**
	 * GET {@code path} (relative to the base URL, already validated) with the given headers. 4xx answers are returned (the
	 * adapter maps them: a provider's "not found" is an answer); 3xx, 5xx, 429, timeouts and network errors are
	 * {@link ProviderUnavailableException}. A network error or timeout is tried once more.
	 */
	public Answer get(String operation, String path, Map<String, String> headers) {
		HttpRequest.Builder request = request(path, headers).GET();
		try {
			return send(operation, request.build());
		}
		catch (Retryable ex) {
			log.info("Payment provider {} {}: {}; trying once more", this.code, operation, ex.failure);
			try {
				return send(operation, request.build());
			}
			catch (Retryable again) {
				throw unavailable(operation, again.failure);
			}
		}
	}

	/** POST a JSON body; never repeated (see the class comment). */
	public Answer postJson(String operation, String path, Map<String, String> headers, byte[] json) {
		HttpRequest request = request(path, headers).header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofByteArray(json))
			.build();
		try {
			return send(operation, request);
		}
		catch (Retryable ex) {
			throw unavailable(operation, ex.failure);
		}
	}

	private HttpRequest.Builder request(String path, Map<String, String> headers) {
		String base = this.baseUrl.toString().replaceAll("/+$", "");
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
			.timeout(this.requestTimeout)
			.header("Accept", "application/json");
		headers.forEach(builder::header);
		return builder;
	}

	private Answer send(String operation, HttpRequest request) {
		admit(operation);
		HttpResponse<InputStream> response;
		byte[] body;
		try {
			response = this.http.send(request, HttpResponse.BodyHandlers.ofInputStream());
			try (InputStream in = response.body()) {
				body = in.readNBytes(MAX_ANSWER_BYTES + 1);
			}
		}
		catch (HttpTimeoutException ex) {
			failed();
			throw new Retryable("timeout");
		}
		catch (IOException ex) {
			failed();
			throw new Retryable("network");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			failed();
			throw unavailable(operation, "interrupted");
		}
		int status = response.statusCode();
		if (status == 429) {
			openForRetryAfter(response.headers().firstValue("Retry-After").orElse(null));
			throw unavailable(operation, "rate_limited");
		}
		if (status >= 500) {
			failed();
			throw unavailable(operation, "http_" + status);
		}
		if (status >= 300 && status < 400) {
			// never followed: the credential must not travel to another host
			failed();
			throw unavailable(operation, "redirect");
		}
		if (body.length > MAX_ANSWER_BYTES) {
			failed();
			throw unavailable(operation, "answer_too_large");
		}
		succeeded();
		return new Answer(status, body);
	}

	private ProviderUnavailableException unavailable(String operation, String failure) {
		log.warn("Payment provider {} {} failed: {}", this.code, operation, failure);
		return new ProviderUnavailableException(this.code + "_" + failure);
	}

	// ------------------------------------------------------------------------------------- circuit breaker and rate limit

	private synchronized void admit(String operation) {
		Instant now = this.clock.instant();
		if (this.openUntil != null) {
			if (now.isBefore(this.openUntil) || this.trialInFlight) {
				throw unavailable(operation, "circuit_open");
			}
			// half open: this call is the trial
			this.trialInFlight = true;
		}
		Instant windowStart = now.minus(Duration.ofMinutes(1));
		while (!this.recentCalls.isEmpty() && !this.recentCalls.peekFirst().isAfter(windowStart)) {
			this.recentCalls.pollFirst();
		}
		if (this.recentCalls.size() >= this.maxCallsPerMinute) {
			if (this.trialInFlight) {
				this.trialInFlight = false;
			}
			throw unavailable(operation, "local_rate_limited");
		}
		this.recentCalls.addLast(now);
	}

	private synchronized void succeeded() {
		this.consecutiveFailures = 0;
		this.openUntil = null;
		this.trialInFlight = false;
	}

	private synchronized void failed() {
		this.consecutiveFailures++;
		if (this.trialInFlight || this.consecutiveFailures >= this.failureThreshold) {
			this.openUntil = this.clock.instant().plus(this.openFor);
		}
		this.trialInFlight = false;
	}

	private synchronized void openForRetryAfter(String retryAfter) {
		Duration wait = this.openFor;
		if (retryAfter != null && DIGITS.matcher(retryAfter.trim()).matches()) {
			wait = Duration.ofSeconds(Long.parseLong(retryAfter.trim()));
		}
		if (wait.compareTo(MAX_RETRY_AFTER) > 0) {
			wait = MAX_RETRY_AFTER;
		}
		this.openUntil = this.clock.instant().plus(wait);
		this.trialInFlight = false;
	}

	/** Whether calls are refused right now (for tests and the health view). */
	public synchronized boolean circuitOpen() {
		return this.openUntil != null && this.clock.instant().isBefore(this.openUntil);
	}

	/** A failure that a GET may try once more. */
	private static final class Retryable extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final String failure;

		Retryable(String failure) {
			super(failure, null, false, false);
			this.failure = failure;
		}

	}

	@Override
	public String toString() {
		return "ProviderHttpClient[" + this.code + "]";
	}

}
