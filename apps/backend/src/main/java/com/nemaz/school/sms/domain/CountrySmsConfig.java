package com.nemaz.school.sms.domain;

import java.util.List;

/** What the platform administrator decided for one country (a row of {@code sms_country_config}). */
public record CountrySmsConfig(String countryCode, boolean signinEnabled, List<String> providerIds, String senderId) {

	public CountrySmsConfig {
		providerIds = List.copyOf(providerIds);
	}

}
