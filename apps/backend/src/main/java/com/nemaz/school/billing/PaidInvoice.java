package com.nemaz.school.billing;

import java.time.Instant;
import java.util.UUID;

/**
 * An invoice that a verified payment settled, as the subscriber's module needs it to extend (or, on a reversal, shorten) the
 * subscription. Ids, codes and amounts only.
 *
 * @param subscriptionId the run the invoice was applied to (set when it was paid; used on a reversal)
 */
public record PaidInvoice(UUID invoiceId, String invoiceNo, String subscriberType, UUID subscriberId, UUID planId, String planCode, String billingPeriod,
		String countryCode, String currencyCode, long amountMinor, UUID paymentId, Instant paidAt, UUID subscriptionId) {
}
