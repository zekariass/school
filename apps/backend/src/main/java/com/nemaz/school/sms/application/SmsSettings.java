package com.nemaz.school.sms.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The SMS limits as numbers. A stored value outside its safe bound (it cannot get there through the settings service, but a row
 * written by hand could) is pulled back to the bound, so a bad row never makes sending weaker than the platform allows.
 */
@Component
public class SmsSettings {

	private final SettingsService settings;

	SmsSettings(SettingsService settings) {
		this.settings = settings;
	}

	/** The effective value at the country (for the keys a country may override) or at the platform. */
	public int limit(SmsLimitKeys key, String countryCode) {
		SettingScope scope = (countryCode != null && key.perCountry()) ? SettingScope.country(countryCode)
				: SettingScope.platform();
		int value = this.settings.getInt(key.key(), scope).orElse(key.defaultValue());
		return Math.min(key.max(), Math.max(key.min(), value));
	}

	/** The deny list: the setting plus the baseline, which can never be left out. */
	public List<String> denyPrefixes() {
		Set<String> all = new LinkedHashSet<>(SmsLimitKeys.BASELINE_DENY_PREFIXES);
		all.addAll(new ArrayList<>(this.settings.getStringList(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform())));
		return List.copyOf(all);
	}

}
