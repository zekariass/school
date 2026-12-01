package com.nemaz.school.identity.application;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.identity.domain.User;

import org.springframework.stereotype.Component;

/**
 * The rules every new password follows (a user's own change and an administrator's initial password alike; ASVS V2.1).
 * Refusals are 400 with a stable code and never echo the password:
 * <ul>
 * <li>{@code password.too_weak} (argument: the minimum): fewer than {@value #MIN_LENGTH} characters;</li>
 * <li>{@code password.too_long} (argument: the maximum): more than {@value #MAX_LENGTH} characters;</li>
 * <li>{@code password.too_common}: found in the bundled list of common passwords ({@code identity/common-passwords.txt}),
 * also after removing digits and symbols padded at either end and undoing common character swaps ({@code P@ssw0rd2024!}
 * is {@code password}), or made of one short unit repeated, a run of consecutive characters or a keyboard row, or fewer
 * than {@value #MIN_DISTINCT} different characters;</li>
 * <li>{@code password.contains_personal_info}: contains the account's username, the local part of its e-mail address, the
 * last digits of its phone number or one of its names (each when known and at least {@value #MIN_PERSONAL} characters
 * long), compared without case, spaces or punctuation.</li>
 * </ul>
 * There is no rule about character classes (NIST SP 800-63B): length and the denylist do the work. The list holds base
 * forms only, so the file stays small; no network lookup is made.
 */
@Component
class PasswordPolicy {

	static final int MIN_LENGTH = 12;

	static final int MAX_LENGTH = PasswordSignInService.MAX_PASSWORD_LENGTH;

	static final int MIN_DISTINCT = 5;

	static final int MIN_PERSONAL = 4;

	/** Trailing phone digits compared with the password (the subscriber part of most national numbers). */
	static final int PHONE_DIGITS = 7;

	static final String RESOURCE = "identity/common-passwords.txt";

	private static final List<String> KEYBOARD_ROWS = List.of("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm",
			"qwertzuiop", "azertyuiop", "qazwsxedcrfvtgbyhnujmikolp", "1qaz2wsx3edc4rfv5tgb6yhn7ujm8ik9ol0p",
			"abcdefghijklmnopqrstuvwxyz");

	private final Set<String> common;

	PasswordPolicy() {
		this.common = load();
	}

	/** Checks {@code password} for {@code user} (null when the account is not known yet). */
	void validate(String password, User user) {
		if (password == null || password.length() < MIN_LENGTH) {
			throw ApiException.badRequest("password.too_weak", MIN_LENGTH);
		}
		if (password.length() > MAX_LENGTH) {
			throw ApiException.badRequest("password.too_long", MAX_LENGTH);
		}
		if (isCommon(password)) {
			throw ApiException.badRequest("password.too_common");
		}
		if (user != null && containsPersonalInfo(password, user)) {
			throw ApiException.badRequest("password.contains_personal_info");
		}
	}

	int size() {
		return this.common.size();
	}

	boolean isCommon(String password) {
		String lower = password.toLowerCase(Locale.ROOT);
		if (this.common.contains(lower) || lower.codePoints().distinct().count() < MIN_DISTINCT || repeated(lower)
				|| sequential(lower) || keyboard(lower)) {
			return true;
		}
		for (String candidate : variants(lower)) {
			if (candidate.length() >= 3 && (this.common.contains(candidate) || repeated(candidate) || sequential(candidate)
					|| keyboard(candidate))) {
				return true;
			}
		}
		return false;
	}

	boolean containsPersonalInfo(String password, User user) {
		String folded = fold(password);
		List<String> parts = new ArrayList<>();
		parts.add(user.getUsername());
		parts.add(user.getGivenName());
		parts.add(user.getFamilyName());
		parts.add(user.getMiddleName());
		if (user.getDisplayName() != null) {
			parts.addAll(List.of(user.getDisplayName().split("\\s+")));
		}
		if (user.getEmail() != null) {
			parts.add(user.getEmail().substring(0, Math.max(0, user.getEmail().indexOf('@'))));
		}
		for (String part : parts) {
			String token = (part != null) ? fold(part) : "";
			if (token.length() >= MIN_PERSONAL && folded.contains(token)) {
				return true;
			}
		}
		String phone = (user.getPhoneE164() != null) ? user.getPhoneE164().replaceAll("\\D", "") : "";
		if (phone.length() >= PHONE_DIGITS) {
			String digits = password.replaceAll("\\D", "");
			return digits.contains(phone.substring(phone.length() - PHONE_DIGITS));
		}
		return false;
	}

	/** The password without padding of digits and symbols, and with common swaps undone. */
	private static Set<String> variants(String lower) {
		Set<String> out = new HashSet<>();
		String stripped = stripPadding(lower);
		out.add(stripped);
		out.add(lower.replaceAll("[^a-z0-9]", ""));
		for (String base : List.of(lower, stripped)) {
			String swapped = unleet(base, 'i');
			out.add(swapped);
			out.add(stripPadding(swapped));
			out.add(swapped.replaceAll("[^a-z]", ""));
			String swappedL = unleet(base, 'l');
			out.add(swappedL);
			out.add(stripPadding(swappedL));
		}
		out.remove(lower);
		return out;
	}

	private static String stripPadding(String value) {
		return value.replaceAll("^[^a-z]+", "").replaceAll("[^a-z]+$", "");
	}

	private static String unleet(String value, char one) {
		StringBuilder out = new StringBuilder(value.length());
		for (char c : value.toCharArray()) {
			out.append(switch (c) {
				case '0' -> 'o';
				case '1' -> one;
				case '3' -> 'e';
				case '4', '@' -> 'a';
				case '5', '$' -> 's';
				case '7' -> 't';
				case '!' -> 'i';
				default -> c;
			});
		}
		return out.toString();
	}

	/** One unit of at most a third of the length, repeated ("abcabcabcabc", "121212121212"). */
	private static boolean repeated(String value) {
		int n = value.length();
		for (int unit = 1; unit <= n / 3; unit++) {
			if (n % unit == 0 && value.substring(0, unit).repeat(n / unit).equals(value)) {
				return true;
			}
		}
		return false;
	}

	/** Every character one more (or one less) than the one before ("abcdefghijkl", "987654321098"). */
	private static boolean sequential(String value) {
		if (value.length() < 3) {
			return false;
		}
		int step = value.charAt(1) - value.charAt(0);
		if (step != 1 && step != -1) {
			return false;
		}
		for (int i = 2; i < value.length(); i++) {
			int d = value.charAt(i) - value.charAt(i - 1);
			if (d != step && !(Character.isDigit(value.charAt(i)) && Math.abs(d) == 9)) {
				return false;
			}
		}
		return true;
	}

	/** A run along one keyboard row or the alphabet, in either direction and wrapping ("poiuytrewqpo", "asdfgh"). */
	private static boolean keyboard(String value) {
		for (String row : KEYBOARD_ROWS) {
			String twice = row + row;
			String reversed = new StringBuilder(twice).reverse().toString();
			if (value.length() >= 3 && (twice.contains(value) || reversed.contains(value))) {
				return true;
			}
		}
		return false;
	}

	/** Lower case, accents removed, only letters and digits (any script). */
	static String fold(String value) {
		String decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
		return decomposed.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
	}

	private static Set<String> load() {
		Set<String> words = new HashSet<>();
		try (InputStream in = PasswordPolicy.class.getClassLoader().getResourceAsStream(RESOURCE)) {
			if (in == null) {
				throw new IllegalStateException("Missing resource " + RESOURCE);
			}
			BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			String line;
			while ((line = reader.readLine()) != null) {
				String word = line.strip().toLowerCase(Locale.ROOT);
				if (!word.isEmpty() && !word.startsWith("#")) {
					words.add(word);
				}
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return Set.copyOf(words);
	}

}
