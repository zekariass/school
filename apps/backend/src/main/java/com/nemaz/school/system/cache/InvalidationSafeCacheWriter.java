package com.nemaz.school.system.cache;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.springframework.data.redis.cache.CacheStatistics;
import org.springframework.data.redis.cache.CacheStatisticsCollector;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.ReturnType;

/**
 * Stops a load that was already running from undoing an invalidation. {@code @Cacheable} reads, misses, loads and then puts;
 * an eviction between the load and the put would be overwritten by the old value, which would then be served for the whole TTL
 * (switched features, changed settings, revoked roles).
 *
 * <p>
 * A miss takes a lease on the key in Redis (shared by everybody loading it, so a busy key still fills), eviction and clearing
 * delete the lease before the value, and the put stores the value only while the lease it missed under still exists, in one
 * script. So it holds across instances. When in doubt the value is not cached.
 *
 * <p>
 * Only blocking lookups are supported ({@code get} then {@code put} on one thread, as {@code @Cacheable} does), which is all this
 * application uses. A {@code put} that does not follow a miss on its thread stores nothing, and the writes that could not be
 * guarded ({@code putIfAbsent}, asynchronous {@code retrieve}/{@code store}) are refused with an exception.
 */
class InvalidationSafeCacheWriter implements RedisCacheWriter {

	private static final byte[] LEASE_PREFIX = bytes("cache-lease::");

	/** A load that takes longer is simply not cached. */
	private static final byte[] LEASE_MILLIS = bytes("60000");

	private static final byte[] TAKE_LEASE = bytes("""
			local lease = redis.call('get', KEYS[1])
			if not lease then
			  lease = ARGV[1]
			end
			redis.call('set', KEYS[1], lease, 'PX', ARGV[2])
			return lease
			""");

	private static final byte[] PUT_WHILE_LEASED = bytes("""
			if redis.call('get', KEYS[1]) ~= ARGV[1] then
			  return 0
			end
			if ARGV[3] == '0' then
			  redis.call('set', KEYS[2], ARGV[2])
			else
			  redis.call('set', KEYS[2], ARGV[2], 'PX', ARGV[3])
			end
			return 1
			""");

	/** Misses remembered per thread. One that never reaches a put (the load failed or found nothing) is dropped in time. */
	private static final int MAX_PENDING = 16;

	private final RedisCacheWriter delegate;

	/** The leases of this thread's misses that have not been followed by a put. */
	private final ThreadLocal<Map<String, byte[]>> pending;

	InvalidationSafeCacheWriter(RedisCacheWriter delegate) {
		this(delegate, ThreadLocal.withInitial(InvalidationSafeCacheWriter::boundedMap));
	}

	private InvalidationSafeCacheWriter(RedisCacheWriter delegate, ThreadLocal<Map<String, byte[]>> pending) {
		this.delegate = delegate;
		this.pending = pending;
	}

	@Override
	public byte[] get(String name, byte[] key) {
		return get(name, key, (Duration) null);
	}

	@Override
	public byte[] get(String name, byte[] key, Duration ttl) {
		String id = id(name, key);
		// noted first: if anything below fails, the following put finds no matching lease and stores nothing
		byte[] proposed = bytes(UUID.randomUUID().toString());
		// removed first, so that the entry counts as the newest again
		this.pending.get().remove(id);
		this.pending.get().put(id, proposed);
		byte[] value = (ttl != null) ? this.delegate.get(name, key, ttl) : this.delegate.get(name, key);
		if (value != null) {
			this.pending.get().remove(id);
			return value;
		}
		byte[] lease = this.delegate.execute((connection) -> connection.scriptingCommands()
			.eval(TAKE_LEASE, ReturnType.VALUE, 1, leaseKey(key), proposed, LEASE_MILLIS));
		this.pending.get().put(id, lease);
		return null;
	}

	@Override
	public void put(String name, byte[] key, byte[] value, Duration ttl) {
		byte[] lease = this.pending.get().remove(id(name, key));
		if (lease == null) {
			// not the result of a load that is still remembered: nothing says the value is current
			return;
		}
		long millis = (ttl == null || ttl.isNegative()) ? 0 : ttl.toMillis();
		this.delegate.execute((connection) -> connection.scriptingCommands()
			.<Long>eval(PUT_WHILE_LEASED, ReturnType.INTEGER, 2, leaseKey(key), key, lease, value, bytes(Long.toString(millis))));
	}

	@Override
	public void evict(String name, byte[] key) {
		// the lease first: a put between the two deletes is then refused; the value goes even if that fails
		try {
			this.delegate.evict(name, leaseKey(key));
		}
		finally {
			this.delegate.evict(name, key);
		}
	}

	@Override
	public void clear(String name, byte[] pattern) {
		try {
			this.delegate.clear(name, leaseKey(pattern));
		}
		finally {
			this.delegate.clear(name, pattern);
		}
	}

	@Override
	public byte[] putIfAbsent(String name, byte[] key, byte[] value, Duration ttl) {
		throw new UnsupportedOperationException("putIfAbsent is not guarded against invalidation");
	}

	@Override
	public boolean supportsAsyncRetrieve() {
		return false;
	}

	@Override
	public CompletableFuture<byte[]> retrieve(String name, byte[] key, Duration ttl) {
		throw new UnsupportedOperationException("Asynchronous cache reads are not guarded against invalidation");
	}

	@Override
	public CompletableFuture<Void> store(String name, byte[] key, byte[] value, Duration ttl) {
		throw new UnsupportedOperationException("Asynchronous cache writes are not guarded against invalidation");
	}

	@Override
	public <T> T execute(Function<RedisConnection, T> callback) {
		return this.delegate.execute(callback);
	}

	@Override
	public CacheStatistics getCacheStatistics(String cacheName) {
		return this.delegate.getCacheStatistics(cacheName);
	}

	@Override
	public void clearStatistics(String name) {
		this.delegate.clearStatistics(name);
	}

	@Override
	public RedisCacheWriter withStatisticsCollector(CacheStatisticsCollector cacheStatisticsCollector) {
		return new InvalidationSafeCacheWriter(this.delegate.withStatisticsCollector(cacheStatisticsCollector), this.pending);
	}

	private static Map<String, byte[]> boundedMap() {
		return new LinkedHashMap<>() {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
				return size() > MAX_PENDING;
			}
		};
	}

	private static byte[] leaseKey(byte[] key) {
		byte[] leaseKey = new byte[LEASE_PREFIX.length + key.length];
		System.arraycopy(LEASE_PREFIX, 0, leaseKey, 0, LEASE_PREFIX.length);
		System.arraycopy(key, 0, leaseKey, LEASE_PREFIX.length, key.length);
		return leaseKey;
	}

	private static String id(String name, byte[] key) {
		return name + '\n' + new String(key, StandardCharsets.UTF_8);
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
