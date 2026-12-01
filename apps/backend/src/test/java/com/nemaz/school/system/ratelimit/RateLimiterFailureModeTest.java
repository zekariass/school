package com.nemaz.school.system.ratelimit;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.RateLimiter.FailureMode;
import org.junit.jupiter.api.Test;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a limit does when its backend fails: CLOSED refuses with 503 (also the default), OPEN allows. */
class RateLimiterFailureModeTest {

	private static final Duration WINDOW = Duration.ofMinutes(15);

	/** A store whose every call fails like an unreachable Redis. */
	private static final RateLimitStore DOWN = new RateLimitStore() {
		@Override
		public Window hit(String key, Duration window) {
			throw new RedisConnectionFailureException("down");
		}

		@Override
		public Window peek(String key) {
			throw new RedisConnectionFailureException("down");
		}
	};

	/** A store that answers something unusable (a corrupted counter). */
	private static final RateLimitStore GARBLED = new RateLimitStore() {
		@Override
		public Window hit(String key, Duration window) {
			throw new IllegalStateException("Unexpected rate limit script result");
		}

		@Override
		public Window peek(String key) {
			throw new NumberFormatException("not a number");
		}
	};

	/** An in-memory store that works. */
	private static final class Memory implements RateLimitStore {

		private final Map<String, Long> counts = new HashMap<>();

		@Override
		public Window hit(String key, Duration window) {
			return new Window(this.counts.merge(key, 1L, Long::sum), window.toMillis());
		}

		@Override
		public Window peek(String key) {
			Long count = this.counts.get(key);
			return (count != null) ? new Window(count, 60_000) : null;
		}

	}

	private static void assertUnavailable(Runnable call) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, (ex) -> {
			assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
			assertThat(ex.code()).isEqualTo("rate_limit.unavailable");
			assertThat(ex.retryAfterSeconds()).isEqualTo(RateLimiter.UNAVAILABLE_RETRY_AFTER_SECONDS);
		});
	}

	@Test
	void closedRefusesWith503AndRetryAfterWhenTheBackendFails() {
		for (RateLimitStore store : new RateLimitStore[] { DOWN, GARBLED }) {
			RateLimiter limiter = new RedisRateLimiter(store);
			assertUnavailable(() -> limiter.consume("b", "k", 5, WINDOW, "x.rate_limited", FailureMode.CLOSED));
			assertUnavailable(() -> limiter.check("b", "k", 5, WINDOW, "x.rate_limited", FailureMode.CLOSED));
		}
	}

	@Test
	void theMethodsWithoutAModeAndConsumeStrictFailClosed() {
		RateLimiter limiter = new RedisRateLimiter(DOWN);
		assertUnavailable(() -> limiter.consume("b", "k", 5, WINDOW, "x.rate_limited"));
		assertUnavailable(() -> limiter.check("b", "k", 5, WINDOW, "x.rate_limited"));
		assertUnavailable(() -> limiter.consumeStrict("b", "k", 5, WINDOW, "x.rate_limited"));
	}

	@Test
	void openAllowsWhenTheBackendFails() {
		for (RateLimitStore store : new RateLimitStore[] { DOWN, GARBLED }) {
			RateLimiter limiter = new RedisRateLimiter(store);
			assertThatCode(() -> limiter.consume("b", "k", 5, WINDOW, "x.rate_limited", FailureMode.OPEN))
				.doesNotThrowAnyException();
			assertThatCode(() -> limiter.check("b", "k", 5, WINDOW, "x.rate_limited", FailureMode.OPEN))
				.doesNotThrowAnyException();
		}
	}

	@Test
	void aWorkingBackendLimitsInBothModes() {
		for (FailureMode mode : FailureMode.values()) {
			RateLimiter limiter = new RedisRateLimiter(new Memory());
			for (int i = 0; i < 3; i++) {
				limiter.consume("b", "k", 3, WINDOW, "x.rate_limited", mode);
			}
			assertThatThrownBy(() -> limiter.consume("b", "k", 3, WINDOW, "x.rate_limited", mode))
				.isInstanceOfSatisfying(ApiException.class, (ex) -> {
					assertThat(ex.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
					assertThat(ex.code()).isEqualTo("x.rate_limited");
					assertThat(ex.retryAfterSeconds()).isPositive();
				});
			assertThatThrownBy(() -> limiter.check("b", "k", 3, WINDOW, "x.rate_limited", mode))
				.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
			assertThatCode(() -> limiter.check("b", "other", 3, WINDOW, "x.rate_limited", mode)).doesNotThrowAnyException();
		}
	}

}
