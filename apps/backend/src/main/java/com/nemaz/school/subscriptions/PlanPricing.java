package com.nemaz.school.subscriptions;

import java.time.Instant;
import java.util.Optional;

/**
 * Prices of the platform's plans per country, read from {@code plan_prices} (a platform administrator edits them; nothing is a
 * constant in code). Versioned: a new price is a new row with an effective-from date, a retirement is a date, a promotion has an end.
 */
public interface PlanPricing {

	/**
	 * The price of one period of the plan in the country at {@code at}; empty when the plan does not exist, is not active, has no
	 * billing period, has no standard price for the country yet, or the price in force was retired: the country cannot be subscribed.
	 */
	Optional<PriceQuote> quote(String planCode, String countryCode, Instant at);

	/**
	 * The price of one period of a SCHOOL plan for a school of {@code students} students (M31), with the school's own discount
	 * ({@code schoolDiscountBp}, 0 for none) taken off. The standard version in force is read like {@link #quote}; promotions do not apply
	 * to school plans. Empty when the plan is not a school plan, cannot be bought (inactive, no period, no price, retired, a FLAT price of
	 * 0, a tiered version without tiers): the school cannot buy it in that country.
	 */
	Optional<SchoolPriceQuote> quoteForSchool(String planCode, String countryCode, Instant at, int students, int schoolDiscountBp);

}
