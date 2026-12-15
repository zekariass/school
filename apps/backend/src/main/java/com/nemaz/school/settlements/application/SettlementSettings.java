package com.nemaz.school.settlements.application;

import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The {@code settlements.*} settings, read live (never cached here). A school's values are its <b>country's</b> (a school has no say in how
 * the platform pays it): {@code settlements.enabled}, {@code settlements.hold_days} and {@code settlements.payout_second_approval_minor} at
 * country scope (falling back to the platform's), {@code settlements.processing_cost_bps} at platform scope only.
 */
@Component
class SettlementSettings {

	static final String ENABLED = "settlements.enabled";

	static final String HOLD_DAYS = "settlements.hold_days";

	static final String COST_BPS = "settlements.processing_cost_bps";

	static final String SECOND_APPROVAL = "settlements.payout_second_approval_minor";

	private final SettingsService settings;

	private final CountryResolver countries;

	SettlementSettings(SettingsService settings, CountryResolver countries) {
		this.settings = settings;
		this.countries = countries;
	}

	String countryOf(UUID schoolId) {
		return this.countries.forSchool(schoolId).code();
	}

	/** The currency of the school's country: the only one a school is paid out in. */
	String currencyOf(UUID schoolId) {
		return this.countries.forSchool(schoolId).currencyCode();
	}

	boolean enabledFor(UUID schoolId) {
		return this.settings.getBoolean(ENABLED, SettingScope.country(countryOf(schoolId)));
	}

	/** 403 {@code settlement.disabled} unless school payouts are switched on for the school's country. */
	void requireEnabled(UUID schoolId) {
		if (!enabledFor(schoolId)) {
			throw ApiException.forbidden("settlement.disabled");
		}
	}

	int holdDays(UUID schoolId) {
		return this.settings.getInt(HOLD_DAYS, SettingScope.country(countryOf(schoolId))).orElse(7);
	}

	int costBps() {
		return this.settings.getInt(COST_BPS, SettingScope.platform()).orElse(0);
	}

	long secondApprovalMinor(String countryCode) {
		return this.settings.getObject(SECOND_APPROVAL, SettingScope.country(countryCode), Long.class).orElse(0L);
	}

}
