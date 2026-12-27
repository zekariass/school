package com.nemaz.school.system;

/**
 * What one delivery attempt came to. {@code detail} is a short code (never an address, a text or a provider message).
 * <ul>
 * <li>{@link Outcome#SENT}: the provider accepted the message ({@code providerMessageId} is its request id).</li>
 * <li>{@link Outcome#TRANSIENT}: try again later (network error, timeout, 429, 5xx, a refused credential: that one also
 * needs the operator).</li>
 * <li>{@link Outcome#REJECTED_ADDRESS}: the address is not deliverable; it is recorded as undeliverable and never retried.</li>
 * <li>{@link Outcome#REJECTED_MESSAGE}: the provider refused this message for another permanent reason; retrying would not help.</li>
 * <li>{@link Outcome#NOT_CONFIGURED}: no e-mail provider is set up on this instance.</li>
 * </ul>
 */
public record EmailResult(Outcome outcome, String detail, String providerMessageId) {

	public enum Outcome {

		SENT, TRANSIENT, REJECTED_ADDRESS, REJECTED_MESSAGE, NOT_CONFIGURED

	}

	public static EmailResult sent(String providerMessageId) {
		return new EmailResult(Outcome.SENT, null, providerMessageId);
	}

	public static EmailResult transientFailure(String detail) {
		return new EmailResult(Outcome.TRANSIENT, detail, null);
	}

	public static EmailResult rejectedAddress(String detail) {
		return new EmailResult(Outcome.REJECTED_ADDRESS, detail, null);
	}

	public static EmailResult rejectedMessage(String detail) {
		return new EmailResult(Outcome.REJECTED_MESSAGE, detail, null);
	}

	public static EmailResult notConfigured() {
		return new EmailResult(Outcome.NOT_CONFIGURED, "not_configured", null);
	}

	public boolean sent() {
		return this.outcome == Outcome.SENT;
	}

	public boolean retryable() {
		return this.outcome == Outcome.TRANSIENT;
	}

}
