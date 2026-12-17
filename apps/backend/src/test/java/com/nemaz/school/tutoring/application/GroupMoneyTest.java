package com.nemaz.school.tutoring.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;

import org.junit.jupiter.api.Test;

/** The pure rules of group classes (M47): the weekly schedule across daylight saving, the shares, the cancellation counts and the moves. */
class GroupMoneyTest {

	@Test
	void aWeeklyTimeKeepsItsWallClockAcrossADaylightSavingChange() {
		ZoneId zone = ZoneId.of("Europe/Berlin");
		// 2026-03-29 is the spring change in that zone: Thursday 17:00 local stays 17:00 local, the instants move by an hour
		List<Instant> starts = GroupMoney.schedule(LocalDate.of(2026, 3, 19), LocalTime.of(17, 0), zone, 3);
		assertThat(starts).containsExactly(Instant.parse("2026-03-19T16:00:00Z"), Instant.parse("2026-03-26T16:00:00Z"), Instant.parse("2026-04-02T15:00:00Z"));
		// a start inside the spring-forward gap moves forward by the gap
		List<Instant> gap = GroupMoney.schedule(LocalDate.of(2026, 3, 29), LocalTime.of(2, 30), zone, 1);
		assertThat(gap).containsExactly(Instant.parse("2026-03-29T01:30:00Z"));
		// in the autumn overlap the earlier instant is used
		List<Instant> overlap = GroupMoney.schedule(LocalDate.of(2026, 10, 25), LocalTime.of(2, 30), zone, 1);
		assertThat(overlap).containsExactly(Instant.parse("2026-10-25T00:30:00Z"));
	}

	@Test
	void theSharesAreEvenWithTheRemainderOnTheLastAndAddUpExactly() {
		assertThat(GroupMoney.share(100_000, 3, 1)).isEqualTo(33_333);
		assertThat(GroupMoney.share(100_000, 3, 2)).isEqualTo(33_333);
		assertThat(GroupMoney.share(100_000, 3, 3)).isEqualTo(33_334);
		assertThat(GroupMoney.sharesAfter(100_000, 3, 0)).isEqualTo(100_000);
		assertThat(GroupMoney.sharesAfter(100_000, 3, 1)).isEqualTo(66_667);
		assertThat(GroupMoney.sharesAfter(100_000, 3, 3)).isZero();
		assertThatThrownBy(() -> GroupMoney.share(100, 3, 4)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> GroupMoney.sharesAfter(100, 3, 4)).isInstanceOf(IllegalArgumentException.class);
		// the commission is taken per share, half up, in integer arithmetic
		assertThat(LessonMoney.commission(33_333, 1500)).isEqualTo(5_000);
		assertThat(LessonMoney.commission(33_334, 1500)).isEqualTo(5_000);
	}

	@Test
	void aFamilyKeepsPaidTheSessionsThatAreTooCloseAndTheTutorRefundsWhatHasNotStarted() {
		Instant now = Instant.parse("2026-05-01T10:00:00Z");
		List<Instant> starts = List.of(now.minus(Duration.ofDays(7)), now.plus(Duration.ofHours(23)), now.plus(Duration.ofHours(24)), now.plus(Duration.ofDays(8)));
		// the boundary itself is still free (as for individual lessons)
		assertThat(GroupMoney.keptOnFamilyCancel(now, starts, 24)).isEqualTo(2);
		assertThat(GroupMoney.keptOnFamilyCancel(now, starts, 0)).isEqualTo(1);
		assertThat(GroupMoney.started(now, starts)).isEqualTo(1);
		assertThat(GroupMoney.started(now.plus(Duration.ofHours(23)), starts)).isEqualTo(2);
	}

	@Test
	void seatsAndMoves() {
		assertThat(GroupMoney.seatStatus(0, 2, 4)).isEqualTo(SectionStatus.OPEN);
		assertThat(GroupMoney.seatStatus(2, 2, 4)).isEqualTo(SectionStatus.MIN_REACHED);
		assertThat(GroupMoney.seatStatus(4, 2, 4)).isEqualTo(SectionStatus.FULL);
		assertThat(GroupMoney.mayMove(SectionStatus.OPEN, SectionStatus.RUNNING)).isFalse();
		assertThat(GroupMoney.mayMove(SectionStatus.MIN_REACHED, SectionStatus.RUNNING)).isTrue();
		assertThat(GroupMoney.mayMove(SectionStatus.COMPLETED, SectionStatus.CANCELLED)).isFalse();
		assertThat(GroupMoney.mayMove(EnrolmentStatus.EXPIRED, EnrolmentStatus.CONFIRMED)).isTrue();
		assertThat(GroupMoney.mayMove(EnrolmentStatus.CANCELLED, EnrolmentStatus.CONFIRMED)).isFalse();
		Instant now = Instant.parse("2026-05-01T10:00:00Z");
		assertThat(GroupMoney.defaultDeadline(now.plus(Duration.ofDays(3)), now)).isEqualTo(now.plus(Duration.ofDays(2)));
		assertThat(GroupMoney.defaultDeadline(now.plus(Duration.ofHours(5)), now)).isEqualTo(now.plus(Duration.ofHours(5)));
	}

}
