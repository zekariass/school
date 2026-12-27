package com.nemaz.school.system.email;

import com.nemaz.school.common.security.Masking;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@code school.mail.provider=none}: sends nothing, says so ({@code configured() == false}), and never pretends otherwise. */
final class NoEmailTransport implements EmailTransport {

	private static final Logger log = LoggerFactory.getLogger(NoEmailTransport.class);

	@Override
	public boolean configured() {
		return false;
	}

	@Override
	public EmailResult deliver(EmailMessage message) {
		log.warn("Email delivery is switched off (school.mail.provider=none); message to {} dropped", Masking.email(message.to()));
		return EmailResult.notConfigured();
	}

}
