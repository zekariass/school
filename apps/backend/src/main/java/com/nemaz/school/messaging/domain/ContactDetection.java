package com.nemaz.school.messaging.domain;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a message of a tutor conversation looks like it contains (Messaging_Rules R14.6): a phone number, an e-mail address, a link,
 * a messenger handle or name (CONTACT) or an off-platform payment request. Such a message is delivered (contact details cannot be
 * blocked reliably) but both sides see a safety notice and it is counted for review; a first message with a link is refused. Pure and
 * deterministic: kinds only, never a copy of what matched.
 * <p>
 * The text is first normalised the way a reader sees it: NFKC (full-width letters, digits and dots become plain ones), every format
 * character removed ({@code \p{Cf}}: soft hyphens, zero-width and tag characters), and the usual spellings that hide a dot or an at
 * sign ({@code [.]}, {@code (dot)}, "dot com", {@code [at]}) written back. Separators are Unicode-aware, so no-break spaces and
 * Unicode dashes do not split a number.
 */
public final class ContactDetection {

	public enum Kind {

		PHONE, EMAIL, LINK, CONTACT, PAYMENT

	}

	private static final Pattern FORMAT = Pattern.compile("\\p{Cf}");

	private static final Pattern OBFUSCATED_DOT = Pattern.compile(
			"(?iU)\\s*[\\[\\(\\{<]\\s*(?:dot|\\.)\\s*[\\]\\)\\}>]\\s*|\\s+dot\\s+(?=\\p{L}{2,6}\\b)");

	private static final Pattern OBFUSCATED_AT = Pattern.compile("(?iU)\\s*[\\[\\(\\{<]\\s*(?:at|@)\\s*[\\]\\)\\}>]\\s*|\\s+at\\s+(?=[\\p{L}\\p{N}-]+\\.\\p{L}{2,})");

	private static final Pattern EMAIL = Pattern.compile("(?U)[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*\\.\\p{L}{2,}");

	/**
	 * A scheme, "www.", a host with a generic top-level domain, or a host followed by a path whose top-level domain is plausible (a
	 * generic one, or two lower-case letters: a country's), with a letter in the label before it. "Grade 9.Maths/Physics" is no link.
	 */
	private static final String GENERIC_TLD = "com|net|org|info|io|me|app|ly|link|co|biz|xyz|online|site|page|gl|to|cc|tv|club|shop|store|"
			+ "live|chat|social|group|team|edu|gov";

	private static final Pattern LINK = Pattern.compile("(?:\\b(?:[Hh][Tt][Tt][Pp][Ss]?|[Ff][Tt][Pp])://\\S+)|(?:\\b[Ww][Ww][Ww]\\.\\S+)"
			+ "|(?:\\b[\\p{L}\\p{N}-]{1,63}(?:\\.[\\p{L}\\p{N}-]{1,63})*\\.(?i:" + GENERIC_TLD + ")(?:/\\S*)?\\b)"
			+ "|(?:\\b[\\p{L}\\p{N}-]*\\p{L}[\\p{L}\\p{N}-]*(?:\\.[\\p{L}\\p{N}-]{1,63})*\\.(?:[a-z]{2}|" + GENERIC_TLD + ")/\\S+)",
			Pattern.UNICODE_CHARACTER_CLASS);

	/** A run of digits (any script) with Unicode spaces, dashes, dots or brackets between them, and an optional plus. */
	private static final Pattern PHONE_CANDIDATE = Pattern.compile("(?U)\\+?[\\(\\[]?\\p{Nd}(?:[\\p{Nd}\\p{Z}\\p{Pd}\\s().\\[\\]]){5,}\\p{Nd}");

	private static final int PHONE_MIN_DIGITS = 7;

	/** A handle ({@code @name}) that is not the end of an e-mail address. */
	private static final Pattern HANDLE = Pattern.compile("(?U)(?<![\\p{L}\\p{N}._%+-])@[\\p{L}\\p{N}_.]{3,}");

	/**
	 * Messenger and social network names (English and Amharic spellings): an invitation to move the conversation elsewhere. Names that
	 * are also ordinary words (imo, signal, messenger, zoom, fb, insta) count only with a qualifier ("on signal", "signal app", "zoom
	 * link", "my insta", ...).
	 */
	private static final Pattern MESSENGER = Pattern.compile("(?iU)\\b(?:telegram|whats\\s?app|viber|facebook|instagram|tiktok|snapchat|wechat|"
			+ "skype|discord)\\b"
			+ "|\\b(?:on|via|use|using|my|add\\s+me\\s+on)\\s+(?:imo|signal|messenger|zoom|fb|insta)\\b"
			+ "|\\b(?:imo|signal|messenger|zoom|fb|insta)\\s+(?:app|account|id|link|call|handle|number|me)\\b"
			+ "|ቴሌግራም|ዋትስአፕ|ዋትሳፕ|ቫይበር|ፌስቡክ|ኢንስታግራም|ቲክቶክ");

	/**
	 * Words that ask for money or an account outside the platform (English and Amharic: the languages the platform has messages
	 * for). A hint for the notice, never a verdict.
	 */
	private static final List<String> PAYMENT_TERMS = List.of("pay in advance", "advance payment", "pay first", "deposit", "bank account",
			"account number", "acct no", "transfer the money", "send money", "send the money", "mobile money", "wire transfer", "western union",
			"gift card", "bitcoin", "ክፍያ", "ሂሳብ ቁጥር", "የባንክ ሂሳብ", "ገንዘብ ላክ", "ገንዘብ ይላኩ", "አስቀድመው ይክፈሉ", "ቅድሚያ ክፍያ");

	private ContactDetection() {
	}

	/** The text as a reader sees it: NFKC, no format characters, hidden dots written back (at signs are left as written). */
	static String withoutTricks(String text) {
		String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
		normalized = FORMAT.matcher(normalized).replaceAll("");
		return OBFUSCATED_DOT.matcher(normalized).replaceAll(".");
	}

	public static Set<Kind> detect(String text) {
		Set<Kind> kinds = EnumSet.noneOf(Kind.class);
		if (text == null || text.isBlank()) {
			return kinds;
		}
		String plain = withoutTricks(text);
		// hidden at signs are written back for the address; links are looked for in the text as written (a real address aside), so
		// "me at t.me/name" is still a link
		String readable = OBFUSCATED_AT.matcher(plain).replaceAll("@");
		if (EMAIL.matcher(readable).find()) {
			kinds.add(Kind.EMAIL);
		}
		if (LINK.matcher(EMAIL.matcher(plain).replaceAll(" ")).find()) {
			kinds.add(Kind.LINK);
		}
		if (HANDLE.matcher(readable).find() || MESSENGER.matcher(readable).find()) {
			kinds.add(Kind.CONTACT);
		}
		Matcher phone = PHONE_CANDIDATE.matcher(readable);
		while (phone.find()) {
			long digits = phone.group().codePoints().filter(Character::isDigit).count();
			if (digits >= PHONE_MIN_DIGITS) {
				kinds.add(Kind.PHONE);
				break;
			}
		}
		String lower = readable.toLowerCase(Locale.ROOT);
		for (String term : PAYMENT_TERMS) {
			if (lower.contains(term)) {
				kinds.add(Kind.PAYMENT);
				break;
			}
		}
		return kinds;
	}

}
