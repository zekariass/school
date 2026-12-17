package com.nemaz.school.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * One invoice of the platform. Ids, codes, dates and amounts only: no name, no phone, no text of a person.
 *
 * @param subscriberType {@code TUTOR} (M27) or {@code SCHOOL} (M31)
 * @param subscriberId the tutor's id (their user id); null after the tutor erased their profile
 * @param periodStart the period it covers (provisional until PAID: the period starts when the payment takes effect)
 * @param dueDate the last day it can be paid at the price it was issued at (UTC date)
 * @param paymentId the payment that paid it
 * @param providerCode the provider that collected it
 * @param voidReasonCode why it is void ({@code EXPIRED} when nobody paid in time)
 * @param studentCount a school's invoice (M31): the ACTIVE students counted when it was issued (what the price is for); null for a tutor
 * @param pricingMode a school's invoice: FLAT, BAND or PER_STUDENT; null for a tutor
 * @param sizeDiscountMinor the volume discount of the size tiers (0 without one); {@code standardAmountMinor} is the list amount
 * @param schoolDiscountMinor the school's own discount (0 without one); {@code amountMinor} = list − size discount − school discount
 * @param schoolDiscountBasisPoints the school's own discount in basis points, null without one
 */
@Schema(name = "PlatformInvoice")
public record PlatformInvoice(@NotNull UUID id, @NotNull String invoiceNo, @NotNull String subscriberType, UUID subscriberId, @NotNull String planCode,
		@NotNull String billingPeriod, @NotNull String countryCode, @NotNull String status, @NotNull LocalDate periodStart, @NotNull LocalDate periodEnd,
		@NotNull String currencyCode, long amountMinor, long standardAmountMinor, boolean promotional, @NotNull Instant issuedAt, @NotNull LocalDate dueDate,
		Instant paidAt, UUID paymentId, String providerCode, UUID subscriptionId, String voidReasonCode, Instant voidedAt, Integer studentCount,
		String pricingMode, long sizeDiscountMinor, long schoolDiscountMinor, Integer schoolDiscountBasisPoints) {
}
