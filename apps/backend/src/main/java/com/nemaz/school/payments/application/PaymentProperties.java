package com.nemaz.school.payments.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.payments.*}: limits and timings of the payment core. No credentials live here: each provider adapter has its own
 * properties (secrets store), with a redacting {@code toString}.
 *
 * @param checkoutTtl how long a checkout stays open for the payer
 * @param expiryGrace how long after its checkout expired an unpaid payment is still asked about before it is CANCELLED
 * @param webhookMaxBytes the largest webhook body read; a larger one is refused (413) before its signature is checked
 * @param webhookPerMinute webhooks accepted per provider and client address per minute (fails closed)
 * @param initiatePerHour payment attempts per payer per hour (fails closed: each one opens a checkout at the provider)
 * @param confirmPerMinute status checks a payer may ask for per minute (fails closed: each one is a provider call)
 * @param pollBatch payments the status poller checks per run
 * @param pollMaxBackoff the longest wait between two automatic status checks of one payment
 * @param returnUrl where a provider sends the payer back after checkout (the web app's page; optional until a real provider
 * exists)
 * @param reconciliationMaxDays the longest range of the reconciliation report
 */
@ConfigurationProperties("school.payments")
public record PaymentProperties(@DefaultValue("PT30M") Duration checkoutTtl, @DefaultValue("PT15M") Duration expiryGrace,
		@DefaultValue("65536") int webhookMaxBytes, @DefaultValue("300") int webhookPerMinute,
		@DefaultValue("20") int initiatePerHour, @DefaultValue("10") int confirmPerMinute, @DefaultValue("50") int pollBatch,
		@DefaultValue("PT1H") Duration pollMaxBackoff, String returnUrl, @DefaultValue("93") int reconciliationMaxDays) {
}
