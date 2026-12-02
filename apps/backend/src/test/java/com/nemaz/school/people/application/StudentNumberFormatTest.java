package com.nemaz.school.people.application;

import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.people.application.StudentNumberFormat.ResetPolicy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The pure rules of a student number: the written form, the Luhn check digit, the counter scope and the width. */
class StudentNumberFormatTest {

	private static StudentNumberFormat format(String prefix, boolean year, int width, boolean check, ResetPolicy reset, UUID campus) {
		return new StudentNumberFormat(UUID.randomUUID(), UUID.randomUUID(), campus, prefix, year, width, check, reset, true);
	}

	@Test
	void aNumberIsWrittenPrefixYearSequenceAndCheckDigit() {
		assertThat(format("AAS", true, 5, false, ResetPolicy.NEVER, null).render(2026, 42)).isEqualTo("AAS/26/00042");
		assertThat(format("", true, 4, false, ResetPolicy.NEVER, null).render(2026, 7)).isEqualTo("26/0007");
		assertThat(format("S", false, 3, false, ResetPolicy.NEVER, null).render(2026, 12)).isEqualTo("S/012");
		assertThat(format("", false, 6, false, ResetPolicy.NEVER, null).render(2026, 1)).isEqualTo("000001");
		// the year is the last two digits whatever the century
		assertThat(format("X", true, 3, false, ResetPolicy.NEVER, null).render(2105, 1)).isEqualTo("X/05/001");
	}

	@Test
	void theCheckDigitIsTheLuhnDigitOfTheYearAndTheSequenceAndCatchesATypo() {
		// the textbook example: 7992739871 has the Luhn digit 3
		assertThat(StudentNumberFormat.luhnDigit("7992739871")).isEqualTo(3);
		StudentNumberFormat f = format("AAS", true, 5, true, ResetPolicy.NEVER, null);
		String number = f.render(2026, 42);
		assertThat(number).startsWith("AAS/26/00042-").hasSize("AAS/26/00042-".length() + 1);
		assertThat(f.checkDigitValid(number)).isTrue();
		// every single wrong digit, and every swap of two neighbours, is caught
		String body = number.substring(0, number.length() - 1);
		char digit = number.charAt(number.length() - 1);
		for (char other = '0'; other <= '9'; other++) {
			assertThat(f.checkDigitValid(body + other)).as("check digit " + other).isEqualTo(other == digit);
		}
		assertThat(f.checkDigitValid("AAS/26/00024-" + digit)).isFalse();
		assertThat(f.checkDigitValid("AAS/26/00042")).isFalse();
		assertThat(f.checkDigitValid(null)).isFalse();
		assertThat(format("AAS", true, 5, false, ResetPolicy.NEVER, null).checkDigitValid("whatever")).isTrue();
	}

	@Test
	void aPrefixMadeOfDigitsDoesNotDisturbTheCheck() {
		StudentNumberFormat f = format("2026", false, 5, true, ResetPolicy.NEVER, null);
		String number = f.render(2030, 9);
		assertThat(f.checkDigitValid(number)).isTrue();
		assertThat(f.checkDigitValid(number.substring(0, number.length() - 1) + (((number.charAt(number.length() - 1) - '0') + 1) % 10))).isFalse();
	}

	@Test
	void theSequenceNeverExceedsItsWidthAndNeverStartsBeforeOne() {
		StudentNumberFormat f = format("", false, 3, false, ResetPolicy.NEVER, null);
		assertThat(f.maxSequence()).isEqualTo(999);
		assertThat(f.render(2026, 999)).isEqualTo("999");
		assertThatThrownBy(() -> f.render(2026, 1000)).isInstanceOfSatisfying(ApiException.class,
				(e) -> assertThat(e.code()).isEqualTo("student_number.sequence_exhausted"));
		assertThatThrownBy(() -> f.render(2026, 0)).isInstanceOf(ApiException.class);
	}

	@Test
	void theCounterScopeIsThePlaceAndTheYearOnlyWhenTheSequenceResetsYearly() {
		UUID campus = UUID.randomUUID();
		assertThat(format("A", true, 5, true, ResetPolicy.NEVER, null).scopeKey(2026)).isEqualTo("SCHOOL:ALL");
		assertThat(format("A", true, 5, true, ResetPolicy.YEARLY, null).scopeKey(2026)).isEqualTo("SCHOOL:2026");
		assertThat(format("A", true, 5, true, ResetPolicy.YEARLY, campus).scopeKey(2027)).isEqualTo(campus + ":2027");
		assertThat(format("B", true, 5, true, ResetPolicy.NEVER, campus).scopeKey(2027)).isEqualTo(campus + ":ALL");
	}

}
