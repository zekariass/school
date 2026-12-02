package com.nemaz.school.people.application;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;

/**
 * A school's student number format (Database_Design §4.35): an optional prefix, the two-digit admission year, the sequence padded
 * to {@code seqWidth} digits and an optional check digit, written {@code PREFIX/YY/00042-7}. The check digit is the Luhn digit of
 * the digits of the year and the sequence (the prefix is not part of it): a mistyped or transposed number fails
 * {@link #checkDigitValid}. Pure: no database, no clock.
 */
public record StudentNumberFormat(UUID id, UUID schoolId, UUID campusId, String prefix, boolean includeYear, int seqWidth,
		boolean checkDigit, ResetPolicy resetPolicy, boolean active) {

	public enum ResetPolicy {

		NEVER, YEARLY

	}

	/** The counter row of the number: the campus (or the whole school) and the year (or ALL). */
	public String scopeKey(int year) {
		String campus = (this.campusId != null) ? this.campusId.toString() : "SCHOOL";
		return campus + ":" + ((this.resetPolicy == ResetPolicy.YEARLY) ? String.format("%04d", year) : "ALL");
	}

	/** The largest sequence the width holds. */
	public long maxSequence() {
		return (long) Math.pow(10, this.seqWidth) - 1;
	}

	/** The number of sequence {@code seq} for a student admitted in {@code year}; 409 {@code student_number.sequence_exhausted} past the width. */
	public String render(int year, long seq) {
		if (seq < 1 || seq > maxSequence()) {
			throw ApiException.conflict("student_number.sequence_exhausted");
		}
		List<String> parts = new ArrayList<>();
		if (!this.prefix.isEmpty()) {
			parts.add(this.prefix);
		}
		String digits = "";
		if (this.includeYear) {
			String yy = String.format("%02d", Math.floorMod(year, 100));
			parts.add(yy);
			digits += yy;
		}
		String padded = String.format("%0" + this.seqWidth + "d", seq);
		parts.add(padded);
		digits += padded;
		String number = String.join("/", parts);
		return this.checkDigit ? number + "-" + luhnDigit(digits) : number;
	}

	/** The Luhn check digit of a string of digits (the digit that makes {@code payload + digit} pass the Luhn test). */
	public static int luhnDigit(String payload) {
		int sum = 0;
		boolean doubleIt = true;
		for (int i = payload.length() - 1; i >= 0; i--) {
			int d = payload.charAt(i) - '0';
			if (d < 0 || d > 9) {
				throw new IllegalArgumentException("digits only");
			}
			if (doubleIt) {
				d *= 2;
				if (d > 9) {
					d -= 9;
				}
			}
			sum += d;
			doubleIt = !doubleIt;
		}
		return (10 - (sum % 10)) % 10;
	}

	/**
	 * Whether a number written in this format ends in the right check digit for its year and sequence (always true for a format
	 * without a check digit). For typed numbers: a mistyped or transposed digit fails.
	 */
	public boolean checkDigitValid(String number) {
		if (!this.checkDigit) {
			return true;
		}
		if (number == null || number.length() < 3 || number.charAt(number.length() - 2) != '-') {
			return false;
		}
		String[] groups = number.substring(0, number.length() - 2).split("/");
		int wanted = this.includeYear ? 2 : 1;
		if (groups.length < wanted) {
			return false;
		}
		StringBuilder digits = new StringBuilder();
		for (int i = groups.length - wanted; i < groups.length; i++) {
			if (groups[i].isEmpty() || !groups[i].chars().allMatch((c) -> c >= '0' && c <= '9')) {
				return false;
			}
			digits.append(groups[i]);
		}
		char check = number.charAt(number.length() - 1);
		return check >= '0' && check <= '9' && luhnDigit(digits.toString()) == check - '0';
	}

}
