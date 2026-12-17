package com.nemaz.school.tutors.application;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The expiry date of a verification document (U-62): the issue date plus the validity in calendar months, counting until the day it falls on. */
class DocumentDatesTest {

	@Test
	void theExpiryIsTheIssueDatePlusCalendarMonths() {
		assertThat(DocumentDates.expiry(LocalDate.of(2026, 1, 15), 12)).isEqualTo(LocalDate.of(2027, 1, 15));
		assertThat(DocumentDates.expiry(LocalDate.of(2026, 3, 1), 6)).isEqualTo(LocalDate.of(2026, 9, 1));
		// the end of a month never overflows into the next one
		assertThat(DocumentDates.expiry(LocalDate.of(2026, 8, 31), 6)).isEqualTo(LocalDate.of(2027, 2, 28));
		assertThat(DocumentDates.expiry(LocalDate.of(2028, 2, 29), 12)).isEqualTo(LocalDate.of(2029, 2, 28));
		assertThat(DocumentDates.expiry(LocalDate.of(2026, 1, 31), 1)).isEqualTo(LocalDate.of(2026, 2, 28));
	}

	@Test
	void aDocumentCountsUntilTheDayItExpiresAndNotOnIt() {
		LocalDate expires = LocalDate.of(2027, 1, 15);
		assertThat(DocumentDates.expired(LocalDate.of(2027, 1, 14), expires)).isFalse();
		assertThat(DocumentDates.expired(LocalDate.of(2027, 1, 15), expires)).isTrue();
		assertThat(DocumentDates.expired(LocalDate.of(2027, 6, 1), expires)).isTrue();
		// a document without an expiry date never expires
		assertThat(DocumentDates.expired(LocalDate.of(2099, 1, 1), null)).isFalse();
	}

	@Test
	void theDaysLeftCountWholeDays() {
		LocalDate expires = LocalDate.of(2027, 1, 15);
		assertThat(DocumentDates.daysLeft(LocalDate.of(2026, 12, 16), expires)).isEqualTo(30);
		assertThat(DocumentDates.daysLeft(LocalDate.of(2027, 1, 8), expires)).isEqualTo(7);
		assertThat(DocumentDates.daysLeft(LocalDate.of(2027, 1, 15), expires)).isZero();
		assertThat(DocumentDates.daysLeft(LocalDate.of(2027, 1, 20), expires)).isEqualTo(-5);
	}

}
