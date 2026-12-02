package com.nemaz.school.payments;

import java.util.UUID;

/**
 * A payment ended without money: the provider reported it failed or cancelled, or its checkout expired unpaid. The payable is
 * still due. Delivered at least once. A payment that ended this way can still turn SUCCEEDED later if the provider confirms a
 * late success (then {@link PaymentSucceeded} follows), so an owner never treats this event as final.
 *
 * @param paymentId the payment
 * @param payableType the owner's payable type
 * @param payableId the owner's payable id
 * @param schoolId the school, or {@code null} for a platform charge
 * @param payerId the user who tried to pay
 * @param status FAILED or CANCELLED
 * @param reason a code: PROVIDER_FAILED, PROVIDER_CANCELLED or EXPIRED
 */
public record PaymentFailed(UUID paymentId, String payableType, UUID payableId, UUID schoolId, UUID payerId, String status,
		String reason) {
}
