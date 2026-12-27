package com.nemaz.school.system.email;

import java.util.List;
import java.util.Locale;

import com.nemaz.school.system.EmailComposer;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailTemplate;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/** Renders an {@link EmailTemplate} from the message bundles in the recipient's language. */
@Component
class DefaultEmailComposer implements EmailComposer {

	private static final int SUBJECT_MAX = 200;

	private final MessageSource messages;

	DefaultEmailComposer(MessageSource messages) {
		this.messages = messages;
	}

	@Override
	public EmailMessage compose(EmailTemplate template, String to, List<String> args, Locale locale) {
		Object[] values = args.stream().map((a) -> (a != null) ? a : "").toArray();
		String subject = oneLine(this.messages.getMessage(template.subjectKey(), values, locale));
		String body = this.messages.getMessage(template.bodyKey(), values, locale);
		String footer = this.messages.getMessage(template.footerKey(), null, locale);
		String brand = this.messages.getMessage("email.brand", null, "School", locale);
		return new EmailMessage(to, subject, EmailLayout.text(body, footer),
				EmailLayout.html(locale.toLanguageTag(), brand, body, footer), null);
	}

	/** A header value: no line breaks or control characters (a title must not be able to add a header), bounded. */
	static String oneLine(String subject) {
		StringBuilder out = new StringBuilder();
		boolean space = false;
		for (int i = 0; i < subject.length() && out.length() < SUBJECT_MAX; i++) {
			char c = subject.charAt(i);
			if (Character.getType(c) == Character.FORMAT) {
				// zero-width and bidirectional controls (they can make a subject read differently from what it says)
				continue;
			}
			if (Character.isISOControl(c) || Character.isWhitespace(c) || c == ' ' || c == ' ') {
				space = out.length() > 0;
				continue;
			}
			if (space) {
				out.append(' ');
				space = false;
			}
			out.append(c);
		}
		return out.toString();
	}

}
