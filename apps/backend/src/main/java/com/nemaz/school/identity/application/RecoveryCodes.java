package com.nemaz.school.identity.application;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Recovery codes of the second factor: {@value #COUNT} per set, each ten characters of a 31-letter alphabet without look-alikes
 * (no 0/o, 1/l/i), about 49 bits, written {@code xxxxx-xxxxx}. Shown once when the set is made; only their HMAC is stored, and each
 * works once. Typing is forgiving: case, spaces and hyphens are ignored ({@link #normalize}).
 */
public final class RecoveryCodes {

	/** Codes per set. */
	public static final int COUNT = 10;

	static final String ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";

	private static final int LENGTH = 10;

	private static final Pattern NORMALIZED = Pattern.compile("^[" + ALPHABET + "]{" + LENGTH + "}$");

	private static final SecureRandom RANDOM = new SecureRandom();

	private RecoveryCodes() {
	}

	/** A new set of {@value #COUNT} distinct codes in their printed form. */
	public static List<String> newSet() {
		List<String> codes = new ArrayList<>(COUNT);
		while (codes.size() < COUNT) {
			StringBuilder code = new StringBuilder(LENGTH + 1);
			for (int i = 0; i < LENGTH; i++) {
				if (i == LENGTH / 2) {
					code.append('-');
				}
				code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
			}
			if (!codes.contains(code.toString())) {
				codes.add(code.toString());
			}
		}
		return List.copyOf(codes);
	}

	/** The canonical form of what a person typed (lower case, no spaces or hyphens), or empty when it cannot be a recovery code. */
	public static Optional<String> normalize(String typed) {
		if (typed == null || typed.length() > 32) {
			return Optional.empty();
		}
		String clean = typed.replaceAll("[\\s-]", "").toLowerCase(Locale.ROOT);
		return NORMALIZED.matcher(clean).matches() ? Optional.of(clean) : Optional.empty();
	}

}
