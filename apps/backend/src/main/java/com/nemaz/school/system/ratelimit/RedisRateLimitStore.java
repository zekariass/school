package com.nemaz.school.system.ratelimit;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * {@link RateLimitStore} on Redis. One atomic script per hit: increment the window's counter, set its expiry on the first
 * hit, return the count and the remaining time.
 */
@Component
class RedisRateLimitStore implements RateLimitStore {

	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> HIT = new DefaultRedisScript<>("""
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
			local ttl = redis.call('PTTL', KEYS[1])
			if ttl < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); ttl = tonumber(ARGV[1]) end
			return {count, ttl}
			""", List.class);

	private final StringRedisTemplate redis;

	RedisRateLimitStore(StringRedisTemplate redis) {
		this.redis = redis;
	}

	@Override
	public Window hit(String key, Duration window) {
		List<?> result = this.redis.execute(HIT, List.of(key), Long.toString(window.toMillis()));
		if (result == null || result.size() != 2) {
			throw new IllegalStateException("Unexpected rate limit script result");
		}
		return new Window(((Number) result.get(0)).longValue(), ((Number) result.get(1)).longValue());
	}

	@Override
	public Window peek(String key) {
		String value = this.redis.opsForValue().get(key);
		if (value == null) {
			return null;
		}
		Long ttl = this.redis.getExpire(key, TimeUnit.MILLISECONDS);
		return new Window(Long.parseLong(value), (ttl != null) ? ttl : -1);
	}

}
