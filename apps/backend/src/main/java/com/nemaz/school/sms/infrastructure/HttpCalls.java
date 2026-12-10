package com.nemaz.school.sms.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLHandshakeException;

/**
 * One bounded HTTP exchange. The whole exchange (headers AND body) runs on a dedicated, bounded pool and must finish within one
 * overall deadline; on a timeout the task is interrupted and the body stream is closed, so a provider that answers slowly cannot
 * hold a thread. The body that is read is capped. A failure is either <b>safe</b> (the connection was never made, so nothing was
 * sent: {@code connect_failed}, {@code busy}) or <b>ambiguous</b> ({@code timeout}, {@code network_error}: the request may have
 * been written and the message sent).
 */
final class HttpCalls {

	/** The most of an answer that is read (a provider's answer is a few hundred bytes). */
	static final int MAX_BODY_BYTES = 64 * 1024;

	private static final AtomicInteger THREADS = new AtomicInteger();

	private static final ThreadFactory FACTORY = (task) -> {
		Thread thread = new Thread(task, "sms-http-" + THREADS.incrementAndGet());
		thread.setDaemon(true);
		return thread;
	};

	/**
	 * Up to 32 exchanges at once (all 32 workers are core threads, created on demand and dropped when idle) and 32 waiting; more is
	 * refused at once (a safe failure) instead of piling up.
	 */
	private static final ThreadPoolExecutor POOL = createPool();

	private static ThreadPoolExecutor createPool() {
		ThreadPoolExecutor pool = new ThreadPoolExecutor(32, 32, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), FACTORY,
				new ThreadPoolExecutor.AbortPolicy());
		pool.allowCoreThreadTimeOut(true);
		return pool;
	}

	private HttpCalls() {
	}

	record Response(int status, String body) {
	}

	/** The exchange failed before an answer. {@code safe}: nothing can have been sent. */
	static final class CallFailed extends Exception {

		private static final long serialVersionUID = 1L;

		private final String code;

		private final boolean safe;

		CallFailed(String code, boolean safe) {
			super(code, null, false, false);
			this.code = code;
			this.safe = safe;
		}

		String code() {
			return this.code;
		}

		boolean safe() {
			return this.safe;
		}

	}

	static Response send(HttpClient client, HttpRequest request, Duration total) throws CallFailed {
		AtomicReference<InputStream> stream = new AtomicReference<>();
		AtomicBoolean started = new AtomicBoolean();
		Future<Response> future;
		try {
			future = POOL.submit(() -> {
				started.set(true);
				HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
				try (InputStream in = response.body()) {
					stream.set(in);
					return new Response(response.statusCode(), new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8));
				}
			});
		}
		catch (RejectedExecutionException ex) {
			throw new CallFailed("busy", true);
		}
		try {
			return future.get(total.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			abandon(future, stream);
			// a task that waited in the queue for the whole deadline never started: nothing was sent, so it is busy, not a timeout
			throw started.get() ? new CallFailed("timeout", false) : new CallFailed("busy", true);
		}
		catch (InterruptedException ex) {
			abandon(future, stream);
			Thread.currentThread().interrupt();
			throw new CallFailed("network_error", false);
		}
		catch (ExecutionException ex) {
			throw failure(ex.getCause());
		}
	}

	private static void abandon(Future<Response> future, AtomicReference<InputStream> stream) {
		future.cancel(true);
		InputStream in = stream.get();
		if (in != null) {
			try {
				in.close();
			}
			catch (IOException ex) {
				// already broken
			}
		}
	}

	private static CallFailed failure(Throwable cause) {
		for (Throwable t = cause; t != null; t = t.getCause()) {
			if (t instanceof HttpConnectTimeoutException || t instanceof ConnectException || t instanceof UnknownHostException
					|| t instanceof SSLHandshakeException) {
				return new CallFailed("connect_failed", true);
			}
			if (t instanceof java.net.http.HttpTimeoutException || t instanceof java.net.SocketTimeoutException) {
				return new CallFailed("timeout", false);
			}
		}
		return new CallFailed("network_error", false);
	}

}
