package com.nemaz.school.payments;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Implemented by every module that owns something people pay for (M31b school fee invoices, M27 tutor listings, M31 school
 * plans), for its own payable types. The payment core asks it once per attempt, in the payer's request, and never caches the
 * answer.
 * <p>
 * Rules for implementations (see the module README):
 * <ul>
 * <li>Apply the owner's own live access rules: a guardian pays only for a child with an ACTIVE, unrestricted link that allows
 * paying; a student never pays. Return empty when the payable does not exist <em>or</em> the payer may not pay it, so the
 * caller answers the same 404 for both.</li>
 * <li>Return what is due <em>now</em> (an invoice's outstanding amount), in the payable's currency and with the country whose
 * providers apply. When nothing is due, throw an {@code ApiException} with the owner's own code (for example
 * {@code fees.nothing_due}).</li>
 * <li>Never copy a child's name or any text into the payable: the core stores ids, amounts and codes only.</li>
 * </ul>
 * A payment's success reaches the owner as {@link PaymentSucceeded} (at least once): settle it in the owner's own transaction,
 * idempotently by {@code paymentId}.
 */
public interface PayableSource {

	/** The payable types this bean owns (upper-case codes, {@link Payable#TYPE}). */
	Set<String> payableTypes();

	/** The payable as {@code payerId} may pay it now; empty when it does not exist or this payer may not pay it. */
	Optional<Payable> resolveForPayer(UUID payerId, String payableType, UUID payableId);

}
