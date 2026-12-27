package com.nemaz.school.system;

import java.util.List;
import java.util.UUID;

/**
 * The durable queue of e-mails that hold no secret (welcome messages, announcement and notification e-mails). {@link #enqueue}
 * writes in the caller's transaction (so a rollback sends nothing), then, after commit, a first attempt is made at once; a
 * recurring job retries with a back-off until the message is sent, refused for good, or older than
 * {@code school.mail.outbox.max-age}. Rendering happens at send time in the recipient's language.
 *
 * <p>
 * What is stored while a message is pending: the address, the template code and its arguments. Once it is final the address and
 * the arguments are cleared. Never pass a one-time code or an invitation link: a {@link EmailTemplate#secret()} template is
 * refused.
 */
public interface EmailOutbox {

	/**
	 * Queues one message. {@code dedupeKey} makes it idempotent: queuing the same key again changes nothing (an event delivered
	 * twice sends one e-mail). Returns what became of it; never throws for a bad address (that is {@link Queued#INVALID}).
	 */
	Queued enqueue(OutboxEmail email);

	/** How many e-mails of {@code template} were queued for {@code userId} in the last {@code hours} hours (for a per-person cap). */
	int recentCount(UUID userId, EmailTemplate template, int hours);

	/** Whether the address is on the undeliverable list. */
	boolean undeliverable(String address);

	enum Queued {

		/** Written; it will be sent. */
		QUEUED,
		/** The same dedupe key was queued before. */
		DUPLICATE,
		/** The address is on the undeliverable list: nothing was written. */
		UNDELIVERABLE,
		/** No e-mail provider is set up on this instance: nothing was written. */
		NOT_CONFIGURED,
		/** The address is not a plausible address: nothing was written. */
		INVALID

	}

	/**
	 * {@code userId} may be null (an address without an account). {@code args} are plain strings. {@code sourceType}/{@code sourceId}
	 * only help an operator find a row.
	 */
	record OutboxEmail(String dedupeKey, EmailTemplate template, List<String> args, String to, UUID userId, String locale,
			String sourceType, UUID sourceId) {

		@Override
		public String toString() {
			return "OutboxEmail[redacted]";
		}

	}

}
