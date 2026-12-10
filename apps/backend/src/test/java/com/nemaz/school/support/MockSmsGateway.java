package com.nemaz.school.support;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;

/**
 * A provider on this machine for the SMS tests (no network): every path answers with what {@link #respondWith} says, records what
 * it received (method, headers, body) and may delay its answer. Always {@link #close()} it.
 */
public class MockSmsGateway implements AutoCloseable {

	/** What the server received. */
	public record Received(String method, String path, Map<String, String> headers, String body) {
	}

	/**
	 * What the server answers. {@code delayMillis}: a pause before the headers. {@code stallMillis}: the headers and the first bytes of
	 * the body go out at once, then the server stalls (a provider that answers and never finishes).
	 */
	public record Answer(int status, String body, long delayMillis, long stallMillis) {

		public Answer(int status, String body, long delayMillis) {
			this(status, body, delayMillis, 0);
		}

		public static Answer of(int status, String body) {
			return new Answer(status, body, 0, 0);
		}

		public static Answer stalledBody(int status, String partial, long stallMillis) {
			return new Answer(status, partial, 0, stallMillis);
		}

	}

	private final HttpServer server;

	private final List<Received> received = new CopyOnWriteArrayList<>();

	private volatile Function<Received, Answer> responder = (r) -> Answer.of(200, "{}");

	public MockSmsGateway() {
		try {
			this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		this.server.createContext("/", (exchange) -> {
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			java.util.Map<String, String> headers = new java.util.HashMap<>();
			exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(java.util.Locale.ROOT), String.join(",", v)));
			Received r = new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, body);
			this.received.add(r);
			Answer a = this.responder.apply(r);
			if (a.delayMillis() > 0) {
				try {
					Thread.sleep(a.delayMillis());
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}
			byte[] out = a.body().getBytes(StandardCharsets.UTF_8);
			try {
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				if (a.stallMillis() > 0) {
					// promise more than is sent, flush the start of it, then stall
					exchange.sendResponseHeaders(a.status(), out.length + 10_000L);
					OutputStream os = exchange.getResponseBody();
					os.write(out);
					os.flush();
					try {
						Thread.sleep(a.stallMillis());
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
					return;
				}
				exchange.sendResponseHeaders(a.status(), out.length == 0 ? -1 : out.length);
				if (out.length > 0) {
					try (OutputStream os = exchange.getResponseBody()) {
						os.write(out);
					}
				}
			}
			catch (IOException ex) {
				// the client gave up (a timeout test)
			}
			finally {
				exchange.close();
			}
		});
		this.server.start();
	}

	public String url(String path) {
		return "http://localhost:" + this.server.getAddress().getPort() + path;
	}

	public String baseUrl() {
		return url("");
	}

	public void respondWith(Function<Received, Answer> responder) {
		this.responder = responder;
	}

	public void respondWith(int status, String body) {
		this.responder = (r) -> Answer.of(status, body);
	}

	public List<Received> received() {
		return List.copyOf(this.received);
	}

	public int calls() {
		return this.received.size();
	}

	@Override
	public void close() {
		this.server.stop(0);
	}

}
