package com.nemaz.school.realtime.infrastructure;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

/**
 * Spring's concurrent session decorator, closing only after a STOMP ERROR frame has been written.
 * <p>
 * A refused frame is answered with an ERROR frame and then a close. When another thread is still writing (the CONNECTED
 * frame, a heartbeat, a queue message), the decorator only queues the ERROR frame, and the close that follows discards
 * the queue: the client would be disconnected without the reason. So that close waits, for a bounded time, until the
 * writing thread has sent the frame.
 */
class ErrorFrameFirstSession extends ConcurrentWebSocketSessionDecorator {

	private static final long MAX_WAIT_MILLIS = 2_000;

	private final Wire wire;

	private volatile boolean errorQueued;

	ErrorFrameFirstSession(WebSocketSession session, int sendTimeLimit, int bufferSizeLimit) {
		this(new Wire(session), sendTimeLimit, bufferSizeLimit);
	}

	private ErrorFrameFirstSession(Wire wire, int sendTimeLimit, int bufferSizeLimit) {
		super(wire, sendTimeLimit, bufferSizeLimit);
		this.wire = wire;
	}

	@Override
	public void sendMessage(WebSocketMessage<?> message) throws IOException {
		if (isError(message)) {
			this.errorQueued = true;
		}
		super.sendMessage(message);
	}

	@Override
	public void close(CloseStatus status) throws IOException {
		if (this.errorQueued && CloseStatus.PROTOCOL_ERROR.equals(status)) {
			try {
				this.wire.errorWritten.await(MAX_WAIT_MILLIS, TimeUnit.MILLISECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
		super.close(status);
	}

	private static boolean isError(WebSocketMessage<?> message) {
		return message instanceof TextMessage text && text.getPayload().startsWith("ERROR\n");
	}

	/** The socket itself: tells when the ERROR frame has left (or failed to). */
	private static final class Wire extends WebSocketSessionDecorator {

		private final CountDownLatch errorWritten = new CountDownLatch(1);

		Wire(WebSocketSession session) {
			super(session);
		}

		@Override
		public void sendMessage(WebSocketMessage<?> message) throws IOException {
			try {
				super.sendMessage(message);
			}
			finally {
				if (isError(message)) {
					this.errorWritten.countDown();
				}
			}
		}

	}

}
