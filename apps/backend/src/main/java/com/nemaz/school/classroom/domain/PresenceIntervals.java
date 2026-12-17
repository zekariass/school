package com.nemaz.school.classroom.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Seconds of presence of one seat: the length of the <b>union</b> of its intervals, so a join notice, its leave notice and a row
 * of the provider's report that cover the same time are counted once, and two devices of one seat are not counted twice. An open
 * interval (no leave yet) ends at {@code closeAt}; without {@code closeAt} it is left out. One interval counts at most
 * {@link #MAX_INTERVAL} (a stuck notice must not inflate a report).
 */
public final class PresenceIntervals {

	/** The longest single interval counted. */
	public static final Duration MAX_INTERVAL = Duration.ofHours(12);

	/** One interval; {@code end} null while open. */
	public record Interval(Instant start, Instant end) {
	}

	private PresenceIntervals() {
	}

	public static long seconds(List<Interval> intervals, Instant closeAt) {
		List<Interval> closed = new ArrayList<>();
		for (Interval interval : intervals) {
			Instant end = (interval.end() != null) ? interval.end() : closeAt;
			if (interval.start() == null || end == null || !end.isAfter(interval.start())) {
				continue;
			}
			Instant cap = interval.start().plus(MAX_INTERVAL);
			closed.add(new Interval(interval.start(), end.isAfter(cap) ? cap : end));
		}
		closed.sort(Comparator.comparing(Interval::start));
		long millis = 0;
		Instant currentStart = null;
		Instant currentEnd = null;
		for (Interval interval : closed) {
			if (currentEnd == null || interval.start().isAfter(currentEnd)) {
				if (currentEnd != null) {
					millis += Duration.between(currentStart, currentEnd).toMillis();
				}
				currentStart = interval.start();
				currentEnd = interval.end();
			}
			else if (interval.end().isAfter(currentEnd)) {
				currentEnd = interval.end();
			}
		}
		if (currentEnd != null) {
			millis += Duration.between(currentStart, currentEnd).toMillis();
		}
		return millis / 1000;
	}

	/** True when two intervals (each closed) share any time. */
	public static boolean overlap(Interval a, Interval b) {
		return a.end() != null && b.end() != null && a.start().isBefore(b.end()) && b.start().isBefore(a.end());
	}

}
