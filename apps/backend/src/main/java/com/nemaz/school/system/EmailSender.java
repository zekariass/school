package com.nemaz.school.system;

import java.time.Duration;

/**
 * Outbound e-mail through the provider chosen by {@code school.mail.provider} ({@code zeptomail}: the ZeptoMail HTTP API;
 * {@code smtp}: the local Mailpit only; {@code none}: nothing is sent and {@link #configured()} is false).
 *
 * <p>
 * Two ways to send, by what the message holds:
 * <ul>
 * <li><b>Secrets</b> (a sign-in code, an invitation code or link): {@link #sendNow}, at once, with a short in-process retry on a
 * transient failure. Nothing is written to the database or a queue.</li>
 * <li><b>Everything else</b>: {@link EmailOutbox#enqueue}: durable, retried with a back-off, deduplicated.</li>
 * </ul>
 * Implementations never log an address in full, a subject or a text.
 */
public interface EmailSender {

	/** Pauses before the second and third attempt of {@link #sendNow}. */
	Duration[] RETRY_PAUSES = { Duration.ofMillis(300), Duration.ofSeconds(1) };

	/** One attempt. Never throws: a failure is the result. */
	EmailResult deliver(EmailMessage message);

	/**
	 * Delivers now, trying again (up to {@code 1 + RETRY_PAUSES.length} attempts) only after a transient failure. Blocks the
	 * calling thread for up to a few seconds: call it from an executor, not from a request.
	 */
	default EmailResult sendNow(EmailMessage message) {
		EmailResult result = deliver(message);
		for (Duration pause : RETRY_PAUSES) {
			if (!result.retryable()) {
				return result;
			}
			try {
				Thread.sleep(pause.toMillis());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return result;
			}
			result = deliver(message);
		}
		return result;
	}

	/** Plain-text convenience for {@link #sendNow}. */
	default void send(String to, String subject, String text) {
		sendNow(new EmailMessage(to, subject, text, null, null));
	}

	/**
	 * False when outbound e-mail is not set up on this instance ({@code provider = none}, or SMTP without a host): {@link #deliver}
	 * would not send. Clients and optional channels check it so they never pretend that an e-mail was or could be sent.
	 */
	default boolean configured() {
		return true;
	}

}
