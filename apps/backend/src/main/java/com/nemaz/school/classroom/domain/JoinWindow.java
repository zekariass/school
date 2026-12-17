package com.nemaz.school.classroom.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * When a token may be issued: inside {@code [windowStart - opensBefore, windowEnd]}, both ends included. A token always expires
 * {@link #TOKEN_GRACE} after the lesson's end (never the provider's default of 100 days).
 */
public final class JoinWindow {

	/** How long a token outlives the lesson's end. */
	public static final Duration TOKEN_GRACE = Duration.ofMinutes(15);

	/** The longest lesson window the classroom accepts from an owner. */
	public static final Duration MAX_WINDOW = Duration.ofHours(8);

	/** Where {@code now} lies against the window. */
	public enum Position {

		TOO_EARLY, OPEN, TOO_LATE

	}

	private JoinWindow() {
	}

	public static Position position(Instant now, Instant windowStart, Instant windowEnd, Duration opensBefore) {
		if (now.isBefore(windowStart.minus(opensBefore))) {
			return Position.TOO_EARLY;
		}
		if (now.isAfter(windowEnd)) {
			return Position.TOO_LATE;
		}
		return Position.OPEN;
	}

	public static Instant tokenExpiry(Instant windowEnd) {
		return windowEnd.plus(TOKEN_GRACE);
	}

}
