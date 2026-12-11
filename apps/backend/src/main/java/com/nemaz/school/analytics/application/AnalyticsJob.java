package com.nemaz.school.analytics.application;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import com.nemaz.school.analytics.application.AnalyticsComputation.SchoolZone;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The nightly analytics jobs: recompute the newest school-local days of every school ({@code analytics.daily}) and purge rows
 * past retention ({@code analytics.purge}). Both are idempotent and safe to run twice. A school whose computation fails is
 * logged by exception class only and the others still run; the next night repairs it (the window overlaps).
 */
@Component
public class AnalyticsJob {

	private static final Logger log = LoggerFactory.getLogger(AnalyticsJob.class);

	private final AnalyticsComputation computation;

	private final MarketplaceComputation marketplace;

	private final AnalyticsProperties props;

	private final JdbcClient jdbc;

	private final Clock clock;

	AnalyticsJob(AnalyticsComputation computation, MarketplaceComputation marketplace, AnalyticsProperties props, JdbcClient jdbc, Clock clock) {
		this.computation = computation;
		this.marketplace = marketplace;
		this.props = props;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** @return the number of rows written (an Integer: ShedLock refuses primitive return types) */
	@Scheduled(cron = "0 40 2 * * *", zone = "UTC")
	@SchedulerLock(name = "analytics.daily", lockAtMostFor = "PT2H")
	public Integer computeDaily() {
		return run();
	}

	/** One pass of the nightly job; also what tests and operators call directly. */
	public Integer run() {
		int rows = 0;
		int failed = 0;
		for (SchoolZone school : this.computation.schools()) {
			try {
				rows += this.computation.computeLatest(school, this.props.recomputeDays());
			}
			catch (RuntimeException ex) {
				failed++;
				log.warn("Analytics computation failed for a school: {}", ex.getClass().getName());
			}
		}
		// M49: the tutor marketplace's counts per country (no school)
		for (MarketplaceComputation.CountryZone country : this.marketplace.countries()) {
			try {
				rows += this.marketplace.computeLatest(country, this.props.recomputeDays());
			}
			catch (RuntimeException ex) {
				failed++;
				log.warn("Marketplace analytics failed for a country: {}", ex.getClass().getName());
			}
		}
		log.info("Analytics wrote {} rows ({} schools or countries failed)", rows, failed);
		return rows;
	}

	/** @return the number of rows purged */
	@Scheduled(cron = "0 50 3 * * *", zone = "UTC")
	@SchedulerLock(name = "analytics.purge", lockAtMostFor = "PT30M")
	public Integer purgeExpired() {
		return purge();
	}

	/** Deletes the daily rows older than {@code school.analytics.retention}. */
	public Integer purge() {
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
		int n = this.jdbc.sql("delete from analytics_daily where day < :cutoff")
			.param("cutoff", Date.valueOf(today.minus(this.props.retention())))
			.update();
		n += this.jdbc.sql("delete from analytics_marketplace_daily where day < :cutoff")
			.param("cutoff", Date.valueOf(today.minus(this.props.retention())))
			.update();
		if (n > 0) {
			log.info("Analytics retention purged {} rows", n);
		}
		return n;
	}

}
