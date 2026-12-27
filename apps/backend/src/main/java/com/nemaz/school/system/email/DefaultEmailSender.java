package com.nemaz.school.system.email;

import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import com.nemaz.school.system.EmailSender;

/**
 * The application's {@link EmailSender}: the configured transport, plus the memory of addresses a provider refused. A secret sent
 * with {@link #sendNow} to an address the provider calls invalid is recorded as undeliverable, so the queued e-mails (which check
 * the list) stop too; the code itself is still attempted for an address on the list (a mailbox may have been fixed).
 */
final class DefaultEmailSender implements EmailSender {

	private final EmailTransport transport;

	private final EmailSuppressions suppressions;

	DefaultEmailSender(EmailTransport transport, EmailSuppressions suppressions) {
		this.transport = transport;
		this.suppressions = suppressions;
	}

	@Override
	public EmailResult deliver(EmailMessage message) {
		try {
			return this.transport.deliver(message);
		}
		catch (RuntimeException ex) {
			return EmailResult.transientFailure("exception_" + ex.getClass().getSimpleName());
		}
	}

	@Override
	public EmailResult sendNow(EmailMessage message) {
		EmailResult result = EmailSender.super.sendNow(message);
		if (result.outcome() == EmailResult.Outcome.REJECTED_ADDRESS) {
			this.suppressions.record(message.to(), EmailSuppressions.Reason.INVALID_ADDRESS, EmailSuppressions.Source.SEND);
		}
		return result;
	}

	@Override
	public boolean configured() {
		return this.transport.configured();
	}

}
