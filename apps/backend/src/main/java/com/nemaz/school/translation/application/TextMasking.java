package com.nemaz.school.translation.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks what must not leave the platform before a text goes to a translation provider: e-mail addresses and phone-like
 * digit runs first (an address may contain a name), then every name token of the students tied to the item (whole words,
 * case-insensitive, longest first). Each is replaced by {@code [[n]]} and put back locally into the provider's answer.
 * Providers sometimes add spaces inside the brackets; {@link Masked#restore} accepts that, and reports an answer that lost a
 * placeholder (the caller treats it as a failure, so a reader never gets a translation with a child's name silently missing).
 */
public final class TextMasking {

	private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");

	private static final Pattern DIGITS = Pattern.compile("\\+?\\d[\\d\\s().-]{5,}\\d");

	private static final Pattern PLACEHOLDER = Pattern.compile("\\[\\s*\\[\\s*(\\d{1,4})\\s*]\\s*]");

	private TextMasking() {
	}

	/** The name tokens of the given full names and name parts (two characters or more), longest first. */
	public static Set<String> nameTokens(Collection<String> names) {
		Set<String> tokens = new TreeSet<>(Comparator.comparing(String::length).reversed().thenComparing(String::compareTo));
		for (String value : names) {
			if (value == null || value.isBlank()) {
				continue;
			}
			tokens.add(value.strip());
			for (String part : value.strip().split("\\s+")) {
				tokens.add(part);
			}
		}
		tokens.removeIf((t) -> t.length() < 2);
		return tokens;
	}

	/** The text with addresses, numbers and the names replaced by placeholders, and how to put them back. */
	public static Masked mask(String text, Set<String> names) {
		List<String> originals = new ArrayList<>();
		// a text that already looks like a placeholder is kept as it is (it would otherwise be confused with ours)
		String masked = replaceAll(text, PLACEHOLDER, originals);
		masked = replaceAll(masked, EMAIL, originals);
		masked = replaceAll(masked, DIGITS, originals);
		for (String name : names) {
			Pattern pattern = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}])",
					Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
			masked = replaceAll(masked, pattern, originals);
		}
		return new Masked(masked, originals);
	}

	private static String replaceAll(String text, Pattern pattern, List<String> originals) {
		Matcher matcher = pattern.matcher(text);
		StringBuilder out = new StringBuilder();
		while (matcher.find()) {
			originals.add(matcher.group());
			matcher.appendReplacement(out, Matcher.quoteReplacement("[[" + (originals.size() - 1) + "]]"));
		}
		matcher.appendTail(out);
		return out.toString();
	}

	/** A masked text: what goes to the provider and the originals (which never do). */
	public record Masked(String text, List<String> originals) {

		public Masked {
			originals = List.copyOf(originals);
		}

		/**
		 * The provider's answer with the originals put back, or null when the answer lost (or invented) a placeholder.
		 */
		public String restore(String translated) {
			if (translated == null) {
				return null;
			}
			boolean[] seen = new boolean[this.originals.size()];
			Matcher matcher = PLACEHOLDER.matcher(translated);
			StringBuilder out = new StringBuilder();
			while (matcher.find()) {
				int index = Integer.parseInt(matcher.group(1));
				if (index >= this.originals.size()) {
					return null;
				}
				seen[index] = true;
				matcher.appendReplacement(out, Matcher.quoteReplacement(this.originals.get(index)));
			}
			matcher.appendTail(out);
			for (boolean s : seen) {
				if (!s) {
					return null;
				}
			}
			return out.toString();
		}

		@Override
		public String toString() {
			return "Masked[" + this.originals.size() + " placeholders, redacted]";
		}

	}

}
