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
import java.util.Map;

import com.nemaz.school.analytics.MarketplaceFigures;
import com.nemaz.school.analytics.domain.AnalyticsMetrics;
import com.nemaz.school.analytics.domain.AnalyticsMetrics.Kind;
import com.nemaz.school.analytics.domain.AnalyticsMetrics.Metric;
import com.nemaz.school.analytics.domain.MarketplaceMetrics;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Computes and stores the marketplace's daily counts of one country for a run of country-local days, replacing what those days held
 * (idempotent by overwrite, like the schools' figures), and answers them summed over a range ({@link MarketplaceFigures}). Nothing but
 * metric names, codes and numbers passes through.
 */
@Component
class MarketplaceComputation implements MarketplaceFigures {

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	MarketplaceComputation(JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.clock = clock;
	}

	record CountryZone(String code, ZoneId zone) {
	}

	List<CountryZone> countries() {
		return this.jdbc.sql("select code, default_timezone from countries order by code")
			.query((rs, i) -> {
				ZoneId zone;
				try {
					zone = ZoneId.of(rs.getString("default_timezone"));
				}
				catch (DateTimeException ex) {
					zone = ZoneId.of("UTC");
				}
				return new CountryZone(rs.getString("code").trim(), zone);
			})
			.list();
	}

	/** The newest {@code days} country-local days that are complete at the clock's instant. */
	int computeLatest(CountryZone country, int days) {
		LocalDate last = LocalDate.ofInstant(this.clock.instant(), country.zone()).minusDays(1);
		return compute(country.code(), country.zone(), last.minusDays(Math.max(1, days) - 1L), last);
	}

	/** Computes {@code first..last} (country-local, inclusive) and stores it in one transaction; the number of rows stored. */
	int compute(String country, ZoneId zone, LocalDate first, LocalDate last) {
		if (last.isBefore(first)) {
			return 0;
		}
		Instant from = first.atStartOfDay(zone).toInstant();
		Instant to = last.plusDays(1).atStartOfDay(zone).toInstant();
		List<AnalyticsComputation.Row> rows = new ArrayList<>();
		for (String sql : MarketplaceQueries.WINDOWED) {
			rows.addAll(run(sql, country, zone, first, last, from, to));
		}
		rows.addAll(run(MarketplaceQueries.SNAPSHOT, country, zone, first, last, from, to));
		List<AnalyticsComputation.Row> stored = rows.stream().filter((r) -> keep(r, first, last)).toList();
		Integer n = this.tx.execute((status) -> replace(country, first, last, stored));
		return (n == null) ? 0 : n;
	}

	private List<AnalyticsComputation.Row> run(String sql, String country, ZoneId zone, LocalDate first, LocalDate last, Instant from, Instant to) {
		return this.jdbc.sql(sql)
			.param("country", country)
			.param("zone", zone.getId())
			.param("first", Date.valueOf(first))
			.param("last", Date.valueOf(last))
			.param("a", Timestamp.from(from))
			.param("b", Timestamp.from(to))
			.query((rs, i) -> new AnalyticsComputation.Row(rs.getDate("day").toLocalDate(), rs.getString("metric"), rs.getString("dimension"),
					rs.getLong("n"), (rs.getObject("total") != null) ? rs.getLong("total") : null))
			.list();
	}

	private static boolean keep(AnalyticsComputation.Row r, LocalDate first, LocalDate last) {
		Metric metric = MarketplaceMetrics.get(r.metric());
		if (metric == null || r.day().isBefore(first) || r.day().isAfter(last)) {
			return false;
		}
		return metric.kind() == Kind.GAUGE || r.count() > 0;
	}

	private int replace(String country, LocalDate first, LocalDate last, List<AnalyticsComputation.Row> rows) {
		List<String> windowed = MarketplaceMetrics.ALL.stream().filter((m) -> !m.snapshot()).map(Metric::name).toList();
		List<String> snapshots = MarketplaceMetrics.ALL.stream().filter(Metric::snapshot).map(Metric::name).toList();
		this.jdbc.sql("delete from analytics_marketplace_daily where country_code = :c and day between :first and :last and metric in (:m)")
			.param("c", country)
			.param("first", Date.valueOf(first))
			.param("last", Date.valueOf(last))
			.param("m", windowed)
			.update();
		this.jdbc.sql("delete from analytics_marketplace_daily where country_code = :c and day = :last and metric in (:m)")
			.param("c", country)
			.param("last", Date.valueOf(last))
			.param("m", snapshots)
			.update();
		int n = 0;
		for (AnalyticsComputation.Row r : rows) {
			Metric metric = MarketplaceMetrics.get(r.metric());
			n += this.jdbc.sql("""
					insert into analytics_marketplace_daily (day, country_code, metric, dimension, count, sum)
					values (:day, :c, :metric, :dimension, :count, :sum)
					on conflict (day, country_code, metric, dimension) do update set count = excluded.count, sum = excluded.sum""")
				.param("day", Date.valueOf(r.day()))
				.param("c", country)
				.param("metric", r.metric())
				.param("dimension", AnalyticsMetrics.dimension(r.dimension()))
				.param("count", r.count())
				.param("sum", metric.carriesSum() ? r.sum() : null, java.sql.Types.BIGINT)
				.update();
		}
		return n;
	}

	// --- reading (MarketplaceFigures) ------------------------------------------------------------------

	@Override
	@Transactional(readOnly = true)
	public List<Figure> figures(LocalDate from, LocalDate to, String countryCode) {
		List<String> counters = MarketplaceMetrics.ALL.stream().filter((m) -> m.kind() == Kind.COUNTER).map(Metric::name).toList();
		List<Figure> out = new ArrayList<>(this.jdbc.sql("""
				select metric, dimension, sum(count) as n, sum(sum) as total from analytics_marketplace_daily
				 where day between :from and :to and (cast(:c as text) is null or country_code = :c) and metric in (:m)
				 group by metric, dimension order by metric, dimension""")
			.param("from", Date.valueOf(from))
			.param("to", Date.valueOf(to))
			.param("c", countryCode)
			.param("m", counters)
			.query((rs, i) -> new Figure(rs.getString("metric"), rs.getString("dimension"), rs.getLong("n"),
					(rs.getObject("total") != null) ? rs.getLong("total") : null))
			.list());
		// gauges: the value of the latest stored day not after the range's end, per country, summed over the countries
		List<String> gauges = MarketplaceMetrics.ALL.stream().filter((m) -> m.kind() == Kind.GAUGE).map(Metric::name).toList();
		out.addAll(this.jdbc.sql("""
				select d.metric, d.dimension, sum(d.count) as n from analytics_marketplace_daily d
				 where d.metric in (:m) and (cast(:c as text) is null or d.country_code = :c)
				   and d.day = (select max(d2.day) from analytics_marketplace_daily d2 where d2.country_code = d.country_code and d2.metric = d.metric
				                 and d2.day <= :to)
				 group by d.metric, d.dimension order by d.metric, d.dimension""")
			.param("m", gauges)
			.param("c", countryCode)
			.param("to", Date.valueOf(to))
			.query((rs, i) -> new Figure(rs.getString("metric"), rs.getString("dimension"), rs.getLong("n"), null))
			.list());
		return out;
	}

	@Override
	public Map<String, String> metricDescriptions() {
		Map<String, String> map = new java.util.LinkedHashMap<>();
		MarketplaceMetrics.ALL.forEach((m) -> map.put(m.name(), m.description()));
		return map;
	}

	@Override
	public int recompute(String countryCode, LocalDate from, LocalDate to) {
		ZoneId zone = countries().stream().filter((c) -> c.code().equals(countryCode)).map(CountryZone::zone).findFirst().orElse(ZoneId.of("UTC"));
		return compute(countryCode, zone, from, to);
	}

}
