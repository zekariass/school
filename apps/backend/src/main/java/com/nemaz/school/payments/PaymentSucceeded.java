package com.nemaz.school.payments;

import java.time.Instant;
import java.util.UUID;

/**
 * A payment was verified with the provider (D30) and is SUCCEEDED. Published once, in the transaction that made it so; delivered
 * at least once (Modulith outbox), so a listener settles it idempotently by {@code paymentId}. Ids, amounts and codes only.
 *
 * @param paymentId the payment
 * @param payableType the owner's payable type
 * @param payableId the owner's payable id
 * @param schoolId the school the money went to; {@code null} for a platform charge
 * @param payerId the user who paid
 * @param providerCode the provider that collected it
 * @param amountMinor the amount the provider confirmed (equal to the payment's amount, or it would not have succeeded)
 * @param currencyCode ISO 4217
 * @param completedAt when the core recorded the success
 */
public record PaymentSucceeded(UUID paymentId, String payableType, UUID payableId, UUID schoolId, UUID payerId,
		String providerCode, long amountMinor, String currencyCode, Instant completedAt) {
}
