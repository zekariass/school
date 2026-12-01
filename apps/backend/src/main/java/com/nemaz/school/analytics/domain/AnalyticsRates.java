package com.nemaz.school.analytics.domain;

import java.util.List;

import com.nemaz.school.analytics.domain.AnalyticsMetrics.Field;

/**
 * The derived figures of the release gates: a rate is a sum of numerator parts over a sum of denominator parts of one week
 * (a part is a metric, optionally one dimension code, and its count or its sum). A RATIO is capped at 1 (a count of people
 * who left the roll can make a gauge ratio exceed it); a MEAN has no cap. The value is absent when the denominator is zero.
 */
public final class AnalyticsRates {

	public enum Type {

		RATIO, MEAN_SECONDS

	}

	/** @param dimension null = every dimension of the metric added up */
	public record Part(String metric, String dimension, Field field) {

		static Part count(String metric) {
			return new Part(metric, null, Field.COUNT);
		}

		static Part count(String metric, String dimension) {
			return new Part(metric, dimension, Field.COUNT);
		}

		static Part sum(String metric) {
			return new Part(metric, null, Field.SUM);
		}

	}

	public record Rate(String name, Type type, String description, List<Part> numerator, List<Part> denominator) {
	}

	public static final List<Rate> ALL = List.of(
			new Rate("teachers.weekly_active_rate", Type.RATIO, "Active teachers (a write in the 7 days) over teachers on the staff list",
					List.of(Part.count(AnalyticsMetrics.TEACHERS_ACTIVE)), List.of(Part.count(AnalyticsMetrics.TEACHERS_ENROLLED))),
			new Rate("import.success_rate", Type.RATIO, "Roster imports completed over completed plus failed",
					List.of(Part.count(AnalyticsMetrics.IMPORT_COMPLETED)),
					List.of(Part.count(AnalyticsMetrics.IMPORT_COMPLETED), Part.count(AnalyticsMetrics.IMPORT_FAILED))),
			new Rate("guardian.link.completion_rate", Type.RATIO, "Guardian links verified over links requested in the same week",
					List.of(Part.count(AnalyticsMetrics.GUARDIAN_LINK_COMPLETED)), List.of(Part.count(AnalyticsMetrics.GUARDIAN_LINK_REQUESTED))),
			new Rate("announcement.delivery_rate", Type.RATIO, "Announcement recipients notified over recipients",
					List.of(Part.count(AnalyticsMetrics.ANNOUNCEMENT_DELIVERED)), List.of(Part.count(AnalyticsMetrics.ANNOUNCEMENT_RECIPIENTS))),
			new Rate("announcement.guardian_read_rate", Type.RATIO, "Guardian recipients who opened the announcement over guardian recipients",
					List.of(Part.count(AnalyticsMetrics.ANNOUNCEMENT_READ, "GUARDIAN")),
					List.of(Part.count(AnalyticsMetrics.ANNOUNCEMENT_RECIPIENTS, "GUARDIAN"))),
			new Rate("attendance.mean_completion_seconds", Type.MEAN_SECONDS, "Mean seconds from the first to the last mark of a roll",
					List.of(Part.sum(AnalyticsMetrics.ATTENDANCE_COMPLETION_SECONDS)),
					List.of(Part.count(AnalyticsMetrics.ATTENDANCE_COMPLETION_SECONDS))),
			new Rate("sync.success_rate", Type.RATIO, "Offline operations applied (or already applied) over all received",
					List.of(Part.count(AnalyticsMetrics.SYNC_APPLIED), Part.count(AnalyticsMetrics.SYNC_DUPLICATE)),
					List.of(Part.count(AnalyticsMetrics.SYNC_APPLIED), Part.count(AnalyticsMetrics.SYNC_DUPLICATE),
							Part.count(AnalyticsMetrics.SYNC_REJECTED), Part.count(AnalyticsMetrics.SYNC_CONFLICT))),
			new Rate("report.mean_first_response_seconds", Type.MEAN_SECONDS, "Mean seconds from a case opening to its first human response",
					List.of(Part.sum(AnalyticsMetrics.REPORT_FIRST_RESPONSE_SECONDS)),
					List.of(Part.count(AnalyticsMetrics.REPORT_FIRST_RESPONSE_SECONDS))),
			new Rate("portfolio.participation_rate", Type.RATIO, "Students with a portfolio item in the 7 days over enrolled students",
					List.of(Part.count(AnalyticsMetrics.PORTFOLIO_PARTICIPATING)), List.of(Part.count(AnalyticsMetrics.STUDENTS_ENROLLED))));

	private AnalyticsRates() {
	}

}
