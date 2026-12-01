package com.nemaz.school.analytics.application;

import java.sql.Date;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.analytics.domain.AnalyticsMetrics;
import com.nemaz.school.analytics.domain.AnalyticsMetrics.Field;
import com.nemaz.school.analytics.domain.AnalyticsRates;
import com.nemaz.school.analytics.domain.AnalyticsRates.Part;
import com.nemaz.school.analytics.domain.AnalyticsRates.Rate;
import com.nemaz.school.common.error.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Weekly release-gate figures from {@code analytics_daily}. Weeks are ISO weeks (Monday to Sunday) over the school-local dates
 * stored in {@code day}, so no time-zone conversion happens here; the requested range is widened to whole weeks and may cover at
 * most {@link #MAX_WEEKS}. A COUNTER is summed over the week, a GAUGE takes the value of its last stored day (per school, then
 * added up across schools). The answer carries metric names, dimension codes, dates and numbers only.
 */
@Service
public class ReleaseGateService {

	public static final int MAX_WEEKS = 26;

	private static final int DEFAULT_WEEKS = 8;

	private final JdbcClient jdbc;

	private final Clock clock;

	ReleaseGateService(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Schema(name = "ReleaseGateReport", description = """
			Weekly release-gate figures (ISO weeks over school-local dates). Metric names, dimension codes, dates and numbers only: \
			no person, no child, no free text""")
	public record Report(@NotNull LocalDate from, @NotNull LocalDate to, @NotNull List<Week> weeks) {
	}

	@Schema(name = "ReleaseGateWeek")
	public record Week(@NotNull @Schema(description = "The Monday of the ISO week") LocalDate weekStart, @NotNull LocalDate weekEnd,
			@NotNull @Schema(description = "Schools that stored figures in the week (1 for a single school)") long schoolsReporting,
			@NotNull List<Figure> metrics, @NotNull List<RateFigure> rates) {
	}

	@Schema(name = "ReleaseGateFigure")
	public record Figure(@NotNull @Schema(description = "A name from the metric catalogue, e.g. import.completed") String metric,
			@Schema(description = "A code (a role, an import type, a sync operation type); absent when the metric has none") String dimension,
			@NotNull long count, @Schema(description = "Total seconds; only for the metrics that carry one") Long sum) {
	}

	@Schema(name = "ReleaseGateRate", description = "A derived figure; value is absent when the denominator is zero")
	public record RateFigure(@NotNull String rate, @NotNull @Schema(allowableValues = { "RATIO", "MEAN_SECONDS" }) String type,
			@NotNull long numerator, @NotNull long denominator, Double value) {
	}

	/**
	 * @param schoolId one school, or null for the whole platform (the caller has checked the right to ask)
	 * @param from first day wanted (null: eight weeks back), widened to its Monday
	 * @param to last day wanted (null: yesterday in UTC), widened to its Sunday
	 */
	public Report report(UUID schoolId, LocalDate from, LocalDate to) {
		LocalDate lastDay = (to != null) ? to : LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC).minusDays(1);
		LocalDate firstDay = (from != null) ? from : lastDay.minusWeeks(DEFAULT_WEEKS - 1L);
		if (firstDay.isAfter(lastDay)) {
			throw ApiException.unprocessable("analytics.range_invalid");
		}
		LocalDate start = firstDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		LocalDate end = lastDay.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
		long weeks = (ChronoUnit.DAYS.between(start, end) + 1) / 7;
		if (weeks > MAX_WEEKS) {
			throw ApiException.unprocessable("analytics.range_too_large", MAX_WEEKS);
		}
		if (schoolId != null && !this.jdbc.sql("select exists (select 1 from schools where id = :id)")
			.param("id", schoolId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.notFound("school.not_found");
		}
		Map<LocalDate, Map<String, long[]>> series = new LinkedHashMap<>();
		Map<LocalDate, List<Figure>> figures = new LinkedHashMap<>();
		for (LocalDate week = start; !week.isAfter(end); week = week.plusWeeks(1)) {
			series.put(week, new LinkedHashMap<>());
			figures.put(week, new ArrayList<>());
		}
		String schoolFilter = (schoolId != null) ? " and school_id = :school" : "";
		JdbcClient.StatementSpec figuresQuery = this.jdbc.sql("""
				select week, metric, dimension, sum(c)::bigint as n, sum(s)::bigint as total
				from (
				  select date_trunc('week', d.day)::date as week, d.school_id, d.metric, d.dimension,
				         case when d.metric in (:gauges) then (array_agg(d.count order by d.day desc))[1] else sum(d.count) end as c,
				         case when d.metric in (:gauges) then (array_agg(d.sum order by d.day desc))[1] else sum(d.sum) end as s
				  from analytics_daily d
				  where d.day between :from and :to""" + schoolFilter + """

				  group by 1, 2, 3, 4) t
				group by week, metric, dimension
				order by week, metric, dimension""")
			.param("gauges", AnalyticsMetrics.gaugeNames())
			.param("from", Date.valueOf(start))
			.param("to", Date.valueOf(end));
		if (schoolId != null) {
			figuresQuery = figuresQuery.param("school", schoolId);
		}
		figuresQuery.query((rs) -> {
			LocalDate week = rs.getDate("week").toLocalDate();
			String dimension = rs.getString("dimension");
			long n = rs.getLong("n");
			Long total = (rs.getObject("total") != null) ? rs.getLong("total") : null;
			String metric = rs.getString("metric");
			series.get(week).put(metric + "|" + dimension, new long[] { n, (total != null) ? total : 0 });
			figures.get(week).add(new Figure(metric, dimension.isEmpty() ? null : dimension, n, total));
		});

		Map<LocalDate, Long> schools = new LinkedHashMap<>();
		JdbcClient.StatementSpec schoolsQuery = this.jdbc.sql("""
				select date_trunc('week', day)::date as week, count(distinct school_id) as n
				from analytics_daily where day between :from and :to""" + schoolFilter + " group by 1")
			.param("from", Date.valueOf(start))
			.param("to", Date.valueOf(end));
		if (schoolId != null) {
			schoolsQuery = schoolsQuery.param("school", schoolId);
		}
		schoolsQuery.query((rs) -> {
			schools.put(rs.getDate("week").toLocalDate(), rs.getLong("n"));
		});

		List<Week> result = new ArrayList<>();
		for (LocalDate week = start; !week.isAfter(end); week = week.plusWeeks(1)) {
			List<RateFigure> rates = new ArrayList<>();
			for (Rate rate : AnalyticsRates.ALL) {
				rates.add(rateOf(rate, series.get(week)));
			}
			result.add(new Week(week, week.plusDays(6), schools.getOrDefault(week, 0L), figures.get(week), rates));
		}
		return new Report(start, end, result);
	}

	private static RateFigure rateOf(Rate rate, Map<String, long[]> week) {
		long numerator = total(rate.numerator(), week);
		long denominator = total(rate.denominator(), week);
		Double value = null;
		if (denominator > 0) {
			double raw = (double) numerator / denominator;
			value = Math.round(((rate.type() == AnalyticsRates.Type.RATIO) ? Math.min(1.0, raw) : raw) * 10_000d) / 10_000d;
		}
		return new RateFigure(rate.name(), rate.type().name(), numerator, denominator, value);
	}

	private static long total(List<Part> parts, Map<String, long[]> week) {
		long total = 0;
		for (Part part : parts) {
			for (Map.Entry<String, long[]> entry : week.entrySet()) {
				int bar = entry.getKey().indexOf('|');
				String metric = entry.getKey().substring(0, bar);
				String dimension = entry.getKey().substring(bar + 1);
				if (metric.equals(part.metric()) && (part.dimension() == null || part.dimension().equals(dimension))) {
					total += entry.getValue()[(part.field() == Field.SUM) ? 1 : 0];
				}
			}
		}
		return total;
	}

}
