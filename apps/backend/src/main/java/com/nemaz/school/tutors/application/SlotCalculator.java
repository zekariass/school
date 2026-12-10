package com.nemaz.school.tutors.application;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

import com.nemaz.school.tutors.BusyTimes.Busy;

/**
 * The bookable start times of one service, computed from what the tutor published (docs/Tutor_Marketplace.md 11, M44): the weekly
 * windows, each in <b>its own time zone</b>, minus the days and hours off, the minimum notice, the booking horizon, the tutor's buffer
 * around other lessons and whatever else makes the tutor busy. Pure: no clock, no database, no framework; every rule is a parameter.
 *
 * <ul>
 * <li><b>Daylight saving is the zone's business.</b> A window is built with {@link ZonedDateTime#of} on its local date (so a window
 * in the hour that does not exist moves forward, and in the hour that happens twice it is the first one), and candidate starts move
 * along the real timeline, not the wall clock. A lesson is always exactly its length on the timeline.</li>
 * <li><b>Granularity.</b> Start times fall on a grid of {@link #STEP} anchored at the start of the window (9:00 and 9:30 in a window that
 * opens at 9:00), as long as the lesson ends inside the window. A lesson of any length can therefore start at any half hour of a
 * window, and a booking in the middle of a window leaves the half hours around it (and the buffer) available again.</li>
 * <li><b>Overlap is strict:</b> intervals that touch (one ends when the next starts) do not overlap. The candidate is widened by its own
 * service's buffer on both sides and must not overlap any busy interval, which the {@link com.nemaz.school.tutors.BusyTimes} port
 * returns <em>already widened by its own buffer</em> (tutor-wide, every service and group session): the same test as the exclusion
 * constraint of the bookings. Days and hours off are not widened.</li>
 * </ul>
 */
public final class SlotCalculator {

	/** The distance between two start times of a window. */
	public static final Duration STEP = Duration.ofMinutes(30);

	private SlotCalculator() {
	}

	/** A weekly window: ISO day of the week, local start and end time and the zone they are in. */
	public record Window(DayOfWeek day, LocalTime start, LocalTime end, ZoneId zone) {
	}

	/** Days off ({@code startsOn} to {@code endsOn} inclusive) or, for one day, a time window, in the exception's zone. */
	public record TimeOff(LocalDate startsOn, LocalDate endsOn, LocalTime start, LocalTime end, ZoneId zone) {

		Busy interval() {
			ZonedDateTime from = (this.start == null) ? this.startsOn.atStartOfDay(this.zone) : ZonedDateTime.of(this.startsOn, this.start, this.zone);
			ZonedDateTime to = (this.end == null) ? this.endsOn.plusDays(1).atStartOfDay(this.zone) : ZonedDateTime.of(this.endsOn, this.end, this.zone);
			return new Busy(from.toInstant(), to.toInstant());
		}

	}

	/** One bookable lesson: when it starts and ends. */
	public record Slot(Instant startsAt, Instant endsAt) {
	}

	/**
	 * @param windows the weekly pattern (active windows only)
	 * @param timeOff days and hours off
	 * @param busy other commitments of the tutor, each already widened by the buffer of its own service (the {@code BusyTimes} contract)
	 * @param durationMinutes the lesson length
	 * @param bufferMinutes kept free before and after a lesson
	 * @param minNoticeHours a lesson cannot start sooner than this after {@code now}
	 * @param horizonDays a lesson cannot start later than this many days after {@code now}
	 * @param now the current instant
	 * @param from the first instant a start may have (inclusive)
	 * @param to the end of the asked range (exclusive)
	 */
	public record Params(List<Window> windows, List<TimeOff> timeOff, List<Busy> busy, int durationMinutes, int bufferMinutes, int minNoticeHours,
			int horizonDays, Instant now, Instant from, Instant to) {
	}

	/** The bookable slots of the range, earliest first, each start once. */
	public static List<Slot> compute(Params in) {
		Duration length = Duration.ofMinutes(in.durationMinutes());
		Duration buffer = Duration.ofMinutes(in.bufferMinutes());
		Instant earliest = max(in.from(), in.now().plus(Duration.ofHours(in.minNoticeHours())));
		Instant latest = min(in.to(), in.now().plus(Duration.ofDays(in.horizonDays())));
		List<Busy> off = new ArrayList<>(in.busy());
		in.timeOff().forEach((t) -> off.add(t.interval()));
		TreeSet<Instant> starts = new TreeSet<>(Comparator.naturalOrder());
		if (!earliest.isBefore(latest)) {
			return List.of();
		}
		for (Window window : in.windows()) {
			// the local dates that can hold a start in the range, with a day of slack at both ends for zones ahead of or behind UTC
			LocalDate first = LocalDate.ofInstant(earliest, window.zone()).minusDays(1);
			LocalDate last = LocalDate.ofInstant(latest, window.zone()).plusDays(1);
			for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
				if (date.getDayOfWeek() != window.day()) {
					continue;
				}
				Instant opens = ZonedDateTime.of(date, window.start(), window.zone()).toInstant();
				Instant closes = ZonedDateTime.of(date, window.end(), window.zone()).toInstant();
				for (Instant start = opens; !start.plus(length).isAfter(closes); start = start.plus(STEP)) {
					if (start.isBefore(earliest) || !start.isBefore(latest)) {
						continue;
					}
					Instant end = start.plus(length);
					if (!clash(off, start.minus(buffer), end.plus(buffer))) {
						starts.add(start);
					}
				}
			}
		}
		return starts.stream().map((s) -> new Slot(s, s.plus(length))).toList();
	}

	private static boolean clash(List<Busy> busy, Instant from, Instant to) {
		for (Busy b : busy) {
			if (b.startsAt().isBefore(to) && from.isBefore(b.endsAt())) {
				return true;
			}
		}
		return false;
	}

	private static Instant max(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}

	private static Instant min(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}

}
