package com.nemaz.school.classroom.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.nemaz.school.classroom.domain.PresenceIntervals.Interval;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pure rules of the classroom: presence seconds as a union, the cost estimate, the join window and the token's expiry. */
class ClassroomDomainTest {

	private static final Instant T = Instant.parse("2026-12-10T10:00:00Z");

	private static Interval of(long from, Long to) {
		return new Interval(T.plusSeconds(from), (to != null) ? T.plusSeconds(to) : null);
	}

	@Test
	void presenceIsTheUnionOfIntervals() {
		assertThat(PresenceIntervals.seconds(List.of(), T)).isZero();
		assertThat(PresenceIntervals.seconds(List.of(of(0, 60L)), null)).isEqualTo(60);
		// overlapping and touching intervals count once; a gap does not count
		assertThat(PresenceIntervals.seconds(List.of(of(0, 60L), of(30, 90L), of(90, 100L), of(200, 260L)), null)).isEqualTo(160);
		// a contained interval adds nothing
		assertThat(PresenceIntervals.seconds(List.of(of(0, 600L), of(100, 200L)), null)).isEqualTo(600);
		// an open interval ends at closeAt, or is left out without one
		assertThat(PresenceIntervals.seconds(List.of(of(0, null)), T.plusSeconds(45))).isEqualTo(45);
		assertThat(PresenceIntervals.seconds(List.of(of(0, null)), null)).isZero();
		// an interval that ends before it starts counts nothing; one longer than the cap counts the cap
		assertThat(PresenceIntervals.seconds(List.of(of(100, 50L)), null)).isZero();
		assertThat(PresenceIntervals.seconds(List.of(of(0, Duration.ofHours(30).toSeconds())), null))
			.isEqualTo(PresenceIntervals.MAX_INTERVAL.toSeconds());
		assertThat(PresenceIntervals.overlap(of(0, 60L), of(59, 100L))).isTrue();
		assertThat(PresenceIntervals.overlap(of(0, 60L), of(60, 100L))).isFalse();
		assertThat(PresenceIntervals.overlap(of(0, null), of(10, 20L))).isFalse();
	}

	@Test
	void theCostIsTheRateTimesTheSecondsRoundedHalfUp() {
		// $0.002 a minute (2000 micro-USD): 30 minutes = 60000; 90 seconds = 3000; 1 second = 33.33 -> 33
		assertThat(CostEstimate.microUsd(2000, 1800)).isEqualTo(60_000);
		assertThat(CostEstimate.microUsd(2000, 90)).isEqualTo(3000);
		assertThat(CostEstimate.microUsd(2000, 1)).isEqualTo(33);
		// $0.0005 a minute: 1 second = 8.33 -> 8; 3 seconds = 25
		assertThat(CostEstimate.microUsd(500, 1)).isEqualTo(8);
		assertThat(CostEstimate.microUsd(500, 3)).isEqualTo(25);
		// half up: 30 micro-USD a minute for 1 second = 0.5 -> 1
		assertThat(CostEstimate.microUsd(30, 1)).isEqualTo(1);
		assertThat(CostEstimate.microUsd(0, 1000)).isZero();
		assertThat(CostEstimate.microUsd(2000, 0)).isZero();
		assertThat(CostEstimate.microUsd(-5, 100)).isZero();
		assertThat(CostEstimate.microUsd(Long.MAX_VALUE, Long.MAX_VALUE)).isEqualTo(Long.MAX_VALUE);
	}

	@Test
	void theJoinWindowIncludesBothEndsAndTheTokenOutlivesTheLessonByFifteenMinutes() {
		Instant start = T;
		Instant end = T.plus(Duration.ofMinutes(60));
		Duration opens = Duration.ofMinutes(10);
		assertThat(JoinWindow.position(start.minus(Duration.ofMinutes(11)), start, end, opens)).isEqualTo(JoinWindow.Position.TOO_EARLY);
		assertThat(JoinWindow.position(start.minus(opens), start, end, opens)).isEqualTo(JoinWindow.Position.OPEN);
		assertThat(JoinWindow.position(start.plusSeconds(1), start, end, opens)).isEqualTo(JoinWindow.Position.OPEN);
		assertThat(JoinWindow.position(end, start, end, opens)).isEqualTo(JoinWindow.Position.OPEN);
		assertThat(JoinWindow.position(end.plusMillis(1), start, end, opens)).isEqualTo(JoinWindow.Position.TOO_LATE);
		assertThat(JoinWindow.position(start.minusSeconds(1), start, end, Duration.ZERO)).isEqualTo(JoinWindow.Position.TOO_EARLY);
		assertThat(JoinWindow.tokenExpiry(end)).isEqualTo(end.plus(Duration.ofMinutes(15)));
	}

}
