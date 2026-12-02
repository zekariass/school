package com.nemaz.school.payments.domain;

/**
 * A webhook that is not a correctly signed, fresh, well-formed notice. The message is the reason code only (never a header, a
 * signature or any part of the body), and there is no cause: a JSON parser's exception can quote the body.
 */
public class InvalidWebhookException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final Reason reason;

	public InvalidWebhookException(Reason reason) {
		super(reason.name(), null, false, false);
		this.reason = reason;
	}

	public Reason reason() {
		return this.reason;
	}

	/** Why a webhook was refused (logged as a code). */
	public enum Reason {

		/** No signature header, or one in the wrong shape. */
		SIGNATURE_MISSING,
		/** The signature does not match the body. */
		SIGNATURE_MISMATCH,
		/** The signed timestamp is outside the tolerance (a replay of an old notice). */
		STALE,
		/** Signed correctly but not a notice we understand. */
		MALFORMED

	}

}
