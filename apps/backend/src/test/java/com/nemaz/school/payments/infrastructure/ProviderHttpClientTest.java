package com.nemaz.school.payments.infrastructure;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import com.nemaz.school.payments.domain.ProviderUnavailableException;
import com.nemaz.school.payments.infrastructure.StubProvider.Reply;
import com.nemaz.school.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The bounded HTTP client every provider adapter uses: timeouts, no redirects, retries, circuit breaker, rate limit. */
class ProviderHttpClientTest {

	private final MutableClock clock = new MutableClock();

	private final StubProvider stub = new StubProvider();

	@AfterEach
	void stop() {
		this.stub.close();
	}

	private ProviderHttpClient client(URI base, int perMinute, int threshold) {
		return new ProviderHttpClient("TESTPAY", base, Duration.ofMillis(500), Duration.ofMillis(500), perMinute, threshold,
				Duration.ofSeconds(30), this.clock);
	}

	private ProviderHttpClient client() {
		return client(this.stub.baseUrl(), 100, 3);
	}

	@Test
	void answersOfTheProviderAreReturnedWithTheirStatus() {
		this.stub.reply(Reply.json(200, "{\"ok\":true}"), Reply.json(404, "{}"));
		ProviderHttpClient client = client();
		assertThat(client.get("op", "/a", Map.of("X-Key", "v")).ok()).isTrue();
		assertThat(this.stub.lastSeen().header("x-key")).isEqualTo("v");
		assertThat(client.get("op", "/b", Map.of()).status()).isEqualTo(404);
		assertThat(client.postJson("op", "/c", Map.of(), "{}".getBytes(StandardCharsets.UTF_8)).status()).isEqualTo(404);
	}

	@Test
	void redirectsAreNeverFollowed() {
		this.stub.reply(Reply.json(302, "").withHeader("Location", "https://elsewhere.example/steal"));
		assertThatThrownBy(() -> client().get("op", "/a", Map.of("Authorization", "Bearer k"))).isInstanceOf(ProviderUnavailableException.class)
			.hasMessage("testpay_redirect");
		assertThat(this.stub.seen()).hasSize(1);
	}

	@Test
	void anAnswerLargerThanTheBoundIsRefused() {
		this.stub.reply(Reply.json(200, "{\"pad\":\"" + "x".repeat(ProviderHttpClient.MAX_ANSWER_BYTES) + "\"}"));
		assertThatThrownBy(() -> client().get("op", "/a", Map.of())).hasMessage("testpay_answer_too_large");
	}

	@Test
	void aNetworkErrorOfAGetIsTriedOnceMoreAndAPostNever() throws Exception {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			closedPort = socket.getLocalPort();
		}
		ProviderHttpClient client = client(URI.create("http://127.0.0.1:" + closedPort), 100, 10);
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_network");
		assertThatThrownBy(() -> client.postJson("op", "/a", Map.of(), new byte[0])).hasMessage("testpay_network");
		// two failures for the GET (first try and retry), one for the POST: the timeout test counts requests on a live server
		this.stub.reply(Reply.json(200, "{}").delayed(1_500));
		ProviderHttpClient slow = client();
		assertThatThrownBy(() -> slow.get("op", "/a", Map.of())).hasMessage("testpay_timeout");
		assertThat(this.stub.seen()).hasSize(2);
		assertThatThrownBy(() -> slow.postJson("op", "/a", Map.of(), new byte[0])).hasMessage("testpay_timeout");
		assertThat(this.stub.seen()).hasSize(3);
	}

	@Test
	void theCircuitOpensAfterFailuresInARowThenOneTrialDecides() {
		ProviderHttpClient client = client();
		this.stub.reply(Reply.json(500, "{}"));
		for (int i = 0; i < 3; i++) {
			assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_http_500");
		}
		assertThat(client.circuitOpen()).isTrue();
		int calls = this.stub.seen().size();
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_circuit_open");
		assertThat(this.stub.seen()).hasSize(calls);
		// after the open period one trial goes through; a failed trial opens it again at once
		this.clock.advance(Duration.ofSeconds(31));
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_http_500");
		assertThat(client.circuitOpen()).isTrue();
		// a successful trial closes it
		this.clock.advance(Duration.ofSeconds(31));
		this.stub.reply(Reply.json(200, "{}"));
		assertThat(client.get("op", "/a", Map.of()).ok()).isTrue();
		assertThat(client.circuitOpen()).isFalse();
	}

	@Test
	void aProviderRateLimitIsRespected() {
		ProviderHttpClient client = client();
		this.stub.reply(Reply.json(429, "{}").withHeader("Retry-After", "120"));
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_rate_limited");
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_circuit_open");
		this.clock.advance(Duration.ofSeconds(119));
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_circuit_open");
		this.clock.advance(Duration.ofSeconds(2));
		this.stub.reply(Reply.json(200, "{}"));
		assertThat(client.get("op", "/a", Map.of()).ok()).isTrue();
	}

	@Test
	void ourOwnCallRateStaysUnderTheConfiguredLimit() {
		ProviderHttpClient client = client(this.stub.baseUrl(), 2, 3);
		this.stub.reply(Reply.json(200, "{}"));
		client.get("op", "/a", Map.of());
		client.get("op", "/a", Map.of());
		assertThatThrownBy(() -> client.get("op", "/a", Map.of())).hasMessage("testpay_local_rate_limited");
		assertThat(this.stub.seen()).hasSize(2);
		this.clock.advance(Duration.ofSeconds(61));
		assertThat(client.get("op", "/a", Map.of()).ok()).isTrue();
	}

	@Test
	void onlyAbsoluteHttpBaseUrlsAreAccepted() {
		assertThatThrownBy(() -> client(URI.create("ftp://x.example"), 1, 1)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> client(URI.create("/relative"), 1, 1)).isInstanceOf(IllegalStateException.class);
	}

}
