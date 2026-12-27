package com.nemaz.school.system.email;

import java.util.Locale;

import com.nemaz.school.system.EmailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * Selects the e-mail provider from {@code school.mail.provider}: {@code zeptomail} (needs {@code school.mail.zeptomail.token}),
 * {@code smtp} (the local Mailpit; {@code DeploymentConfigValidator} refuses it in deployed profiles) or {@code none} (also what a
 * blank value means). An unknown value stops the start: a typo must not silently switch e-mail off.
 */
@Configuration(proxyBeanMethods = false)
class MailConfig {

	private static final Logger log = LoggerFactory.getLogger(MailConfig.class);

	@Bean
	EmailTransport emailTransport(EmailProperties props, JsonMapper json, ObjectProvider<JavaMailSender> mail) {
		String provider = props.provider().trim().toLowerCase(Locale.ROOT);
		switch (provider) {
			case "zeptomail" -> {
				if (props.zeptomail().token().isBlank()) {
					throw new IllegalStateException(
							"school.mail.provider=zeptomail needs school.mail.zeptomail.token (SCHOOL_MAIL_ZEPTOMAIL_TOKEN)");
				}
				return new ZeptoMailTransport(props, json);
			}
			case "smtp" -> {
				return new SmtpTransport(mail, props);
			}
			case "", "none" -> {
				log.warn("Outbound e-mail is switched off (school.mail.provider is {}): e-mail sign-in and e-mail invitations are not offered",
						provider.isEmpty() ? "blank" : "none");
				return new NoEmailTransport();
			}
			default -> throw new IllegalStateException(
					"Unknown school.mail.provider (SCHOOL_MAIL_PROVIDER); supported: zeptomail, smtp, none");
		}
	}

	@Bean
	EmailSender emailSender(EmailTransport transport, EmailSuppressions suppressions) {
		return new DefaultEmailSender(transport, suppressions);
	}

}
