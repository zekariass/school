package com.nemaz.school.subscriptions;

import java.time.Instant;
import java.util.UUID;

/**
 * What a plan costs in a country at an instant, from the platform's versioned price list ({@code plan_prices}): the standard
 * price in force, or a promotion in force when it is lower. The caller copies it into what it issues (an invoice keeps the price
 * it was issued at, whatever the platform changes later).
 *
 * @param planId the plan
 * @param planCode the plan's code ({@code TUTOR_PRO})
 * @param priceId the price version the amount came from (the promotion's when one applies)
 * @param billingPeriod {@code MONTHLY}, {@code TERMLY}, {@code HALF_YEARLY} or {@code YEARLY}
 * @param periodMonths calendar months one period covers
 * @param countryCode the country the price is for
 * @param currencyCode ISO 4217
 * @param amountMinor what is charged for one period, in minor units
 * @param standardAmountMinor the list price (the same as {@code amountMinor} unless a promotion applies)
 * @param promotional whether a promotion applies
 * @param promotionEndsAt when the promotion ends (null without one)
 */
public record PriceQuote(UUID planId, String planCode, UUID priceId, String billingPeriod, int periodMonths, String countryCode,
		String currencyCode, long amountMinor, long standardAmountMinor, boolean promotional, Instant promotionEndsAt) {
}
