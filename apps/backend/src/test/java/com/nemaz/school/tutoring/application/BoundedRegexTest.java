package com.nemaz.school.tutoring.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** A payout method's account pattern is typed by finance: matching it costs a bounded number of steps, and a pattern that backtracks is refused. */
class BoundedRegexTest {

	@Test
	void honestPatternsPassAndCatastrophicOnesAreRefused() {
		assertThat(BoundedRegex.acceptable("^[0-9]{13}$")).isTrue();
		assertThat(BoundedRegex.acceptable("^(1000|2000)[0-9]{9}$")).isTrue();
		assertThat(BoundedRegex.acceptable("^((0+)*)*1$")).isFalse();
		assertThat(BoundedRegex.acceptable("^(0{1,22}){1,22}1$")).isFalse();
		assertThat(BoundedRegex.acceptable("^[0-9")).isFalse();
		assertThat(BoundedRegex.acceptable("x".repeat(201))).isFalse();
	}

	@Test
	void aMatchStopsAtItsBudget() {
		assertThat(BoundedRegex.matches(Pattern.compile("^[0-9]{10,16}$"), "1234567890")).isTrue();
		assertThatThrownBy(() -> BoundedRegex.matches(Pattern.compile("^((0+)*)*1$"), "0".repeat(30) + "!"))
			.isInstanceOf(BoundedRegex.BudgetExceeded.class);
	}

}
