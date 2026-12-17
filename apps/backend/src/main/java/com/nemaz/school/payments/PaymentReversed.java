package com.nemaz.school.payments;

import java.time.Instant;
import java.util.UUID;

/**
 * Platform finance marked a verified successful payment REVERSED (M29): the money went back to the payer outside the system (a refund
 * made by hand) or the provider took it back (a chargeback). Published once, in the transaction that reversed the payment, after the
 * payable's owner reversed its own effects in that same transaction ({@link PayableReversal}). Delivered at least once (Modulith
 * outbox): a listener (the school settlement ledger) reacts idempotently by {@code paymentId}. Ids and codes only: no amount, no
 * reference, no person.
 *
 * @param paymentId the payment, now REVERSED
 * @param payableType the owner's payable type
 * @param payableId the owner's payable id
 * @param schoolId the school the money had gone to; {@code null} for a platform charge
 * @param reversalId the {@code payment_reversals} row
 * @param reasonCode REFUND_OUTSIDE, CHARGEBACK, PROVIDER_REVERSED or OTHER
 * @param reversedAt when finance recorded it
 */
public record PaymentReversed(UUID paymentId, String payableType, UUID payableId, UUID schoolId, UUID reversalId, String reasonCode,
		Instant reversedAt) {
}
