package com.nemaz.school.payments.infrastructure;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import com.nemaz.school.reference.CountryInfo;
import com.nemaz.school.reference.ReferenceData;

/** Reference data for the adapter unit tests: only the currencies' minor units (as seeded in {@code currencies}). */
final class TestCurrencies implements ReferenceData {

	private static final Map<String, Integer> MINOR_UNITS = Map.of("ETB", 2, "USD", 2, "KES", 2, "JPY", 0);

	static ProviderAmounts amounts() {
		return new ProviderAmounts(new TestCurrencies());
	}

	@Override
	public OptionalInt currencyMinorUnits(String currencyCode) {
		Integer digits = MINOR_UNITS.get(currencyCode);
		return (digits != null) ? OptionalInt.of(digits) : OptionalInt.empty();
	}

	@Override
	public boolean currencyExists(String currencyCode) {
		return MINOR_UNITS.containsKey(currencyCode);
	}

	@Override
	public Optional<CountryInfo> findCountry(String countryCode) {
		return Optional.empty();
	}

	@Override
	public List<CountryInfo> findEnabledCountries() {
		return List.of();
	}

	@Override
	public boolean languageExists(String languageCode) {
		return false;
	}

	@Override
	public boolean calendarExists(String calendarCode) {
		return false;
	}

	@Override
	public Optional<String> countryName(String countryCode, String languageCode) {
		return Optional.empty();
	}

}
