package com.nemaz.school.system.email;

import com.nemaz.school.common.security.Masking;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * SMTP through {@code JavaMailSender} ({@code spring.mail.host}): the local Mailpit only. The deployed profiles refuse
 * {@code school.mail.provider=smtp}. Without a host the message is not sent and {@link #configured()} is false.
 */
final class SmtpTransport implements EmailTransport {

	private static final Logger log = LoggerFactory.getLogger(SmtpTransport.class);

	private final ObjectProvider<JavaMailSender> mail;

	private final EmailAddresses.Sender from;

	SmtpTransport(ObjectProvider<JavaMailSender> mail, EmailProperties props) {
		this.mail = mail;
		this.from = EmailAddresses.parseSender(props.from())
			.orElseThrow(() -> new IllegalStateException("school.mail.from is not a valid sender address"));
	}

	@Override
	public boolean configured() {
		return this.mail.getIfAvailable() != null;
	}

	@Override
	public EmailResult deliver(EmailMessage message) {
		JavaMailSender sender = this.mail.getIfAvailable();
		if (sender == null) {
			log.warn("Email delivery is not configured (spring.mail.host); message to {} dropped", Masking.email(message.to()));
			return EmailResult.notConfigured();
		}
		try {
			MimeMessage mime = sender.createMimeMessage();
			MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
			helper.setFrom(this.from.address(), this.from.name());
			helper.setTo(message.to());
			helper.setSubject(message.subject());
			if (message.html() != null) {
				helper.setText(message.text(), message.html());
			}
			else {
				helper.setText(message.text(), false);
			}
			sender.send(mime);
			return EmailResult.sent(null);
		}
		catch (MailParseException ex) {
			return EmailResult.rejectedMessage("smtp_parse");
		}
		catch (MailException | jakarta.mail.MessagingException | java.io.UnsupportedEncodingException ex) {
			log.warn("Email to {} could not be sent ({})", Masking.email(message.to()), ex.getClass().getSimpleName());
			return EmailResult.transientFailure("smtp_error");
		}
	}

}
