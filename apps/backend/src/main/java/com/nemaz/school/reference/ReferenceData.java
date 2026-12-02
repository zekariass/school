package com.nemaz.school.reference;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Read access to reference data for other modules (the module's public API). Codes are
 * the natural keys: ISO 3166-1 alpha-2 countries, ISO 4217 currencies, BCP 47 languages.
 */
public interface ReferenceData {

	Optional<CountryInfo> findCountry(String countryCode);

	/** Every ENABLED country, by code (the countries a school may be created in). */
	List<CountryInfo> findEnabledCountries();

	boolean currencyExists(String currencyCode);

	/**
	 * The number of minor-unit digits of a currency ({@code currencies.minor_units}, e.g. 2 for a currency with cents); empty
	 * for an unknown currency. Used to express an amount in minor units in a provider's major units (M22b).
	 */
	OptionalInt currencyMinorUnits(String currencyCode);

	boolean languageExists(String languageCode);

	boolean calendarExists(String calendarCode);

	/** The country's name in {@code languageCode}, falling back to English. */
	Optional<String> countryName(String countryCode, String languageCode);

}
