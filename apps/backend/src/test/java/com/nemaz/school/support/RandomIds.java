package com.nemaz.school.support;

import java.util.regex.Pattern;

/**
 * For checks that a short number or code of a child's data is not in a text: ids and instants are random digits that may hold
 * the same characters by chance, so they are taken out before looking.
 */
public final class RandomIds {

	private static final Pattern RANDOM = Pattern.compile(
			"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?(?:Z|[+-]\\d{2}(?::?\\d{2})?)?");

	private RandomIds() {
	}

	public static String removed(Object text) {
		return RANDOM.matcher(String.valueOf(text)).replaceAll("#");
	}

}
