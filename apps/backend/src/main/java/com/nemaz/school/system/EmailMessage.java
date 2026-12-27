package com.nemaz.school.system;

/**
 * One e-mail ready to send: a plain-text part (always) and an optional HTML part. {@code reference} is an opaque id the provider
 * echoes back (the outbox row id, or a random one): never a code, a token or an address. The text may hold a one-time code or an
 * invitation link, so the record never prints itself.
 */
public record EmailMessage(String to, String subject, String text, String html, String reference) {

	@Override
	public String toString() {
		return "EmailMessage[redacted]";
	}

}
