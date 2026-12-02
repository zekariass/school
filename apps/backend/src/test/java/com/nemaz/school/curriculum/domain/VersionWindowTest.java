package com.nemaz.school.curriculum.domain;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** When a curriculum version is in force: ACTIVE and between its effective dates, both ends inclusive, an empty end open. */
class VersionWindowTest {

	private static final LocalDate FROM = LocalDate.of(2027, 9, 1);

	private static final LocalDate TO = LocalDate.of(2028, 6, 30);

	@Test
	void bothEndsAreInclusive() {
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, TO, FROM)).isTrue();
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, TO, TO)).isTrue();
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, TO, LocalDate.of(2028, 1, 1))).isTrue();
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, TO, FROM.minusDays(1))).isFalse();
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, TO, TO.plusDays(1))).isFalse();
	}

	@Test
	void anEmptyEndIsOpen() {
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, null, LocalDate.of(2100, 1, 1))).isTrue();
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, null, FROM.minusDays(1))).isFalse();
	}

	@Test
	void onlyAnActiveVersionIsInForce() {
		assertThat(VersionWindow.effectiveOn("DRAFT", FROM, TO, FROM)).isFalse();
		assertThat(VersionWindow.effectiveOn("RETIRED", FROM, TO, FROM)).isFalse();
		assertThat(VersionWindow.effectiveOn("ACTIVE", FROM, FROM, FROM)).isTrue();
	}

}
