package com.nemaz.school.tutoring.application;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Regular expressions that platform finance types (a payout method's account pattern) run with a <b>step budget</b>: the input is read
 * through a {@link CharSequence} that counts every character access and gives up after {@link #BUDGET}, so a pattern with catastrophic
 * backtracking (for example {@code (a+)+b}) can cost no more than that, whatever it is matched against. A pattern is also checked when it
 * is saved ({@link #acceptable}): it compiles, it is at most 200 characters and it stays within the budget on adversarial samples.
 */
final class BoundedRegex {

	/** Character reads allowed for one match (inputs are at most 34 characters: an honest pattern needs a few hundred). */
	static final int BUDGET = 50_000;

	static final int MAX_PATTERN = 200;

	private BoundedRegex() {
	}

	/** Thrown when a match ran out of its budget. */
	static final class BudgetExceeded extends RuntimeException {

		BudgetExceeded() {
			super("regular expression budget exceeded", null, false, false);
		}

	}

	private static final class Counted implements CharSequence {

		private final CharSequence text;

		private final int[] steps;

		Counted(CharSequence text, int[] steps) {
			this.text = text;
			this.steps = steps;
		}

		@Override
		public int length() {
			return this.text.length();
		}

		@Override
		public char charAt(int index) {
			if (++this.steps[0] > BUDGET) {
				throw new BudgetExceeded();
			}
			return this.text.charAt(index);
		}

		@Override
		public CharSequence subSequence(int start, int end) {
			return new Counted(this.text.subSequence(start, end), this.steps);
		}

		@Override
		public String toString() {
			return this.text.toString();
		}

	}

	/** Whether the whole input matches; a match that ran out of its budget throws {@link BudgetExceeded}. */
	static boolean matches(Pattern pattern, String input) {
		return pattern.matcher(new Counted(input, new int[1])).matches();
	}

	/** Whether a pattern may be saved: compiles, is short, and stays inside the budget on long adversarial inputs. */
	static boolean acceptable(String pattern) {
		if (pattern == null || pattern.length() > MAX_PATTERN) {
			return false;
		}
		Pattern compiled;
		try {
			compiled = Pattern.compile(pattern);
		}
		catch (PatternSyntaxException ex) {
			return false;
		}
		for (String sample : new String[] { "0".repeat(34), "A".repeat(34), "0A".repeat(17), "0".repeat(33) + "!", "A".repeat(33) + "!", "" }) {
			try {
				matches(compiled, sample);
			}
			catch (BudgetExceeded ex) {
				return false;
			}
		}
		return true;
	}

}
