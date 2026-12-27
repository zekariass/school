package com.nemaz.school.translation.infrastructure;

import java.sql.Timestamp;
import java.time.Clock;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes cached machine translations older than {@code school.translation.cache-retention} (90 days by default), so translated
 * families' text is not kept longer than it is useful; a later "Translate" asks the provider again. Translations a person wrote
 * (an announcement's) are not in this table. Daily, ShedLock {@code translation.cache-purge}; returns {@code Integer}.
 */
@Component
public class TranslationCacheRetention {

	private final JdbcClient jdbc;

	private final TranslationProperties props;

	private final Clock clock;

	TranslationCacheRetention(JdbcClient jdbc, TranslationProperties props, Clock clock) {
		this.jdbc = jdbc;
		this.props = props;
		this.clock = clock;
	}

	@Scheduled(cron = "0 40 3 * * *", zone = "UTC")
	@SchedulerLock(name = "translation.cache-purge", lockAtMostFor = "PT30M")
	public Integer purgeJob() {
		return purge();
	}

	/** One pass (also what tests call): how many cached translations were deleted. */
	public Integer purge() {
		return this.jdbc.sql("delete from content_translations where is_machine and created_at < :before")
			.param("before", Timestamp.from(this.clock.instant().minus(this.props.cacheRetention())))
			.update();
	}

}
