package com.nemaz.school.system.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.system.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * {@link RateLimiter} on Redis. One atomic script per hit: increment the window's counter,
 * set its expiry on the first hit, return the count and the remaining time.
 */
@Component
class RedisRateLimiter implements RateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

	private static final RedisScript<List> HIT = new DefaultRedisScript<>("""
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
			local ttl = redis.call('PTTL', KEYS[1])
			if ttl < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); ttl = tonumber(ARGV[1]) end
			return {count, ttl}
			""", List.class);

	private final StringRedisTemplate redis;

	RedisRateLimiter(StringRedisTemplate redis) {
		this.redis = redis;
	}

	@Override
	public void consume(String bucket, String key, int limit, Duration window, String problemCode) {
		hit(bucket, key, limit, window, problemCode, false);
	}

	@Override
	public void consumeStrict(String bucket, String key, int limit, Duration window, String problemCode) {
		hit(bucket, key, limit, window, problemCode, true);
	}

	private void hit(String bucket, String key, int limit, Duration window, String problemCode, boolean strict) {
		String redisKey = "rl:" + bucket + ":" + digest(key);
		List<?> result;
		try {
			result = this.redis.execute(HIT, List.of(redisKey), Long.toString(window.toMillis()));
		}
		catch (DataAccessException ex) {
			if (strict) {
				log.warn("Rate limiter unavailable, refusing request for bucket {}: {}", bucket, ex.getClass().getName());
				throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "rate_limit.unavailable");
			}
			log.warn("Rate limiter unavailable, allowing request for bucket {}: {}", bucket, ex.getMessage());
			return;
		}
		if (result == null || result.size() != 2) {
			if (strict) {
				throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "rate_limit.unavailable");
			}
			return;
		}
		long count = ((Number) result.get(0)).longValue();
		long ttlMillis = ((Number) result.get(1)).longValue();
		if (count > limit) {
			throw ApiException.tooManyRequests(problemCode, (ttlMillis + 999) / 1000);
		}
	}

	@Override
	public void check(String bucket, String key, int limit, Duration window, String problemCode) {
		String redisKey = "rl:" + bucket + ":" + digest(key);
		try {
			String value = this.redis.opsForValue().get(redisKey);
			if (value != null && Long.parseLong(value) >= limit) {
				Long ttl = this.redis.getExpire(redisKey, java.util.concurrent.TimeUnit.MILLISECONDS);
				throw ApiException.tooManyRequests(problemCode,
						((ttl != null && ttl > 0) ? ttl : window.toMillis() + 999) / 1000);
			}
		}
		catch (DataAccessException | NumberFormatException ex) {
			log.warn("Rate limiter unavailable, allowing request for bucket {}: {}", bucket, ex.getMessage());
		}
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
