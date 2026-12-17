package com.nemaz.school.tutors;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import com.nemaz.school.tutors.BusyTimes.Busy;
import com.nemaz.school.tutors.application.SlotCalculator;
import com.nemaz.school.tutors.application.SlotCalculator.Params;
import com.nemaz.school.tutors.application.SlotCalculator.Slot;
import com.nemaz.school.tutors.application.SlotCalculator.TimeOff;
import com.nemaz.school.tutors.application.SlotCalculator.Window;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bookable-slot computation (M44): weekly windows in their own zones, minus days off, notice, horizon, buffer and busy times,
 * correct across daylight saving changes. Pure: no clock and no database.
 */
class SlotCalculatorTest {

	private static final ZoneId UTC = ZoneId.of("UTC");

	private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	/** A Monday. */
	private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);

	private static final Instant LONG_BEFORE = Instant.parse("2026-12-01T00:00:00Z");

	private static Window window(DayOfWeek day, String from, String to, ZoneId zone) {
		return new Window(day, LocalTime.parse(from), LocalTime.parse(to), zone);
	}

	private static Params params(List<Window> windows, List<TimeOff> off, List<Busy> busy, int minutes, int buffer, int notice, int horizon, Instant now,
			String from, String to) {
		return new Params(windows, off, busy, minutes, buffer, notice, horizon, now, Instant.parse(from), Instant.parse(to));
	}

	private static List<String> starts(List<Slot> slots) {
		return slots.stream().map((s) -> s.startsAt().toString()).toList();
	}

	@Test
	void startsFallOnTheHalfHourOfTheWindowAndTheLessonEndsInsideIt() {
		List<Slot> slots = SlotCalculator.compute(params(List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC)), List.of(), List.of(), 60, 0, 0, 365,
				LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"));
		assertThat(starts(slots)).containsExactly("2027-01-04T09:00:00Z", "2027-01-04T09:30:00Z", "2027-01-04T10:00:00Z", "2027-01-04T10:30:00Z",
				"2027-01-04T11:00:00Z");
		assertThat(slots.getFirst().endsAt()).isEqualTo(Instant.parse("2027-01-04T10:00:00Z"));
		// a longer lesson leaves fewer starts: it must end by noon
		assertThat(SlotCalculator.compute(params(List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC)), List.of(), List.of(), 90, 0, 0, 365, LONG_BEFORE,
				"2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z")))
			.hasSize(4);
	}

	@Test
	void onlyTheWindowsDayAndOnlyTheAskedRangeCount() {
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "10:00", UTC));
		// the whole week: two Mondays in a fortnight
		assertThat(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-18T00:00:00Z")))
			.hasSize(2);
		// a range that starts after the first start leaves the later ones; the end is exclusive
		assertThat(starts(SlotCalculator.compute(params(List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC)), List.of(), List.of(), 60, 0, 0, 365,
				LONG_BEFORE, "2027-01-04T10:00:00Z", "2027-01-04T11:00:00Z"))))
			.containsExactly("2027-01-04T10:00:00Z", "2027-01-04T10:30:00Z");
		// a Tuesday has nothing
		assertThat(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 365, LONG_BEFORE, "2027-01-05T00:00:00Z", "2027-01-06T00:00:00Z")))
			.isEmpty();
	}

	@Test
	void minimumNoticeAndTheBookingHorizonCutTheEnds() {
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC));
		Instant now = Instant.parse("2027-01-04T07:00:00Z");
		// 3 hours notice: nothing before 10:00
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 3, 365, now, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T10:00:00Z", "2027-01-04T10:30:00Z", "2027-01-04T11:00:00Z");
		// a horizon of one day from 07:00 covers this Monday and nothing of the next
		assertThat(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 1, now, "2027-01-04T00:00:00Z", "2027-01-20T00:00:00Z"))).hasSize(5);
		// a horizon that ends at 10:00 keeps the starts strictly before it
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 3, Instant.parse("2027-01-01T10:00:00Z"), "2027-01-04T00:00:00Z",
				"2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T09:00:00Z", "2027-01-04T09:30:00Z");
	}

	@Test
	void busyTimeAndTheBufferTakeStartsAwayAndTouchingLessonsDoNotOverlap() {
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC));
		List<Busy> busy = List.of(new Busy(Instant.parse("2027-01-04T10:00:00Z"), Instant.parse("2027-01-04T11:00:00Z")));
		// no buffer: a lesson may end exactly when the busy time starts and start exactly when it ends
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), busy, 60, 0, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T09:00:00Z", "2027-01-04T11:00:00Z");
		// a 30-minute buffer on both sides leaves no start in this window
		assertThat(SlotCalculator.compute(params(windows, List.of(), busy, 60, 30, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z")))
			.isEmpty();
		// a 30-minute lesson with a 15-minute buffer: 9:00 and 9:30 end by 9:45 (10:00 minus the buffer), 11:30 starts after 11:15
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), busy, 30, 15, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T09:00:00Z", "2027-01-04T11:30:00Z");
	}

	@Test
	void theBufferOfBothSidesCountsLikeTheExclusionConstraintOfTheBookings() {
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC));
		// a lesson 10:00 to 11:00 whose own service has a 15-minute buffer arrives already widened: 09:45 to 11:15
		List<Busy> busy = List.of(new Busy(Instant.parse("2027-01-04T09:45:00Z"), Instant.parse("2027-01-04T11:15:00Z")));
		// a candidate of a service with the same 15-minute buffer: 30 minutes + 15 either side must clear 09:45..11:15
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), busy, 30, 15, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T09:00:00Z", "2027-01-04T11:30:00Z");
		// the busy side's own wider buffer (30 minutes: 09:30 to 11:30) binds a candidate that asks for no buffer at all
		List<Busy> wide = List.of(new Busy(Instant.parse("2027-01-04T09:30:00Z"), Instant.parse("2027-01-04T11:30:00Z")));
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), wide, 30, 0, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T09:00:00Z", "2027-01-04T11:30:00Z");
	}

	@Test
	void daysAndHoursOffRemoveTheStartsTheyCover() {
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC));
		// the whole Monday off
		assertThat(SlotCalculator.compute(params(windows, List.of(new TimeOff(MONDAY, MONDAY, null, null, UTC)), List.of(), 60, 0, 0, 365, LONG_BEFORE,
				"2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z")))
			.isEmpty();
		// a range that includes the Monday, the next Monday stays
		assertThat(SlotCalculator.compute(params(windows, List.of(new TimeOff(MONDAY.minusDays(2), MONDAY.plusDays(3), null, null, UTC)), List.of(), 60, 0, 0, 365,
				LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-12T00:00:00Z")))
			.hasSize(5);
		// an hour off in the middle: 10:00 to 11:00
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(new TimeOff(MONDAY, MONDAY, LocalTime.of(10, 0), LocalTime.of(11, 0), UTC)), List.of(), 60,
				0, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T09:00:00Z", "2027-01-04T11:00:00Z");
		// a day off is a day in ITS zone: Monday in New York (05:00Z to 05:00Z next day) takes a 09:00Z window with it
		assertThat(SlotCalculator.compute(params(windows, List.of(new TimeOff(MONDAY, MONDAY, null, null, NEW_YORK)), List.of(), 60, 0, 0, 365, LONG_BEFORE,
				"2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z")))
			.isEmpty();
	}

	@Test
	void aWindowIsReadInItsOwnZone() {
		// 09:00 in a zone three hours ahead of UTC without daylight saving is 06:00Z
		ZoneId plusThree = ZoneId.of("Africa/Nairobi");
		assertThat(starts(SlotCalculator.compute(params(List.of(window(DayOfWeek.MONDAY, "09:00", "10:00", plusThree)), List.of(), List.of(), 60, 0, 0, 365,
				LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T06:00:00Z");
		// the same local window in New York in winter is 14:00Z
		assertThat(starts(SlotCalculator.compute(params(List.of(window(DayOfWeek.MONDAY, "09:00", "10:00", NEW_YORK)), List.of(), List.of(), 60, 0, 0, 365,
				LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T14:00:00Z");
		// and in summer 13:00Z
		assertThat(starts(SlotCalculator.compute(params(List.of(window(DayOfWeek.MONDAY, "09:00", "10:00", NEW_YORK)), List.of(), List.of(), 60, 0, 0, 365,
				LONG_BEFORE, "2027-07-05T00:00:00Z", "2027-07-06T00:00:00Z"))))
			.containsExactly("2027-07-05T13:00:00Z");
		// a window late on Sunday evening in a zone ahead of UTC belongs to the local day, whatever the UTC date is
		assertThat(starts(SlotCalculator.compute(params(List.of(window(DayOfWeek.SUNDAY, "23:00", "23:59", ZoneId.of("Asia/Tokyo"))), List.of(), List.of(), 30, 0, 0, 365,
				LONG_BEFORE, "2027-01-03T00:00:00Z", "2027-01-04T00:00:00Z"))))
			.containsExactly("2027-01-03T14:00:00Z");
	}

	@Test
	void springForwardTheLessonStaysExactlyItsLengthOnTheRealTimeline() {
		// Sunday 14 March 2027, New York: 02:00 does not exist. 01:00 EST is 06:00Z, 04:00 EDT is 08:00Z: two real hours in the window
		List<Window> windows = List.of(window(DayOfWeek.SUNDAY, "01:00", "04:00", NEW_YORK));
		List<Slot> slots = SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 365, LONG_BEFORE, "2027-03-14T00:00:00Z", "2027-03-15T00:00:00Z"));
		assertThat(starts(slots)).containsExactly("2027-03-14T06:00:00Z", "2027-03-14T06:30:00Z", "2027-03-14T07:00:00Z");
		assertThat(slots).allSatisfy((s) -> assertThat(s.endsAt().getEpochSecond() - s.startsAt().getEpochSecond()).isEqualTo(3600));
		// a window inside the missing hour moves forward with the clock instead of vanishing or going negative
		assertThat(SlotCalculator.compute(params(List.of(window(DayOfWeek.SUNDAY, "02:00", "03:00", NEW_YORK)), List.of(), List.of(), 30, 0, 0, 365, LONG_BEFORE,
				"2027-03-14T00:00:00Z", "2027-03-15T00:00:00Z")))
			.isEmpty();
	}

	@Test
	void fallBackTheRepeatedHourIsCountedTwice() {
		// Sunday 7 November 2027, New York: 01:00 happens twice. 00:00 EDT is 04:00Z, 03:00 EST is 08:00Z: four real hours
		List<Window> windows = List.of(window(DayOfWeek.SUNDAY, "00:00", "03:00", NEW_YORK));
		List<Slot> slots = SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 365, LONG_BEFORE, "2027-11-07T00:00:00Z", "2027-11-08T00:00:00Z"));
		assertThat(starts(slots)).containsExactly("2027-11-07T04:00:00Z", "2027-11-07T04:30:00Z", "2027-11-07T05:00:00Z", "2027-11-07T05:30:00Z",
				"2027-11-07T06:00:00Z", "2027-11-07T06:30:00Z", "2027-11-07T07:00:00Z");
		// a day off in New York on that Sunday covers all of its 25 hours
		assertThat(SlotCalculator.compute(params(windows, List.of(new TimeOff(LocalDate.of(2027, 11, 7), LocalDate.of(2027, 11, 7), null, null, NEW_YORK)), List.of(),
				60, 0, 0, 365, LONG_BEFORE, "2027-11-07T00:00:00Z", "2027-11-08T00:00:00Z")))
			.isEmpty();
	}

	@Test
	void windowsInDifferentZonesThatMeetGiveEachStartOnce() {
		// 09:00 in Nairobi (06:00Z) and 06:00 in UTC are the same instant
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "10:00", ZoneId.of("Africa/Nairobi")), window(DayOfWeek.MONDAY, "06:00", "07:00", UTC));
		assertThat(starts(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 365, LONG_BEFORE, "2027-01-04T00:00:00Z", "2027-01-05T00:00:00Z"))))
			.containsExactly("2027-01-04T06:00:00Z");
	}

	@Test
	void anEmptyRangeOrOneInThePastIsEmpty() {
		List<Window> windows = List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", UTC));
		assertThat(SlotCalculator.compute(params(windows, List.of(), List.of(), 60, 0, 0, 365, Instant.parse("2027-02-01T00:00:00Z"), "2027-01-04T00:00:00Z",
				"2027-01-05T00:00:00Z")))
			.isEmpty();
	}

}
