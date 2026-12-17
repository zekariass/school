package com.nemaz.school.sms.application;

import java.util.Locale;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.sms.domain.CountrySmsConfig;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingChangeGuard;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The platform default country is where the first administrator and every sign-in without a school is read: with the routed SMS
 * sender, it must have a ready SMS configuration (sign-in on, a provider that is switched on, valid and has its credentials), or
 * nobody could sign in and the next start would refuse (the startup check). A change of {@code platform.default_country} to a
 * country that is not ready is refused with {@code sms.default_country_not_ready}. With the console sender (development) there is
 * nothing to check.
 */
@Component
class SmsDefaultCountryGuard implements SettingChangeGuard {

	private final Environment env;

	private final SmsConfigStore store;

	private final ProviderRegistry providers;

	SmsDefaultCountryGuard(Environment env, SmsConfigStore store, ProviderRegistry providers) {
		this.env = env;
		this.store = store;
		this.providers = providers;
	}

	@Override
	public void check(Change change) {
		if (!CountryResolver.PLATFORM_DEFAULT_KEY.equals(change.key()) || change.effectiveAfter() == null
				|| !change.effectiveAfter().isString()
				|| !"routed".equalsIgnoreCase(this.env.getProperty("school.sms.provider", ""))) {
			return;
		}
		String code = change.effectiveAfter().asString().trim().toUpperCase(Locale.ROOT);
		CountrySmsConfig cfg = this.store.country(code).orElse(null);
		boolean ready = cfg != null && cfg.signinEnabled() && cfg.providerIds().stream().anyMatch(this::providerReady);
		if (!ready) {
			throw ApiException.conflict("sms.default_country_not_ready");
		}
	}

	private boolean providerReady(String id) {
		return this.store.provider(id)
			.filter((p) -> p.enabled() && this.providers.validate(p.kind(), p.config()).isEmpty()
					&& this.providers.missingSecrets(p).isEmpty())
			.isPresent();
	}

}
