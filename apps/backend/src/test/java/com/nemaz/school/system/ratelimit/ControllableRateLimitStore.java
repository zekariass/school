package com.nemaz.school.system.ratelimit;

import java.time.Duration;

import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * The rate-limit counters in integration tests: the real Redis store unless a test switches it to a failure. The context is
 * shared and tests run one at a time, so a test that switches it must call {@link #restore()} in a {@code finally} or
 * {@code @AfterEach}.
 * <ul>
 * <li>{@link State#DOWN}: every call throws as an unreachable Redis does.</li>
 * <li>{@link State#TIMEOUT}: every call throws as a Redis that stopped answering does.</li>
 * <li>{@link State#EMPTY}: Redis answers but has no counters (a restart without persistence): every hit is the first of
 * its window and nothing is ever over a limit.</li>
 * </ul>
 */
public class ControllableRateLimitStore implements RateLimitStore {

	public enum State {

		UP, DOWN, TIMEOUT, EMPTY

	}

	private final RedisRateLimitStore real;

	private volatile State state = State.UP;

	public ControllableRateLimitStore(StringRedisTemplate redis) {
		this.real = new RedisRateLimitStore(redis);
	}

	public void set(State state) {
		this.state = state;
	}

	public void restore() {
		this.state = State.UP;
	}

	@Override
	public Window hit(String key, Duration window) {
		return switch (this.state) {
			case UP -> this.real.hit(key, window);
			case DOWN -> throw new RedisConnectionFailureException("test: Redis is down");
			case TIMEOUT -> throw new QueryTimeoutException("test: Redis does not answer");
			case EMPTY -> new Window(1, window.toMillis());
		};
	}

	@Override
	public Window peek(String key) {
		return switch (this.state) {
			case UP -> this.real.peek(key);
			case DOWN -> throw new RedisConnectionFailureException("test: Redis is down");
			case TIMEOUT -> throw new QueryTimeoutException("test: Redis does not answer");
			case EMPTY -> null;
		};
	}

}
