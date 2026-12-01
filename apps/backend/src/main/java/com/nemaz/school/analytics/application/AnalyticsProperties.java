package com.nemaz.school.analytics.application;

import java.time.Period;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.analytics.*}.
 *
 * @param recomputeDays how many of the newest complete school-local days the nightly job recomputes for every school (late
 * data, such as reads of an announcement or offline operations that arrive late, changes the figures of past days)
 * @param retention daily rows older than this are purged (25 months: two full years of comparison plus a month)
 */
@ConfigurationProperties("school.analytics")
public record AnalyticsProperties(@DefaultValue("8") int recomputeDays, @DefaultValue("P25M") Period retention) {
}
