package com.nemaz.school.system;

import java.time.Duration;

/**
 * Fixed-window rate limits shared by every backend instance (Redis {@code INCR} + {@code EXPIRE}). Keys are hashed before
 * they reach Redis, so phone numbers and emails are not stored there in clear.
 *
 * <p>
 * <b>Failure mode.</b> Every limit says what happens when the limiter's backend (Redis) cannot be reached or answers
 * something unusable ({@link FailureMode}):
 * <ul>
 * <li>{@link FailureMode#CLOSED} (the default of the methods without a mode): the request is refused with 503
 * {@code rate_limit.unavailable} and a {@code Retry-After}, and nothing of it is processed. Sign-in and every other
 * guessing or privileged-read limit uses it.</li>
 * <li>{@link FailureMode#OPEN}: the request is allowed (and logged). Only for limits whose loss is harmless for a short
 * outage (floods of the user's own content, exports, reports that must never be blocked). Each caller names it
 * explicitly, so a new limit is closed unless someone decided otherwise.</li>
 * </ul>
 * Exceeding a limit is 429 with {@code problemCode} and a {@code Retry-After} of the window's remaining time, in both
 * modes.
 */
public interface RateLimiter {

	/** Seconds of the {@code Retry-After} of a 503 {@code rate_limit.unavailable}. */
	long UNAVAILABLE_RETRY_AFTER_SECONDS = 30;

	/** What a limit does when its backend is unavailable. */
	enum FailureMode {

		/** Refuse with 503 {@code rate_limit.unavailable}: the request is not processed. */
		CLOSED,

		/** Allow the request and log the outage. */
		OPEN

	}

	/**
	 * Counts one hit of {@code key} in {@code bucket}. Once more than {@code limit} hits fall in the current window,
	 * throws a 429 {@code ApiException} with {@code problemCode}. Fails closed when the backend is unavailable.
	 */
	default void consume(String bucket, String key, int limit, Duration window, String problemCode) {
		consume(bucket, key, limit, window, problemCode, FailureMode.CLOSED);
	}

	/** {@link #consume(String, String, int, Duration, String)} with an explicit {@link FailureMode}. */
	void consume(String bucket, String key, int limit, Duration window, String problemCode, FailureMode mode);

	/**
	 * Like {@link #consume} but without counting: throws the same 429 when {@code limit} hits already fell in the current
	 * window. For limits that count failures only (counted separately with {@link #consume}). Fails closed.
	 */
	default void check(String bucket, String key, int limit, Duration window, String problemCode) {
		check(bucket, key, limit, window, problemCode, FailureMode.CLOSED);
	}

	/** {@link #check(String, String, int, Duration, String)} with an explicit {@link FailureMode}. */
	void check(String bucket, String key, int limit, Duration window, String problemCode, FailureMode mode);

	/**
	 * Fails closed, like {@link #consume(String, String, int, Duration, String)}; kept for the privileged reads that
	 * named it before every limit chose a failure mode (platform account search, support views).
	 */
	default void consumeStrict(String bucket, String key, int limit, Duration window, String problemCode) {
		consume(bucket, key, limit, window, problemCode, FailureMode.CLOSED);
	}

}
