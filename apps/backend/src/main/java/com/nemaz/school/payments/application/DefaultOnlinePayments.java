package com.nemaz.school.payments.application;

import java.util.UUID;

import com.nemaz.school.payments.OnlinePayments;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.stereotype.Component;

/** The same two conditions {@link PaymentService#initiate} applies: the school's feature and a provider for the currency. */
@Component
class DefaultOnlinePayments implements OnlinePayments {

	private final FeatureService features;

	private final PaymentProviders providers;

	private final CountryResolver countries;

	DefaultOnlinePayments(FeatureService features, PaymentProviders providers, CountryResolver countries) {
		this.features = features;
		this.providers = providers;
		this.countries = countries;
	}

	@Override
	public boolean offered(UUID schoolId, String currencyCode) {
		return this.features.isEnabled(PaymentService.FEATURE, schoolId)
				&& !this.providers.available(this.countries.forSchool(schoolId).code(), currencyCode).isEmpty();
	}

	@Override
	public boolean offeredInCountry(String countryCode, String currencyCode) {
		return !this.providers.available(countryCode, currencyCode).isEmpty();
	}

}
