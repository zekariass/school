package com.nemaz.school.payments.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A payment provider on the loopback interface for the adapter contract tests: it answers the replies it was given, in order
 * (the last one repeats), and records every request. No test reaches the network.
 */
final class StubProvider implements AutoCloseable {

	/** One programmed answer. */
	record Reply(int status, byte[] body, Map<String, String> headers, long delayMillis) {

		static Reply json(int status, String body) {
			return new Reply(status, body.getBytes(StandardCharsets.UTF_8), Map.of("Content-Type", "application/json"), 0);
		}

		static Reply resource(int status, String path) {
			try (InputStream in = StubProvider.class.getResourceAsStream(path)) {
				if (in == null) {
					throw new IllegalArgumentException("No test resource " + path);
				}
				return new Reply(status, in.readAllBytes(), Map.of("Content-Type", "application/json"), 0);
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

		Reply delayed(long millis) {
			return new Reply(this.status, this.body, this.headers, millis);
		}

		Reply withHeader(String name, String value) {
			Map<String, String> all = new TreeMap<>(this.headers);
			all.put(name, value);
			return new Reply(this.status, this.body, all, this.delayMillis);
		}

	}

	/** A request as the stub saw it. */
	record Seen(String method, String path, Map<String, String> headers, String body) {

		String header(String name) {
			return this.headers.get(name.toLowerCase(Locale.ROOT));
		}

	}

	private final HttpServer server;

	private final ConcurrentLinkedDeque<Reply> replies = new ConcurrentLinkedDeque<>();

	private final List<Seen> seen = Collections.synchronizedList(new ArrayList<>());

	private volatile Reply last = Reply.json(500, "{}");

	StubProvider() {
		try {
			this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.server.setExecutor(Executors.newCachedThreadPool());
		this.server.createContext("/", this::handle);
		this.server.start();
	}

	URI baseUrl() {
		return URI.create("http://" + this.server.getAddress().getHostString() + ":" + this.server.getAddress().getPort());
	}

	StubProvider reply(Reply... replies) {
		for (Reply reply : replies) {
			this.replies.addLast(reply);
		}
		return this;
	}

	List<Seen> seen() {
		synchronized (this.seen) {
			return List.copyOf(this.seen);
		}
	}

	Seen lastSeen() {
		List<Seen> all = seen();
		return all.get(all.size() - 1);
	}

	private void handle(HttpExchange exchange) throws IOException {
		Map<String, String> headers = new TreeMap<>();
		exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), values.get(0)));
		String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		this.seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(), headers, body));
		Reply reply = this.replies.pollFirst();
		if (reply == null) {
			reply = this.last;
		}
		else {
			this.last = reply;
		}
		if (reply.delayMillis() > 0) {
			try {
				Thread.sleep(reply.delayMillis());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
		reply.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
		exchange.sendResponseHeaders(reply.status(), (reply.body().length == 0) ? -1 : reply.body().length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(reply.body());
		}
		catch (IOException ex) {
			// the client gave up (a timeout test)
		}
	}

	@Override
	public void close() {
		this.server.stop(0);
	}

}
