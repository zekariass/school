package com.nemaz.school.system.ratelimit;

import java.time.Duration;

/**
 * The counters behind {@link com.nemaz.school.system.RateLimiter}: one fixed window per key. Implementations throw any
 * {@link RuntimeException} when the backend cannot be reached; the limiter turns that into the caller's failure mode.
 */
interface RateLimitStore {

	/** Counts one hit of {@code key} (starting a window of {@code window} on the first) and returns the window's state. */
	Window hit(String key, Duration window);

	/** The current window of {@code key} without counting, or {@code null} when none is open. */
	Window peek(String key);

	/** A window's hit count and the milliseconds until it closes (negative when unknown). */
	record Window(long count, long ttlMillis) {
	}

}
