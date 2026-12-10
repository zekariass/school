package com.nemaz.school.classroom.domain;

import java.util.Map;

/**
 * Verifies and normalizes the notices of one provider. The signature is checked over the <b>raw</b> body before anything of it is
 * parsed; the parser's own messages (which can quote the body) never escape.
 */
public interface WebhookVerifier {

	/** The provider whose rooms the notices are about. */
	String providerCode();

	/** Whether this instance can verify notices at all (a key is pinned or the adapter is configured). */
	boolean configured();

	/**
	 * The normalized notice of a correctly signed body.
	 *
	 * @param headers lower-case header names, first value each
	 * @throws InvalidWebhookException when the signature, the event id or the body is not acceptable
	 * @throws VideoProviderException when our side cannot verify now (the provider's key cannot be fetched): the provider retries
	 */
	WebhookNotice verify(Map<String, String> headers, byte[] body);

	/** A refused notice; the reason is a code for the log, never the body or a header value. */
	final class InvalidWebhookException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		/** Why a notice was refused. */
		public enum Reason {

			MISSING_SIGNATURE, BAD_SIGNATURE, MISSING_EVENT_ID, MALFORMED

		}

		private final Reason reason;

		public InvalidWebhookException(Reason reason) {
			super(reason.name(), null, false, false);
			this.reason = reason;
		}

		public Reason reason() {
			return this.reason;
		}

	}

}
