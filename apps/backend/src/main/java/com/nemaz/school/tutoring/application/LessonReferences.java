package com.nemaz.school.tutoring.application;

import java.util.UUID;

/**
 * The short readable codes of a lesson and its receipt (M46b): {@code LSN-XXXX-XXXX} for a booking and {@code LRC-XXXX-XXXX} for the
 * receipt of its payment, so that a family, a tutor and operations can quote a lesson by phone or message without an id. A code is
 * <b>derived</b> from the id (the 40 low bits of the version 7 UUID, which are random, in Crockford's base 32 without the letters that
 * look like digits), so it is stable, needs no column and no counter, and is never a secret or an authority: it names nothing a person
 * could not already see, and every lookup still goes by the id. Two lessons may in theory share a code (about one in 10^12 pairs); nothing
 * relies on it being unique.
 */
public final class LessonReferences {

	private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

	private static final int CHARS = 8;

	private LessonReferences() {
	}

	/** {@code LSN-XXXX-XXXX} of a booking id (null for no id). */
	public static String booking(UUID bookingId) {
		return format("LSN", bookingId);
	}

	/** {@code LRC-XXXX-XXXX} of the payment that paid a booking (null for no payment). */
	public static String receipt(UUID paymentId) {
		return format("LRC", paymentId);
	}

	/** {@code PREFIX-XXXX-XXXX} of any id: the one derivation behind the lessons' and the group classes' ({@link GroupReferences}) codes. */
	static String code(String prefix, UUID id) {
		return format(prefix, id);
	}

	private static String format(String prefix, UUID id) {
		if (id == null) {
			return null;
		}
		long bits = id.getLeastSignificantBits() & ((1L << (5 * CHARS)) - 1);
		char[] code = new char[CHARS];
		for (int i = CHARS - 1; i >= 0; i--) {
			code[i] = ALPHABET.charAt((int) (bits & 31));
			bits >>>= 5;
		}
		return prefix + "-" + new String(code, 0, 4) + "-" + new String(code, 4, 4);
	}

}
