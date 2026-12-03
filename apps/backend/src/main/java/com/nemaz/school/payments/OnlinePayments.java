package com.nemaz.school.payments;

import java.util.UUID;

/**
 * Whether a school can take an in-app payment at all, for owners of payables to say so before a payer tries: the school has the
 * {@code payments} feature and its country has an enabled provider, configured on this instance, that collects the currency. It
 * says nothing about one payer or one payable (the owner's {@link PayableSource} decides that), and it is read live.
 */
public interface OnlinePayments {

	boolean offered(UUID schoolId, String currencyCode);

}
