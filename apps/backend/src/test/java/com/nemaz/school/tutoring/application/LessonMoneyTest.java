package com.nemaz.school.tutoring.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import com.nemaz.school.tutoring.application.BookingModels.AgeBand;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;

import org.junit.jupiter.api.Test;

/** The pure money and state rules of individual lessons (M46, docs 5, 6.1, 6.3). */
class LessonMoneyTest {

	@Test
	void theCommissionIsRoundedHalfUpInIntegerArithmetic() {
		assertThat(LessonMoney.commission(35_000, 1500)).isEqualTo(5_250);
		assertThat(LessonMoney.tutorNet(35_000, 1500)).isEqualTo(29_750);
		// 333 x 15 % = 49.95 -> 50; 1 x 15 % = 0.15 -> 0; 3 x 50 % = 1.5 -> 2 (half up); 1 x 50 % = 0.5 -> 1
		assertThat(LessonMoney.commission(333, 1500)).isEqualTo(50);
		assertThat(LessonMoney.commission(1, 1500)).isZero();
		assertThat(LessonMoney.commission(3, 5000)).isEqualTo(2);
		assertThat(LessonMoney.commission(1, 5000)).isEqualTo(1);
		assertThat(LessonMoney.commission(9_999, 1)).isEqualTo(1);
		assertThat(LessonMoney.commission(4_999, 1)).isZero();
		// no commission, all of it, and the largest price of a service at the highest rate stay exact
		assertThat(LessonMoney.commission(35_000, 0)).isZero();
		assertThat(LessonMoney.tutorNet(35_000, 0)).isEqualTo(35_000);
		assertThat(LessonMoney.commission(35_000, 10_000)).isEqualTo(35_000);
		assertThat(LessonMoney.commission(1_000_000_000_000L, 5000)).isEqualTo(500_000_000_000L);
		// the commission and the net always add up to what was kept
		for (long kept = 0; kept < 2_000; kept += 7) {
			for (int bps : new int[] { 0, 1, 999, 1500, 3333, 5000 }) {
				assertThat(LessonMoney.commission(kept, bps) + LessonMoney.tutorNet(kept, bps)).isEqualTo(kept);
				assertThat(LessonMoney.commission(kept, bps)).isBetween(0L, kept);
			}
		}
		assertThatThrownBy(() -> LessonMoney.commission(-1, 1500)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> LessonMoney.commission(1, 10_001)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void theFreeCancellationWindowCountsRealHoursNotTheTutorsWallClock() {
		ZoneId berlin = ZoneId.of("Europe/Berlin");
		// a lesson at 10:00 on Sunday 28 March 2027, the night the clocks go forward (02:00 -> 03:00)
		Instant start = LocalDateTime.of(2027, 3, 28, 10, 0).atZone(berlin).toInstant();
		Instant freeUntil = LessonMoney.cancelFreeUntil(start, 24);
		// 24 real hours before is 09:00 on Saturday by the wall clock
		assertThat(freeUntil.atZone(berlin).toLocalDateTime()).isEqualTo(LocalDateTime.of(2027, 3, 27, 9, 0));
		assertThat(LessonMoney.familyMayCancel(freeUntil, start, 24)).isTrue();
		assertThat(LessonMoney.familyMayCancel(freeUntil.plusSeconds(1), start, 24)).isFalse();
		// 10:00 on Saturday by the wall clock is only 23 real hours before: not free
		assertThat(LessonMoney.familyMayCancel(LocalDateTime.of(2027, 3, 27, 10, 0).atZone(berlin).toInstant(), start, 24)).isFalse();
		// a window of zero hours is free until the start
		assertThat(LessonMoney.familyMayCancel(start, start, 0)).isTrue();
	}

	@Test
	void theMovesAreExactlyThoseOfTheStateDiagram() {
		assertThat(LessonMoney.mayMove(BookingStatus.HELD, BookingStatus.CONFIRMED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.HELD, BookingStatus.EXPIRED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.EXPIRED, BookingStatus.CONFIRMED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.EXPIRED, BookingStatus.REFUNDED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.CONFIRMED, BookingStatus.CANCELLED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.CANCELLED, BookingStatus.REFUNDED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.COMPLETED, BookingStatus.DISPUTED)).isTrue();
		assertThat(LessonMoney.mayMove(BookingStatus.DISPUTED, BookingStatus.COMPLETED)).isTrue();
		// forbidden: a hold never becomes a lesson without money, nothing comes back from REFUNDED, a cancelled lesson is not completed
		assertThat(LessonMoney.mayMove(BookingStatus.HELD, BookingStatus.IN_PROGRESS)).isFalse();
		assertThat(LessonMoney.mayMove(BookingStatus.HELD, BookingStatus.CANCELLED)).isFalse();
		assertThat(LessonMoney.mayMove(BookingStatus.CANCELLED, BookingStatus.COMPLETED)).isFalse();
		assertThat(LessonMoney.mayMove(BookingStatus.EXPIRED, BookingStatus.HELD)).isFalse();
		for (BookingStatus to : BookingStatus.values()) {
			assertThat(LessonMoney.mayMove(BookingStatus.REFUNDED, to)).isFalse();
			assertThat(LessonMoney.mayMove(to, BookingStatus.HELD)).isFalse();
		}
	}

	@Test
	void aTutorSeesAnAgeBandNeverAnAge() {
		assertThat(AgeBand.of(5, true)).isEqualTo(AgeBand.UNDER_6);
		assertThat(AgeBand.of(6, true)).isEqualTo(AgeBand.AGE_6_TO_9);
		assertThat(AgeBand.of(12, true)).isEqualTo(AgeBand.AGE_10_TO_12);
		assertThat(AgeBand.of(15, true)).isEqualTo(AgeBand.AGE_13_TO_15);
		assertThat(AgeBand.of(17, true)).isEqualTo(AgeBand.AGE_16_TO_17);
		assertThat(AgeBand.of(null, true)).isEqualTo(AgeBand.MINOR);
		assertThat(AgeBand.of(40, false)).isEqualTo(AgeBand.ADULT);
		assertThat(AgeBand.of(null, false)).isEqualTo(AgeBand.ADULT);
	}

}
