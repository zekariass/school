package com.nemaz.school.system.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.system.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * {@link RateLimiter} over a {@link RateLimitStore} (Redis). Any failure of the store (unreachable, timeout, an unusable
 * answer) is handled by the caller's {@link FailureMode}: CLOSED refuses with 503 {@code rate_limit.unavailable}, OPEN allows.
 * The log line names the bucket and the exception class, never the key.
 */
@Component
class RedisRateLimiter implements RateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

	private final RateLimitStore store;

	RedisRateLimiter(RateLimitStore store) {
		this.store = store;
	}

	@Override
	public void consume(String bucket, String key, int limit, Duration window, String problemCode, FailureMode mode) {
		RateLimitStore.Window state;
		try {
			state = this.store.hit(redisKey(bucket, key), window);
		}
		catch (RuntimeException ex) {
			unavailable(bucket, mode, ex);
			return;
		}
		if (state.count() > limit) {
			throw ApiException.tooManyRequests(problemCode, retryAfter(state, window));
		}
	}

	@Override
	public void check(String bucket, String key, int limit, Duration window, String problemCode, FailureMode mode) {
		RateLimitStore.Window state;
		try {
			state = this.store.peek(redisKey(bucket, key));
		}
		catch (RuntimeException ex) {
			unavailable(bucket, mode, ex);
			return;
		}
		if (state != null && state.count() >= limit) {
			throw ApiException.tooManyRequests(problemCode, retryAfter(state, window));
		}
	}

	private static void unavailable(String bucket, FailureMode mode, RuntimeException ex) {
		if (mode == FailureMode.OPEN) {
			log.warn("Rate limiter unavailable, allowing request for bucket {}: {}", bucket, ex.getClass().getName());
			return;
		}
		log.warn("Rate limiter unavailable, refusing request for bucket {}: {}", bucket, ex.getClass().getName());
		throw ApiException.serviceUnavailable("rate_limit.unavailable", UNAVAILABLE_RETRY_AFTER_SECONDS);
	}

	private static long retryAfter(RateLimitStore.Window state, Duration window) {
		long millis = (state.ttlMillis() > 0) ? state.ttlMillis() : window.toMillis();
		return (millis + 999) / 1000;
	}

	private static String redisKey(String bucket, String key) {
		return "rl:" + bucket + ":" + digest(key);
	}

	private static String digest(String key) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(String.valueOf(key).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash, 0, 16);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
