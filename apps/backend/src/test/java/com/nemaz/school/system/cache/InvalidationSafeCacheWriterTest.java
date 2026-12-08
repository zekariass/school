package com.nemaz.school.system.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import org.springframework.data.redis.cache.RedisCacheWriter;

class InvalidationSafeCacheWriterTest {

	private static final byte[] KEY = "role-grants::1".getBytes(StandardCharsets.UTF_8);

	private static final byte[] PATTERN = "role-grants::*".getBytes(StandardCharsets.UTF_8);

	private final RedisCacheWriter redis = mock(RedisCacheWriter.class);

	private final InvalidationSafeCacheWriter writer = new InvalidationSafeCacheWriter(this.redis);

	@Test
	void theValueIsEvictedEvenWhenTheLeaseCannotBeDeleted() {
		// every key but the value's own is the lease's
		doThrow(new IllegalStateException("redis")).when(this.redis).evict(eq("role-grants"), argThat((byte[] key) -> key != KEY));

		assertThatThrownBy(() -> this.writer.evict("role-grants", KEY)).isInstanceOf(IllegalStateException.class);

		verify(this.redis).evict("role-grants", KEY);
	}

	@Test
	void theValuesAreClearedEvenWhenTheLeasesCannotBeDeleted() {
		doThrow(new IllegalStateException("redis")).when(this.redis)
			.clear(eq("role-grants"), argThat((byte[] pattern) -> pattern != PATTERN));

		assertThatThrownBy(() -> this.writer.clear("role-grants", PATTERN)).isInstanceOf(IllegalStateException.class);

		verify(this.redis).clear("role-grants", PATTERN);
	}

	@Test
	void writesThatCannotBeGuardedAreRefused() {
		Duration ttl = Duration.ofMinutes(1);

		assertThatThrownBy(() -> this.writer.putIfAbsent("role-grants", KEY, KEY, ttl))
			.isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> this.writer.store("role-grants", KEY, KEY, ttl)).isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> this.writer.retrieve("role-grants", KEY)).isInstanceOf(UnsupportedOperationException.class);
		assertThat(this.writer.supportsAsyncRetrieve()).isFalse();
		verifyNoInteractions(this.redis);
	}

}
