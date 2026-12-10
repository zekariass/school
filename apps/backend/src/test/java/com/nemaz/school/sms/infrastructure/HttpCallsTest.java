package com.nemaz.school.sms.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.MockSmsGateway.Answer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Review round 2, finding 2: the worker pool really has 32 workers, and a call that waited in the queue for its whole deadline
 * without ever starting is a SAFE {@code busy} failure (nothing was sent, not the provider's fault), not an ambiguous timeout.
 */
class HttpCallsTest {

	@Test
	void round2_finding2_aCallThatNeverStartedIsASafeBusyFailureAndOneThatStartedIsAnAmbiguousTimeout() throws Exception {
		try (MockSmsGateway server = new MockSmsGateway()) {
			// every call blocks for six seconds
			server.respondWith((r) -> new Answer(200, "{}", 6000));
			HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
			ExecutorService callers = Executors.newFixedThreadPool(40);
			HttpRequest request = HttpRequest.newBuilder(URI.create(server.url("/x"))).GET().build();
			// 32 calls take every worker for three seconds
			List<CompletableFuture<HttpCalls.CallFailed>> longOnes = new ArrayList<>();
			for (int i = 0; i < 32; i++) {
				longOnes.add(CompletableFuture.supplyAsync(() -> failure(client, request, Duration.ofSeconds(3)), callers));
			}
			Thread.sleep(700);
			// the next ones wait in the queue for their whole (short) deadline without a worker ever being free
			List<CompletableFuture<HttpCalls.CallFailed>> shortOnes = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				shortOnes.add(CompletableFuture.supplyAsync(() -> failure(client, request, Duration.ofMillis(500)), callers));
			}
			for (CompletableFuture<HttpCalls.CallFailed> f : shortOnes) {
				HttpCalls.CallFailed ex = f.get();
				assertThat(ex.code()).as("never started").isEqualTo("busy");
				assertThat(ex.safe()).isTrue();
			}
			// the ones that did start and got no answer in time are ambiguous: the request may have been written
			int started = 0;
			for (CompletableFuture<HttpCalls.CallFailed> f : longOnes) {
				HttpCalls.CallFailed ex = f.get();
				assertThat(ex.code()).isEqualTo("timeout");
				assertThat(ex.safe()).isFalse();
				started++;
			}
			assertThat(started).as("32 workers, not 4: all of them started").isEqualTo(32);
			callers.shutdownNow();
			client.shutdownNow();
		}
	}

	private static HttpCalls.CallFailed failure(HttpClient client, HttpRequest request, Duration deadline) {
		try {
			HttpCalls.send(client, request, deadline);
			return null;
		}
		catch (HttpCalls.CallFailed ex) {
			return ex;
		}
	}

}
