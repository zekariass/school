package com.nemaz.school.sms.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.nemaz.school.reference.CountryInfo;
import com.nemaz.school.reference.ReferenceData;
import com.nemaz.school.sms.domain.CountrySmsConfig;
import com.nemaz.school.sms.domain.SmsProviderConfig;
import com.nemaz.school.tenancy.CountryResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * In a deployed profile ({@code staging}, {@code prod}) with {@code school.sms.provider=routed}, the application refuses to start
 * when a country that is enabled for sign-in has no working adapter configuration (no enabled provider, an invalid configuration,
 * a credential whose environment variable is not set), when such a country is not an enabled country, or when the platform
 * default country has no ready configuration at all (nobody could sign in). The message names countries, providers and the
 * environment variable NAMES that are missing, never a value. A first start of a new deployment, before any country has been
 * configured, sets {@code school.sms.defer-config-check=true} (an alert stays open until a country is ready).
 */
@Component
class SmsStartupCheck implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(SmsStartupCheck.class);

	private final Environment env;

	private final SmsProperties props;

	private final SmsConfigStore store;

	private final ProviderRegistry providers;

	private final ReferenceData reference;

	private final CountryResolver countries;

	private final SmsAlerts alerts;

	SmsStartupCheck(Environment env, SmsProperties props, SmsConfigStore store, ProviderRegistry providers, ReferenceData reference,
			CountryResolver countries, SmsAlerts alerts) {
		this.env = env;
		this.props = props;
		this.store = store;
		this.providers = providers;
		this.reference = reference;
		this.countries = countries;
		this.alerts = alerts;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (!this.env.acceptsProfiles(Profiles.of("staging", "prod"))
				|| !"routed".equalsIgnoreCase(this.env.getProperty("school.sms.provider", ""))) {
			return;
		}
		List<String> problems = problems();
		if (problems.isEmpty()) {
			this.alerts.resolve(SmsAlerts.Kind.NOT_CONFIGURED);
			if (this.props.deferConfigCheck()) {
				// the first-start exception is no longer needed: keep saying so until the flag is gone, so it cannot be forgotten
				log.error("school.sms.defer-config-check is set although SMS delivery is ready: remove SCHOOL_SMS_DEFER_CONFIG_CHECK, "
						+ "or the next unready start will pass unchecked");
				this.alerts.raise(SmsAlerts.Kind.DEFERRAL_STILL_SET, null, null, null);
			}
			else {
				this.alerts.resolve(SmsAlerts.Kind.DEFERRAL_STILL_SET);
			}
			return;
		}
		if (this.props.deferConfigCheck()) {
			log.warn("SMS delivery is not ready ({}); school.sms.defer-config-check is set, so the application starts. "
					+ "Configure a provider and a country (docs/ops/Runbook.md) and remove the setting.", problems.size());
			this.alerts.raise(SmsAlerts.Kind.NOT_CONFIGURED, null, null, null);
			this.alerts.raise(SmsAlerts.Kind.DEFERRAL_STILL_SET, null, null, null);
			return;
		}
		throw new IllegalStateException("SMS delivery is not ready for the deployed profile. Fix these (names only, no values), "
				+ "or set school.sms.defer-config-check=true for a first start:\n - " + String.join("\n - ", problems));
	}

	/** Everything that stops sign-in codes from working, as readable lines (names and codes only). */
	List<String> problems() {
		List<String> problems = new ArrayList<>();
		Map<String, SmsProviderConfig> byId = this.store.providers().stream().collect(Collectors.toMap(SmsProviderConfig::id, (p) -> p));
		Map<String, CountrySmsConfig> configured = this.store.countries().stream()
			.collect(Collectors.toMap(CountrySmsConfig::countryCode, (c) -> c));
		for (CountrySmsConfig c : configured.values()) {
			if (!c.signinEnabled()) {
				continue;
			}
			CountryInfo info = this.reference.findCountry(c.countryCode()).orElse(null);
			if (info == null || !info.enabled()) {
				problems.add("country " + c.countryCode() + " is enabled for SMS sign-in but is not an enabled country");
			}
			problems.addAll(countryProblems(c, byId));
		}
		String defaultCountry = this.countries.platformDefault().code();
		CountrySmsConfig forDefault = configured.get(defaultCountry);
		if (forDefault == null || !forDefault.signinEnabled()) {
			problems.add("the platform default country " + defaultCountry + " is not enabled for SMS sign-in "
					+ "(sms_country_config: signin_enabled with a ready provider)");
		}
		return problems;
	}

	private List<String> countryProblems(CountrySmsConfig c, Map<String, SmsProviderConfig> byId) {
		List<String> problems = new ArrayList<>();
		List<String> notReady = new ArrayList<>();
		if (c.providerIds().isEmpty()) {
			problems.add("country " + c.countryCode() + ": no provider is listed");
		}
		boolean anyReady = false;
		for (String id : c.providerIds()) {
			SmsProviderConfig p = byId.get(id);
			if (p == null) {
				problems.add("country " + c.countryCode() + ": provider " + id + " does not exist");
				continue;
			}
			List<String> own = new ArrayList<>();
			if (!p.enabled()) {
				own.add("it is switched off");
			}
			List<String> config = this.providers.validate(p.kind(), p.config());
			if (!config.isEmpty()) {
				own.add("its configuration is invalid (" + String.join(", ", config) + ")");
			}
			List<String> missing = this.providers.missingSecrets(p);
			if (!missing.isEmpty()) {
				own.add("these environment variables are not set: " + String.join(", ", missing));
			}
			if (own.isEmpty()) {
				anyReady = true;
			}
			else {
				notReady.add("country " + c.countryCode() + ": provider " + id + ": " + String.join("; ", own));
			}
		}
		// one working provider is enough to start; the others (a fallback) are reported
		if (anyReady) {
			notReady.forEach((line) -> log.warn("SMS: {}", line));
		}
		else {
			problems.addAll(notReady);
		}
		return problems;
	}

}
