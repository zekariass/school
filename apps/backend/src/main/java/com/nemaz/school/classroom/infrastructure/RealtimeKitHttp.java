package com.nemaz.school.classroom.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoProviderException.Kind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one HTTP client of the RealtimeKit adapter and of the webhook key fetch:
 * <ul>
 * <li><b>Bounded</b>: connect and request timeouts, answers read up to {@link #MAX_ANSWER_BYTES} (a longer one is refused), the
 * JDK's TLS verification untouched.</li>
 * <li><b>Allow-listed hosts only</b> ({@link #ALLOWED_HOSTS}, https, no user information), checked when the adapter is built; local
 * and test may relax it for a mock server on this machine.</li>
 * <li><b>No redirects</b> are followed (the bearer token never travels to another host).</li>
 * <li><b>A write is never repeated</b>: a POST, PATCH or DELETE whose outcome is unknown (timeout, network) is reported
 * unavailable. Only a GET is tried once more after a network error or a timeout.</li>
 * <li><b>Nothing of a body is logged</b>, request or answer: log lines carry the operation and a failure code. Exceptions carry
 * codes only.</li>
 * </ul>
 */
final class RealtimeKitHttp {

	/** The largest answer read (the provider's answers are a few kilobytes). */
	static final int MAX_ANSWER_BYTES = 64 * 1024;

	/** The only hosts the adapter and the key fetch may call (built in: the adapter is code, not configuration). */
	static final Set<String> ALLOWED_HOSTS = Set.of("api.cloudflare.com", "api.realtime.cloudflare.com");

	private static final Logger log = LoggerFactory.getLogger(RealtimeKitHttp.class);

	private final HttpClient http;

	private final Duration requestTimeout;

	RealtimeKitHttp(Duration connectTimeout, Duration requestTimeout) {
		this.http = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)
			.followRedirects(HttpClient.Redirect.NEVER)
			.version(HttpClient.Version.HTTP_1_1)
			.build();
		this.requestTimeout = requestTimeout;
	}

	/** Empty when {@code uri} may be called; otherwise a short code (never the URL). */
	static String urlProblem(URI uri, boolean allowInsecure) {
		if (uri == null || uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null) {
			return "url_invalid";
		}
		String scheme = (uri.getScheme() != null) ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
		if (allowInsecure) {
			return (scheme.equals("http") || scheme.equals("https")) ? "" : "url_invalid";
		}
		if (!scheme.equals("https")) {
			return "url_not_https";
		}
		if (!ALLOWED_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))) {
			return "url_host_not_allowed";
		}
		return "";
	}

	/** An answer: status, content type and body (bounded). Never logged. */
	record Answer(int status, String contentType, byte[] body) {

		boolean ok() {
			return this.status >= 200 && this.status < 300;
		}

		boolean json() {
			return this.contentType != null && this.contentType.toLowerCase(Locale.ROOT).trim().startsWith("application/json");
		}

		@Override
		public String toString() {
			return "Answer[" + this.status + ", redacted]";
		}

	}

	HttpRequest.Builder request(URI uri) {
		return HttpRequest.newBuilder(uri).timeout(this.requestTimeout).header("Accept", "application/json");
	}

	/**
	 * Sends {@code request}. 2xx and 4xx are returned (the adapter maps them); 3xx, 429, 5xx, oversized answers, timeouts and
	 * network errors are {@link VideoProviderException} UNAVAILABLE. A GET ({@code idempotent}) is tried once more after a timeout
	 * or a network error; nothing else is.
	 */
	Answer send(String operation, HttpRequest request, boolean idempotent) {
		try {
			return sendOnce(operation, request);
		}
		catch (Retryable ex) {
			if (!idempotent) {
				throw unavailable(operation, ex.code);
			}
			try {
				return sendOnce(operation, request);
			}
			catch (Retryable again) {
				throw unavailable(operation, again.code);
			}
		}
	}

	private Answer sendOnce(String operation, HttpRequest request) {
		HttpResponse<InputStream> response;
		byte[] body;
		try {
			response = this.http.send(request, HttpResponse.BodyHandlers.ofInputStream());
			try (InputStream in = response.body()) {
				body = in.readNBytes(MAX_ANSWER_BYTES + 1);
			}
		}
		catch (HttpTimeoutException ex) {
			throw new Retryable("realtimekit_timeout");
		}
		catch (IOException ex) {
			throw new Retryable("realtimekit_network");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw unavailable(operation, "realtimekit_interrupted");
		}
		int status = response.statusCode();
		if (status == 429) {
			throw unavailable(operation, "realtimekit_rate_limited");
		}
		if (status >= 500) {
			throw unavailable(operation, "realtimekit_http_5xx");
		}
		if (status >= 300 && status < 400) {
			throw unavailable(operation, "realtimekit_redirect");
		}
		if (status < 200) {
			throw unavailable(operation, "realtimekit_unexpected_status");
		}
		if (body.length > MAX_ANSWER_BYTES) {
			throw unavailable(operation, "realtimekit_answer_too_large");
		}
		return new Answer(status, response.headers().firstValue("Content-Type").orElse(null), body);
	}

	static VideoProviderException unavailable(String operation, String code) {
		log.warn("Classroom provider realtimekit {} failed: {}", operation, code);
		return new VideoProviderException(Kind.UNAVAILABLE, code);
	}

	static VideoProviderException rejected(String operation, int status) {
		String code = (status == 401 || status == 403) ? "realtimekit_unauthorized" : "realtimekit_http_4xx";
		log.error("Classroom provider realtimekit {} refused by the provider: HTTP {} ({}); check the account, app, presets and token",
				operation, status, code);
		return new VideoProviderException(Kind.REJECTED, code);
	}

	/** A failure a GET may try once more. */
	private static final class Retryable extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final String code;

		Retryable(String code) {
			super(code, null, false, false);
			this.code = code;
		}

	}

	@Override
	public String toString() {
		return "RealtimeKitHttp";
	}

}
