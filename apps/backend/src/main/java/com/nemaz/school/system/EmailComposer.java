package com.nemaz.school.system;

import java.util.List;
import java.util.Locale;

/**
 * Builds an {@link EmailMessage} from a template: subject and body from the message bundles in {@code locale}, a plain-text part
 * with a footer, and a simple HTML part (inline styles, no remote images, no tracking) in which every value is escaped.
 */
public interface EmailComposer {

	EmailMessage compose(EmailTemplate template, String to, List<String> args, Locale locale);

}
