package com.nemaz.school.reports.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Background report settings ({@code school.reports.*}).
 *
 * @param retention how long a finished file stays available; the file is deleted after it (default 7 days)
 * @param historyRetention how long the row of a finished, failed or cancelled job (no file, no content) is kept for the list
 * @param maxRows the most rows one job may write; a report that goes beyond ends FAILED {@code report.too_large}
 * @param startsPerHour jobs one person may start per hour (fails closed)
 * @param leaseDuration how long a worker owns a job before another may take it over (renewed while it works)
 * @param stuckAfter a queued or running job without a live lease older than this is queued again
 * @param maxAttempts how often a job whose worker was lost is started again
 * @param signedUrlLifetime the life of the signed link of a download (never cached by the browser)
 * @param maxListed the most jobs one list answer holds
 * @param syncRowCap the most rows a synchronous report download holds; above it the answer is 413 and points to the background report
 */
@ConfigurationProperties("school.reports")
public record ReportProperties(@DefaultValue("P7D") Duration retention, @DefaultValue("P90D") Duration historyRetention,
		@DefaultValue("1000000") long maxRows, @DefaultValue("20") int startsPerHour, @DefaultValue("PT3M") Duration leaseDuration,
		@DefaultValue("PT5M") Duration stuckAfter, @DefaultValue("3") int maxAttempts,
		@DefaultValue("PT2M") Duration signedUrlLifetime, @DefaultValue("50") int maxListed, @DefaultValue("50000") int syncRowCap) {
}
