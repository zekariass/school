package com.nemaz.school.system.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import javax.sql.DataSource;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.application.GrantCache;
import com.nemaz.school.authorization.application.GrantCache.GrantSet;
import com.nemaz.school.support.Personas;
import com.nemaz.school.tenancy.FeatureService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A load that began before an invalidation must not write its (old) answer into the cache afterwards: otherwise a change of a
 * school's features or settings, or of a user's roles, can be undone for the whole TTL by a request that was already running.
 */
@IntegrationTest
class CacheLateLoadTest {

	@Autowired
	CacheManager caches;

	@Autowired
	FeatureService features;

	@Autowired
	Personas personas;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	DataSource dataSource;

	@Autowired
	TransactionTemplate transactions;

	private UUID school;

	@AfterEach
	void removeWhatWasWritten() {
		if (this.school != null) {
			this.jdbc.update("delete from feature_overrides where school_id = ?", this.school);
			this.jdbc.update("delete from subscriptions where school_id = ?", this.school);
		}
	}

	@Test
	void aConfigurationLoadThatWasRunningWhileAFeatureWasSwitchedOnDoesNotHideTheChange() throws Exception {
		this.school = this.personas.newSchool("late-load");
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", this.school);
		Cache configuration = this.caches.getCache("school-configuration");
		configuration.clear();

		CompletableFuture<Boolean> slowReader;
		// holds the loader between its read of the feature overrides and its last query
		try (Connection blocker = this.dataSource.getConnection(); Statement statement = blocker.createStatement()) {
			blocker.setAutoCommit(false);
			statement.execute("lock table setting_definitions in access exclusive mode");
			// one transaction around the read tells us its backend, so that only our own loader is waited for
			CompletableFuture<Integer> backend = new CompletableFuture<>();
			slowReader = CompletableFuture.supplyAsync(() -> this.transactions.execute((status) -> {
				backend.complete(this.jdbc.queryForObject("select pg_backend_pid()", Integer.class));
				return this.features.isEnabled("grading", this.school);
			}));
			awaitBlocked(backend.get(10, TimeUnit.SECONDS));

			this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) values ('grading', 'SCHOOL', ?, true)",
					this.school);
			configuration.clear();
			blocker.rollback();
			blocker.setAutoCommit(true);
		}
		assertThat(slowReader.get(10, TimeUnit.SECONDS)).as("the reader that began before the change").isFalse();

		assertThat(this.features.isEnabled("grading", this.school)).as("the first read after the change").isTrue();
	}

	@Test
	void aLoadedValueIsNotCachedWhenTheEntryWasInvalidatedSinceTheMiss() {
		Cache grants = this.caches.getCache(GrantCache.CACHE_NAME);
		UUID evicted = UUID.randomUUID();
		UUID cleared = UUID.randomUUID();
		UUID untouched = UUID.randomUUID();
		GrantSet loaded = new GrantSet(List.of());

		assertThat(grants.get(evicted)).isNull();
		grants.evict(evicted);
		grants.put(evicted, loaded);
		assertThat(grants.get(evicted)).as("evicted while loading").isNull();

		assertThat(grants.get(cleared)).isNull();
		grants.clear();
		grants.put(cleared, loaded);
		assertThat(grants.get(cleared)).as("cleared while loading").isNull();

		assertThat(grants.get(untouched)).isNull();
		grants.put(untouched, loaded);
		assertThat(grants.get(untouched)).as("nothing happened while loading").isNotNull();
		grants.evict(untouched);
		assertThat(grants.get(untouched)).isNull();
	}

	@Test
	void onlyTheLatestMissesOfAThreadAreRememberedAndAForgottenOneStoresNothing() {
		Cache grants = this.caches.getCache(GrantCache.CACHE_NAME);
		GrantSet loaded = new GrantSet(List.of());
		// loads that never reached their put (they failed, or found nothing)
		List<UUID> keys = Stream.generate(UUID::randomUUID).limit(17).toList();
		keys.forEach((key) -> assertThat(grants.get(key)).isNull());

		grants.put(keys.getFirst(), loaded);
		grants.put(keys.get(1), loaded);

		assertThat(grants.get(keys.getFirst())).as("pushed out by sixteen later misses").isNull();
		assertThat(grants.get(keys.get(1))).as("still remembered").isNotNull();
		grants.evict(keys.get(1));
	}

	private void awaitBlocked(int backend) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while (!this.jdbc.queryForObject(
				"select exists (select 1 from pg_locks where relation = 'setting_definitions'::regclass and not granted and pid = ?)",
				Boolean.class, backend)) {
			assertThat(System.nanoTime()).as("the loader never reached the lock").isLessThan(deadline);
			Thread.sleep(10);
		}
	}

}
