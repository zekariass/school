package com.nemaz.school.payments.application;

import java.time.Duration;
import java.time.LocalTime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.payments.reconciliation.*}: how hard the reconciliation (M29) may ask the providers. Whether it runs at all and how far back
 * it looks are platform settings ({@code payments.reconciliation.enabled}, {@code payments.reconciliation.window_days}), not these.
 *
 * @param staleAfter an open payment older than this is asked about (the poller should have ended it long before)
 * @param recheckAfter how long after a check the same payment is asked about again (while it stays in the window)
 * @param maxCallsPerRun the most status queries one run makes; the rest wait for the next run
 * @param callsPerMinute status queries per provider and minute across instances (rate limit {@code payment-reconcile-provider}, fails
 * closed: a refused call ends the provider's part of the run)
 * @param maxConsecutiveErrors provider errors in a row after which the run stops asking that provider
 * @param maxBackoff the longest a payment whose provider failed waits before it is asked again (doubling from one hour)
 * @param dailyAt the time of day (UTC) after which the nightly run starts
 * @param staleRunAfter a run still RUNNING after this is taken as crashed and marked FAILED
 */
@ConfigurationProperties("school.payments.reconciliation")
public record ReconciliationProperties(@DefaultValue("PT2H") Duration staleAfter, @DefaultValue("P2D") Duration recheckAfter,
		@DefaultValue("500") int maxCallsPerRun, @DefaultValue("60") int callsPerMinute, @DefaultValue("3") int maxConsecutiveErrors,
		@DefaultValue("PT24H") Duration maxBackoff, @DefaultValue("02:30") LocalTime dailyAt, @DefaultValue("PT1H") Duration staleRunAfter) {
}
