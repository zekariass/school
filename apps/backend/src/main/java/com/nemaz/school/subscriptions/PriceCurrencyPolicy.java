package com.nemaz.school.subscriptions;

/**
 * Whether the platform can collect a price in a currency in a country at all. Implemented by the module that owns payments
 * ({@code billing}); {@code subscriptions} cannot depend on payments, so the price list asks through this port. Without a bean
 * nothing is checked.
 */
public interface PriceCurrencyPolicy {

	/** True when an enabled payment provider of the country collects the currency. */
	boolean collectable(String countryCode, String currencyCode);

}
