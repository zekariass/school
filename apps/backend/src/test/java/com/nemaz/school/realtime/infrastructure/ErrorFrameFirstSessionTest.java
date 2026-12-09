package com.nemaz.school.realtime.infrastructure;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** The refusal's reason reaches the wire before the close, also while another thread is still writing. */
class ErrorFrameFirstSessionTest {

	@Test
	void anErrorFrameQueuedBehindAnotherSendIsWrittenBeforeTheClose() throws Exception {
		List<String> wire = new CopyOnWriteArrayList<>();
		CountDownLatch writing = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		WebSocketSession socket = mock(WebSocketSession.class);
		doAnswer((call) -> {
			String frame = call.<TextMessage>getArgument(0).getPayload();
			if (frame.startsWith("CONNECTED")) {
				writing.countDown();
				release.await(10, TimeUnit.SECONDS);
			}
			wire.add(frame.lines().findFirst().orElseThrow());
			return null;
		}).when(socket).sendMessage(any());
		doAnswer((call) -> wire.add("close")).when(socket).close(any(CloseStatus.class));
		ErrorFrameFirstSession session = new ErrorFrameFirstSession(socket, 10_000, 64 * 1024);

		CompletableFuture<Void> connected = run(() -> session.sendMessage(new TextMessage("CONNECTED\n\n")));
		assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
		Thread refusal = new Thread(() -> {
			try {
				session.sendMessage(new TextMessage("ERROR\nmessage:forbidden.destination\n\n"));
				session.close(CloseStatus.PROTOCOL_ERROR);
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		});
		refusal.start();
		// the refusing thread is waiting in close(), not through it
		await().atMost(5, TimeUnit.SECONDS).until(() -> refusal.getState() == Thread.State.TIMED_WAITING);
		assertThat(wire).isEmpty();
		release.countDown();
		connected.get(5, TimeUnit.SECONDS);
		refusal.join(5_000);

		assertThat(wire).containsExactly("CONNECTED", "ERROR", "close");
	}

	private interface Send {

		void send() throws Exception;

	}

	private static CompletableFuture<Void> run(Send send) {
		return CompletableFuture.runAsync(() -> {
			try {
				send.send();
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		});
	}

}
