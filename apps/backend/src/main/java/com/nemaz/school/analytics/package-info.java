/**
 * First-party release-gate analytics (Implementation Plan M14a, docs/Spec_Review.md D44, spec section 133).
 * <p>
 * <b>What it is.</b> One table of <em>daily per-school aggregates</em> ({@code analytics_daily}: day, school, metric name, an
 * optional dimension code, a count and an optional sum) in the platform's own database. No third-party analytics service, no
 * client SDK, no event stream from the apps, no tracking of individuals. There is no user, student, child, guardian, name, note,
 * free text, device, session or address anywhere in it ({@code AnalyticsSchemaTest} fails the build if a column outside the
 * allowlist appears).
 * <p>
 * <b>How the numbers get there.</b> A nightly job ({@code AnalyticsJob}, ShedLock {@code analytics.daily}) computes every figure
 * from the platform's own tables with aggregate SQL ({@code AnalyticsQueries}); people are counted inside the database
 * ({@code count(distinct ...)}) and never reach the application. It recomputes the last
 * {@code school.analytics.recompute-days} (default 8) <em>school-local</em> days of every school and replaces the rows of those
 * days (delete and insert in one transaction), so a re-run, a retry or a late correction (a read, a sync operation that arrived
 * late) can never double-count: the job is idempotent by overwrite, which is why there is no event ledger and no per-event key
 * (an event key would itself be a record about one action). Domain modules publish nothing for analytics and this module has no
 * Java dependency on them; it reads their tables read-only, like {@code platformadmin} does for system health.
 * <p>
 * <b>Metrics</b> are the constants of {@link com.nemaz.school.analytics.domain.AnalyticsMetrics}: COUNTERs (summed over a week)
 * and GAUGEs (the last day of the week; rolling seven-day distinct counts and snapshots). <b>To add a metric:</b> add its
 * constant to {@code AnalyticsMetrics}, its SQL to {@code AnalyticsQueries} (rows of day, metric, dimension, count, sum; never
 * select an id into the result), a derived rate to {@code AnalyticsRates} if it has a denominator, and a test with a school of
 * its own in {@code AnalyticsMetricsTest}.
 * <p>
 * <b>Reading.</b> {@code GET /api/v1/platform/analytics/release-gates} ({@code platform.analytics.read}, platform administrators)
 * and {@code GET /api/v1/schools/{schoolId}/analytics/summary} ({@code school.settings.manage}: the school's own numbers; 404 for
 * anybody who cannot see the school). Both answer weekly figures (ISO weeks, Monday to Sunday, taken over the school-local
 * dates stored in {@code day}), at most 26 weeks. Rows are purged after {@code school.analytics.retention} (25 months).
 * <p>
 * <b>The tutor marketplace (M49).</b> The marketplace has no school, so its counts are a second table with the same rules,
 * {@code analytics_marketplace_daily} (day, <em>country</em>, metric {@code marketplace.*}, dimension code, count, sum), computed by the
 * same nightly job per country and country-local day ({@code MarketplaceComputation}, {@code MarketplaceQueries},
 * {@link com.nemaz.school.analytics.domain.MarketplaceMetrics}) and read by the {@code tutoring} module's finance reports through
 * {@link com.nemaz.school.analytics.MarketplaceFigures}. Money is not stored here: the reports read it live from the ledgers.
 */
@ApplicationModule(displayName = "Release-gate analytics")
package com.nemaz.school.analytics;

import org.springframework.modulith.ApplicationModule;
