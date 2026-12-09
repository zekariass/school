package com.nemaz.school.messaging.domain;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a message of a tutor conversation looks like it contains (Messaging_Rules R14.6): a phone number, an e-mail address, a link
 * or an off-platform payment request. Such a message is delivered (contact details cannot be blocked reliably) but both sides see a
 * safety notice and it is counted for review; a first message with a link is refused. Pure and deterministic: kinds only, never a
 * copy of what matched.
 */
public final class ContactDetection {

	public enum Kind {

		PHONE, EMAIL, LINK, PAYMENT

	}

	private static final Pattern EMAIL = Pattern.compile("[\\p{L}\\p{N}._%+-]+\\s*(?:@|\\(at\\)|\\[at\\])\\s*[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*\\.\\p{L}{2,}",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** A scheme, "www.", or a host name with a generic top-level domain (never a country's). */
	private static final Pattern LINK = Pattern.compile("(?:\\b(?:https?|ftp)://\\S+)|(?:\\bwww\\.\\S+)"
			+ "|(?:\\b[\\p{L}\\p{N}-]{1,63}(?:\\.[\\p{L}\\p{N}-]{1,63})*\\.(?:com|net|org|info|io|me|app|ly|link|co|biz|xyz|online|site|"
			+ "page|gl|to|cc|tv|club|shop|store|live|chat|social|group|team)(?:/\\S*)?\\b)",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** A run of at least seven digits (any script) that may be separated by spaces, dots, dashes or brackets, with an optional plus. */
	private static final Pattern PHONE_CANDIDATE = Pattern.compile("\\+?\\(?\\p{Nd}[\\p{Nd}\\s().\\-]{5,}\\p{Nd}");

	private static final int PHONE_MIN_DIGITS = 7;

	/**
	 * Words that ask for money or an account outside the platform (English and Amharic: the languages the platform has messages
	 * for). A hint for the notice, never a verdict.
	 */
	private static final List<String> PAYMENT_TERMS = List.of("pay in advance", "advance payment", "pay first", "deposit", "bank account",
			"account number", "acct no", "transfer the money", "send money", "send the money", "mobile money", "wire transfer", "western union",
			"gift card", "bitcoin", "ክፍያ", "ሂሳብ ቁጥር", "የባንክ ሂሳብ", "ገንዘብ ላክ", "ገንዘብ ይላኩ", "አስቀድመው ይክፈሉ", "ቅድሚያ ክፍያ");

	private ContactDetection() {
	}

	public static Set<Kind> detect(String text) {
		Set<Kind> kinds = EnumSet.noneOf(Kind.class);
		if (text == null || text.isBlank()) {
			return kinds;
		}
		if (EMAIL.matcher(text).find()) {
			kinds.add(Kind.EMAIL);
		}
		String withoutEmails = EMAIL.matcher(text).replaceAll(" ");
		if (LINK.matcher(withoutEmails).find()) {
			kinds.add(Kind.LINK);
		}
		Matcher phone = PHONE_CANDIDATE.matcher(text);
		while (phone.find()) {
			long digits = phone.group().codePoints().filter(Character::isDigit).count();
			if (digits >= PHONE_MIN_DIGITS) {
				kinds.add(Kind.PHONE);
				break;
			}
		}
		String lower = text.toLowerCase(Locale.ROOT);
		for (String term : PAYMENT_TERMS) {
			if (lower.contains(term)) {
				kinds.add(Kind.PAYMENT);
				break;
			}
		}
		return kinds;
	}

}
