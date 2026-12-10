package com.nemaz.school.billing.application;

import com.nemaz.school.payments.OnlinePayments;
import com.nemaz.school.subscriptions.PriceCurrencyPolicy;

import org.springframework.stereotype.Component;

/** A price can be set only in a currency that a payment provider enabled for the country collects, so a trial can never be unconvertible. */
@Component
class BillingCurrencyPolicy implements PriceCurrencyPolicy {

	private final OnlinePayments payments;

	BillingCurrencyPolicy(OnlinePayments payments) {
		this.payments = payments;
	}

	@Override
	public boolean collectable(String countryCode, String currencyCode) {
		return this.payments.offeredInCountry(countryCode, currencyCode);
	}

}
