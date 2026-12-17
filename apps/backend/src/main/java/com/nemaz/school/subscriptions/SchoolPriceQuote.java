package com.nemaz.school.subscriptions;

/**
 * What one period (a year) of a school plan costs a school of a given size in a country at an instant (M31): the price version in
 * force and the breakdown of {@link SchoolPriceCalculator}. The caller copies it into the invoice it issues.
 *
 * @param price the version the amounts come from; its {@code amountMinor} is what is charged and its {@code standardAmountMinor} the
 * list amount (before both discounts); never a promotion
 * @param breakdown how the amount was made (the student count, the size discount, the school's discount, the lines)
 * @param maxStudents the plan's own student limit ({@code max_students} entitlement), null without one
 * @param fits whether the counted students fit the plan's limit (a school larger than a plan cannot buy it)
 */
public record SchoolPriceQuote(PriceQuote price, SchoolPriceCalculator.Breakdown breakdown, Long maxStudents, boolean fits) {
}
