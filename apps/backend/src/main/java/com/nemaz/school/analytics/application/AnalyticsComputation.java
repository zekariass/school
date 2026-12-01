package com.nemaz.school.analytics.application;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.analytics.domain.AnalyticsMetrics;
import com.nemaz.school.analytics.domain.AnalyticsMetrics.Kind;
import com.nemaz.school.analytics.domain.AnalyticsMetrics.Metric;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Computes and stores the daily aggregates of one school for a run of school-local days, replacing what those days held (so
 * every call is idempotent: running it twice, or after the sources changed, leaves exactly the figures of the sources now).
 * Nothing but metric names, codes and numbers passes through this class: the queries return no id.
 */
@Component
public class AnalyticsComputation {

	private static final Logger log = LoggerFactory.getLogger(AnalyticsComputation.class);

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	AnalyticsComputation(JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.clock = clock;
	}

	/** One stored figure (what the queries return). */
	record Row(LocalDate day, String metric, String dimension, long count, Long sum) {
	}

	/** A school as the job sees it: its zone and the day it was created (nothing earlier is computed). */
	record SchoolZone(UUID id, ZoneId zone, LocalDate createdOn) {
	}

	/** Every school with its zone (an unknown zone name falls back to UTC). */
	List<SchoolZone> schools() {
		return this.jdbc.sql("select id, timezone, created_at from schools order by id")
			.query(AnalyticsComputation::zoneRow)
			.list();
	}

	/** One school with its zone, or null when it does not exist. */
	SchoolZone school(UUID schoolId) {
		return this.jdbc.sql("select id, timezone, created_at from schools where id = :id")
			.param("id", schoolId)
			.query(AnalyticsComputation::zoneRow)
			.optional()
			.orElse(null);
	}

	private static SchoolZone zoneRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		ZoneId zone;
		try {
			zone = ZoneId.of(rs.getString("timezone"));
		}
		catch (DateTimeException ex) {
			zone = ZoneId.of("UTC");
		}
		Instant createdAt = rs.getTimestamp("created_at").toInstant();
		return new SchoolZone(rs.getObject("id", UUID.class), zone, LocalDate.ofInstant(createdAt, zone));
	}

	/**
	 * Computes the school's figures for {@code first..last} (school-local dates, inclusive) and stores them in one
	 * transaction.
	 *
	 * @return the number of rows stored
	 */
	public int compute(UUID schoolId, ZoneId zone, LocalDate first, LocalDate last) {
		if (last.isBefore(first)) {
			return 0;
		}
		Instant from = first.atStartOfDay(zone).toInstant();
		Instant to = last.plusDays(1).atStartOfDay(zone).toInstant();
		Instant from7 = first.minusDays(6).atStartOfDay(zone).toInstant();
		List<Row> rows = new ArrayList<>();
		for (String sql : AnalyticsQueries.WINDOWED) {
			rows.addAll(run(sql, schoolId, zone, first, last, from, to, from7));
		}
		rows.addAll(run(AnalyticsQueries.SNAPSHOT, schoolId, zone, first, last, from, to, from7));
		List<Row> stored = rows.stream().filter((r) -> keep(r, first, last)).toList();
		return this.tx.execute((status) -> replace(schoolId, first, last, stored));
	}

	/** Computes the newest {@code days} school-local days that are complete at the clock's instant. */
	public int computeLatest(SchoolZone school, int days) {
		LocalDate last = LocalDate.ofInstant(this.clock.instant(), school.zone()).minusDays(1);
		LocalDate first = last.minusDays(Math.max(1, days) - 1L);
		if (first.isBefore(school.createdOn())) {
			first = school.createdOn();
		}
		return compute(school.id(), school.zone(), first, last);
	}

	private List<Row> run(String sql, UUID schoolId, ZoneId zone, LocalDate first, LocalDate last, Instant from, Instant to,
			Instant from7) {
		return this.jdbc.sql(sql)
			.param("school", schoolId)
			.param("zone", zone.getId())
			.param("first", Date.valueOf(first))
			.param("last", Date.valueOf(last))
			.param("a", Timestamp.from(from))
			.param("b", Timestamp.from(to))
			.param("a7", Timestamp.from(from7))
			.query((rs, i) -> new Row(rs.getDate("day").toLocalDate(), rs.getString("metric"), rs.getString("dimension"),
					rs.getLong("n"), (rs.getObject("total") != null) ? rs.getLong("total") : null))
			.list();
	}

	/** A row is stored when its metric is known, its day is inside the run, and it is a gauge or not zero. */
	private static boolean keep(Row r, LocalDate first, LocalDate last) {
		Metric metric = AnalyticsMetrics.get(r.metric());
		if (metric == null) {
			log.warn("Analytics query returned an unknown metric and it was dropped");
			return false;
		}
		if (r.day().isBefore(first) || r.day().isAfter(last)) {
			return false;
		}
		return metric.kind() == Kind.GAUGE || r.count() > 0;
	}

	private int replace(UUID schoolId, LocalDate first, LocalDate last, List<Row> rows) {
		List<String> windowed = AnalyticsMetrics.ALL.stream().filter((m) -> !m.snapshot()).map(Metric::name).toList();
		List<String> snapshots = AnalyticsMetrics.ALL.stream().filter(Metric::snapshot).map(Metric::name).toList();
		this.jdbc.sql("delete from analytics_daily where school_id = :school and day between :first and :last and metric in (:metrics)")
			.param("school", schoolId)
			.param("first", Date.valueOf(first))
			.param("last", Date.valueOf(last))
			.param("metrics", windowed)
			.update();
		this.jdbc.sql("delete from analytics_daily where school_id = :school and day = :last and metric in (:metrics)")
			.param("school", schoolId)
			.param("last", Date.valueOf(last))
			.param("metrics", snapshots)
			.update();
		int n = 0;
		for (Row r : rows) {
			Metric metric = AnalyticsMetrics.get(r.metric());
			n += this.jdbc.sql("""
					insert into analytics_daily (day, school_id, metric, dimension, count, sum)
					values (:day, :school, :metric, :dimension, :count, :sum)
					on conflict (day, school_id, metric, dimension) do update set count = excluded.count, sum = excluded.sum""")
				.param("day", Date.valueOf(r.day()))
				.param("school", schoolId)
				.param("metric", r.metric())
				.param("dimension", AnalyticsMetrics.dimension(r.dimension()))
				.param("count", r.count())
				.param("sum", metric.carriesSum() ? r.sum() : null, java.sql.Types.BIGINT)
				.update();
		}
		return n;
	}

}
