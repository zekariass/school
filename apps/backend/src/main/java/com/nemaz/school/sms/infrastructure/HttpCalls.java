package com.nemaz.school.sms.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One bounded HTTP exchange: a hard total time limit (headers and body) and a cap on the body that is read. */
final class HttpCalls {

	/** The most of an answer that is read (a provider's answer is a few hundred bytes). */
	static final int MAX_BODY_BYTES = 64 * 1024;

	private HttpCalls() {
	}

	record Response(int status, String body) {
	}

	/** The exchange failed before an answer: {@code code} is {@code timeout} or {@code network_error} (never the host or a message). */
	static final class CallFailed extends Exception {

		private static final long serialVersionUID = 1L;

		private final String code;

		CallFailed(String code) {
			super(code, null, false, false);
			this.code = code;
		}

		String code() {
			return this.code;
		}

	}

	static Response send(HttpClient client, HttpRequest request, Duration total) throws CallFailed {
		CompletableFuture<Response> future = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
			.thenApplyAsync((response) -> {
				try (InputStream in = response.body()) {
					return new Response(response.statusCode(), new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8));
				}
				catch (IOException ex) {
					throw new java.io.UncheckedIOException(ex);
				}
			});
		try {
			return future.get(total.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			future.cancel(true);
			throw new CallFailed("timeout");
		}
		catch (InterruptedException ex) {
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new CallFailed("network_error");
		}
		catch (ExecutionException ex) {
			Throwable cause = ex.getCause();
			boolean timeout = cause instanceof java.net.http.HttpTimeoutException
					|| cause instanceof java.net.SocketTimeoutException
					|| (cause != null && cause.getCause() instanceof java.net.http.HttpTimeoutException);
			throw new CallFailed(timeout ? "timeout" : "network_error");
		}
	}

}
