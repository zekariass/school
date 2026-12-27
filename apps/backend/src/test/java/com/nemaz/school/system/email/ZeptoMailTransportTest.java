package com.nemaz.school.system.email;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import com.nemaz.school.system.EmailResult.Outcome;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** The ZeptoMail adapter against a stub HTTP server on this machine: the request it sends and what it makes of every answer. */
class ZeptoMailTransportTest {

	private static final String TOKEN = "fake-send-mail-token-not-real-0123456789";

	private final JsonMapper json = JsonMapper.builder().build();

	private HttpServer server;

	private final List<Seen> seen = new CopyOnWriteArrayList<>();

	private volatile Function<Seen, Answer> script = (s) -> new Answer(201, "{\"data\":[{\"code\":\"EM_104\",\"message\":\"OK\"}],\"message\":\"OK\",\"request_id\":\"req-1\"}", 0);

	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	private Logger logger;

	record Seen(String method, String path, String authorization, String contentType, String body) {
	}

	record Answer(int status, String body, long delayMillis) {
	}

	@BeforeEach
	void start() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
		this.server.createContext("/", (exchange) -> handle(exchange));
		this.server.start();
		this.logger = (Logger) LoggerFactory.getLogger("com.nemaz.school.system.email");
		this.logger.setLevel(Level.DEBUG);
		this.logs.start();
		this.logger.addAppender(this.logs);
	}

	@AfterEach
	void stop() {
		this.server.stop(0);
		this.logger.detachAppender(this.logs);
	}

	private void handle(HttpExchange exchange) throws IOException {
		String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		Seen request = new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
				exchange.getRequestHeaders().getFirst("Authorization"), exchange.getRequestHeaders().getFirst("Content-Type"), body);
		this.seen.add(request);
		Answer answer = this.script.apply(request);
		if (answer.delayMillis() > 0) {
			try {
				Thread.sleep(answer.delayMillis());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
		byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(answer.status(), bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	private ZeptoMailTransport transport(Duration timeout) {
		EmailProperties props = new EmailProperties("School <no-reply@mail.myschool.org>", "zeptomail", "mail.myschool.org",
				"bounce@mail.myschool.org", "https://app.myschool.org", 10,
				new EmailProperties.ZeptoMail(TOKEN, URI.create("http://127.0.0.1:" + this.server.getAddress().getPort()), timeout, "", Duration.ofMinutes(10), 120, 65536),
				new EmailProperties.Outbox(Duration.ofHours(24), 8, 50, Duration.ofDays(30), Duration.ofDays(730)));
		return new ZeptoMailTransport(props, this.json);
	}

	private static EmailMessage message() {
		return new EmailMessage("Parent@Example.org", "Your sign-in code", "Your code is 123456.", "<p>Your code is 123456.</p>", "ref-1");
	}

	@Test
	void sendsTheDocumentedRequestAndKeepsTheRequestId() {
		EmailResult result = transport(Duration.ofSeconds(5)).deliver(message());

		assertThat(result.outcome()).isEqualTo(Outcome.SENT);
		assertThat(result.providerMessageId()).isEqualTo("req-1");
		assertThat(this.seen).singleElement().satisfies((request) -> {
			assertThat(request.method()).isEqualTo("POST");
			assertThat(request.path()).isEqualTo("/v1.1/email");
			assertThat(request.authorization()).isEqualTo("Zoho-enczapikey " + TOKEN);
			assertThat(request.contentType()).startsWith("application/json");
			JsonNode body = this.json.readTree(request.body());
			assertThat(body.get("from").get("address").asString()).isEqualTo("no-reply@mail.myschool.org");
			assertThat(body.get("from").get("name").asString()).isEqualTo("School");
			assertThat(body.get("to").get(0).get("email_address").get("address").asString()).isEqualTo("Parent@Example.org");
			assertThat(body.get("subject").asString()).isEqualTo("Your sign-in code");
			assertThat(body.get("textbody").asString()).isEqualTo("Your code is 123456.");
			assertThat(body.get("htmlbody").asString()).isEqualTo("<p>Your code is 123456.</p>");
			// no tracking pixels, no click rewriting, an opaque reference, the verified bounce address
			assertThat(body.get("track_opens").asBoolean()).isFalse();
			assertThat(body.get("track_clicks").asBoolean()).isFalse();
			assertThat(body.get("client_reference").asString()).isEqualTo("ref-1");
			assertThat(body.get("bounce_address").asString()).isEqualTo("bounce@mail.myschool.org");
		});
	}

	@Test
	void anAddressTheProviderRefusesIsPermanentAndMarksTheAddress() {
		this.script = (s) -> new Answer(400, """
				{"error":{"code":"TM_3201","message":"Invalid request","request_id":"r","details":[{"code":"GE_102","message":"Invalid Email Address","target":"to[0].email_address.address"}]}}""", 0);

		EmailResult result = transport(Duration.ofSeconds(5)).deliver(message());

		assertThat(result.outcome()).isEqualTo(Outcome.REJECTED_ADDRESS);
		assertThat(result.retryable()).isFalse();
	}

	@Test
	void anyOtherPermanentRefusalIsAboutTheMessageNotTheAddress() {
		this.script = (s) -> new Answer(422, "{\"error\":{\"code\":\"TM_4001\",\"message\":\"Too big\",\"details\":[{\"code\":\"GE_1\",\"target\":\"htmlbody\"}]}}", 0);

		EmailResult result = transport(Duration.ofSeconds(5)).deliver(message());

		assertThat(result.outcome()).isEqualTo(Outcome.REJECTED_MESSAGE);
		assertThat(result.detail()).contains("422").contains("TM_4001");
	}

	@Test
	void serverErrorsRateLimitsAndABadTokenAreRetryable() {
		for (int status : List.of(500, 502, 503, 429, 408, 401, 403)) {
			this.script = (s) -> new Answer(status, "{\"error\":{\"code\":\"X\",\"message\":\"no\"}}", 0);
			EmailResult result = transport(Duration.ofSeconds(5)).deliver(message());
			assertThat(result.outcome()).as("status %s", status).isEqualTo(Outcome.TRANSIENT);
		}
	}

	@Test
	void aSlowProviderTimesOutAsATransientFailure() {
		this.script = (s) -> new Answer(201, "{}", 4000);

		long started = System.nanoTime();
		EmailResult result = transport(Duration.ofMillis(300)).deliver(message());

		assertThat(result.outcome()).isEqualTo(Outcome.TRANSIENT);
		// the answer would have taken 4 s: the caller gave up long before (the margin is wide because the build machine can be busy)
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
		// a message that may have reached the provider is never sent a second time by the HTTP client
		org.awaitility.Awaitility.await().during(Duration.ofMillis(1500)).atMost(Duration.ofSeconds(4)).until(() -> this.seen.size() == 1);
	}

	@Test
	void aClosedPortIsTransient() {
		ZeptoMailTransport transport = transport(Duration.ofSeconds(1));
		this.server.stop(0);

		assertThat(transport.deliver(message()).outcome()).isEqualTo(Outcome.TRANSIENT);
	}

	@Test
	void anImplausibleAddressIsRefusedWithoutACall() {
		EmailResult result = transport(Duration.ofSeconds(5)).deliver(new EmailMessage("not an address", "s", "t", null, null));

		assertThat(result.outcome()).isEqualTo(Outcome.REJECTED_ADDRESS);
		assertThat(this.seen).isEmpty();
	}

	@Test
	void aRedirectIsNeverFollowedSoTheTokenStaysWithTheConfiguredHost() {
		this.script = (s) -> new Answer(302, "", 0);

		EmailResult result = transport(Duration.ofSeconds(5)).deliver(message());

		assertThat(result.sent()).isFalse();
		assertThat(this.seen).hasSize(1);
	}

	@Test
	void neitherTheTokenNorTheAddressNorTheTextIsLogged() {
		this.script = (s) -> new Answer(500, "{\"error\":{\"code\":\"X\",\"message\":\"parent@example.org 123456\"}}", 0);

		transport(Duration.ofSeconds(5)).deliver(message());
		this.server.stop(0);
		transport(Duration.ofSeconds(1)).deliver(message());

		List<String> lines = new ArrayList<>();
		this.logs.list.forEach((event) -> lines.add(event.getFormattedMessage()));
		assertThat(lines).isNotEmpty();
		assertThat(String.join("\n", lines).toLowerCase()).doesNotContain(TOKEN.toLowerCase())
			.doesNotContain("parent@example.org")
			.doesNotContain("123456")
			.doesNotContain("sign-in code");
	}

	@Test
	void theSettingsAndTheMessagePrintNothingSecret() {
		EmailProperties props = new EmailProperties("School <a@b.org>", "zeptomail", "b.org", "", "", 10,
				new EmailProperties.ZeptoMail(TOKEN, URI.create("https://api.zeptomail.com"), Duration.ofSeconds(5), "hook-secret-key-0123456789", Duration.ofMinutes(10), 120, 65536),
				new EmailProperties.Outbox(Duration.ofHours(24), 8, 50, Duration.ofDays(30), Duration.ofDays(730)));

		assertThat(props.zeptomail().toString()).doesNotContain(TOKEN).doesNotContain("hook-secret-key");
		assertThat(message().toString()).doesNotContain("123456").doesNotContain("Example.org");
	}

}
