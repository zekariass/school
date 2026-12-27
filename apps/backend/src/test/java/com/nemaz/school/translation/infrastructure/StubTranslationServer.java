package com.nemaz.school.translation.infrastructure;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A local stand-in for a provider's HTTP API (no network): records each request and answers what the test says. */
final class StubTranslationServer implements AutoCloseable {

	record Received(String path, String query, Map<String, List<String>> headers, JsonNode body) {

		String header(String name) {
			return this.headers.entrySet()
				.stream()
				.filter((e) -> e.getKey().equalsIgnoreCase(name))
				.map((e) -> e.getValue().getFirst())
				.findFirst()
				.orElse(null);
		}

	}

	record Answer(int status, String body) {
	}

	private final JsonMapper json = JsonMapper.builder().build();

	private final HttpServer server;

	final List<Received> received = new CopyOnWriteArrayList<>();

	final AtomicReference<Function<JsonNode, Answer>> handler = new AtomicReference<>();

	StubTranslationServer(String path) throws IOException {
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.createContext(path, (exchange) -> {
			JsonNode body = this.json.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			this.received.add(new Received(exchange.getRequestURI().getPath(), exchange.getRequestURI().getRawQuery(),
					Map.copyOf(exchange.getRequestHeaders()), body));
			Answer answer = this.handler.get().apply(body);
			byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(answer.status(), bytes.length);
			exchange.getResponseBody().write(bytes);
			exchange.close();
		});
		this.server.start();
	}

	URI base(String suffix) {
		return URI.create("http://127.0.0.1:" + this.server.getAddress().getPort() + suffix);
	}

	@Override
	public void close() {
		this.server.stop(0);
	}

}
