package com.nemaz.school.identity.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.identity.CodeHasher;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The database-side limit of student class-code sign-in ({@code login_code_failure_counters}), checked and written in the
 * transaction that looks the code up. It does not depend on Redis: a Redis that restarted empty or lost its counters
 * does not reopen guessing. Same numbers as the Redis limits ({@link AuthRateLimits#loginCodeAttempt}): refused once
 * {@value #ADDRESS_LIMIT} failures from one client address bucket or {@value #PREFIX_LIMIT} for one code prefix fell in
 * the current fixed window of 15 minutes.
 *
 * <ul>
 * <li>The address bucket is the IPv4 address, or the /64 network of an IPv6 address (one home or one phone usually holds
 * a whole /64).</li>
 * <li>Keys are stored only as {@code HMAC-SHA256(pepper, purpose:value)} ({@link CodeHasher}): neither an address nor a
 * code reaches the table.</li>
 * <li>Concurrent attempts are counted when they fail, so at most as many attempts as run at the same time can pass the
 * limit in one window (bounded by the connection pool).</li>
 * </ul>
 */
@Component
class LoginCodeGuard {

	static final int ADDRESS_LIMIT = 20;

	static final int PREFIX_LIMIT = 10;

	static final Duration WINDOW = Duration.ofMinutes(15);

	static final String ADDRESS_PURPOSE = "login-code-guard-address";

	static final String PREFIX_PURPOSE = "login-code-guard-prefix";

	private final JdbcClient jdbc;

	private final CodeHasher hasher;

	LoginCodeGuard(JdbcClient jdbc, CodeHasher hasher) {
		this.jdbc = jdbc;
		this.hasher = hasher;
	}

	/** The hashed keys of one attempt (no address key when the request has no client address). */
	Keys keys(String ip, String prefix) {
		String bucket = ClientRequests.addressBucket(ip);
		return new Keys((bucket != null) ? this.hasher.hmac(ADDRESS_PURPOSE, bucket) : null,
				this.hasher.hmac(PREFIX_PURPOSE, (prefix != null) ? prefix : ""));
	}

	/** Throws 429 {@code auth.rate_limited} when either key reached its limit in the current window. */
	void check(Keys keys, Instant now) {
		Instant window = windowStart(now);
		long retryAfter = Math.max(1, Duration.between(now, window.plus(WINDOW)).toSeconds());
		if (keys.address() != null && failures("ADDRESS", keys.address(), window) >= ADDRESS_LIMIT) {
			throw ApiException.tooManyRequests(AuthRateLimits.CODE, retryAfter);
		}
		if (failures("PREFIX", keys.prefix(), window) >= PREFIX_LIMIT) {
			throw ApiException.tooManyRequests(AuthRateLimits.CODE, retryAfter);
		}
	}

	/** Counts one failed attempt against both keys. */
	void failed(Keys keys, Instant now) {
		Instant window = windowStart(now);
		List<String[]> rows = new ArrayList<>(2);
		if (keys.address() != null) {
			rows.add(new String[] { "ADDRESS", keys.address() });
		}
		rows.add(new String[] { "PREFIX", keys.prefix() });
		for (String[] row : rows) {
			this.jdbc.sql("""
					insert into login_code_failure_counters (key_kind, key_hash, window_start, failures)
					values (:kind, :hash, :window, 1)
					on conflict (key_kind, key_hash, window_start)
					do update set failures = login_code_failure_counters.failures + 1""")
				.param("kind", row[0])
				.param("hash", row[1])
				.param("window", Timestamp.from(window))
				.update();
		}
	}

	/** Deletes the windows that ended before {@code before}; returns the number of rows removed. */
	int purgeBefore(Instant before) {
		return this.jdbc.sql("delete from login_code_failure_counters where window_start < :before")
			.param("before", Timestamp.from(before.minus(WINDOW)))
			.update();
	}

	private int failures(String kind, String hash, Instant window) {
		return this.jdbc.sql("""
				select failures from login_code_failure_counters
				where key_kind = :kind and key_hash = :hash and window_start = :window""")
			.param("kind", kind)
			.param("hash", hash)
			.param("window", Timestamp.from(window))
			.query(Integer.class)
			.optional()
			.orElse(0);
	}

	static Instant windowStart(Instant now) {
		long size = WINDOW.toMillis();
		return Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
	}

	record Keys(String address, String prefix) {
	}

}
