package com.nemaz.school.system.email;

import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;

/** One provider behind {@code EmailSender}: ZeptoMail, SMTP (local) or nothing. One attempt, never throws. */
interface EmailTransport {

	EmailResult deliver(EmailMessage message);

	boolean configured();

}
