package com.nemaz.school.billing;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Implemented once per subscriber type by the module that owns the subscription ({@code tutors} for {@code TUTOR}; M31 for
 * {@code SCHOOL}). Billing owns the invoice and the payment; the subscriber owns what paying buys.
 * <ul>
 * <li>{@link #lock}: called first by billing, before it locks any invoice row, so that every path locks in the same order: <b>the
 * subscriber, then the invoice</b> (a payment's settlement, a platform administrator's void, the subscriber's own mutations). Never lock
 * an invoice before the subscriber.</li>
 * <li>{@link #mayPay}: read live on every payment attempt; false means "not found" to the payer.</li>
 * <li>{@link #settled}: called <b>in the transaction that marks the invoice paid</b>, once per invoice (billing records the payment
 * first, so a second delivery of the same success never gets here). It extends the subscription and answers what it did; an exception
 * rolls the whole settlement back and the event is delivered again.</li>
 * <li>{@link #reversed}: a platform administrator voided a paid invoice (money returned outside the system, D37): take back the period.</li>
 * </ul>
 */
public interface PlatformInvoiceSubscriber {

	/** The subscriber type this bean serves ({@code TUTOR}). */
	String subscriberType();

	/** Locks the subscriber's own row (a tutor's profile) for the rest of the transaction; does nothing when it no longer exists. */
	void lock(UUID subscriberId);

	/** Whether {@code payerId} may pay an invoice of {@code subscriberId} now. */
	boolean mayPay(UUID payerId, UUID subscriberId);

	/** What settling did: the run it was applied to and the dates the paid period covers. */
	record Applied(UUID subscriptionId, LocalDate periodStart, LocalDate periodEnd) {
	}

	Applied settled(PaidInvoice invoice);

	void reversed(PaidInvoice invoice);

}
