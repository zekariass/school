package com.nemaz.school.tutors.application;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;

import org.springframework.stereotype.Component;

/**
 * The marketplace settings the tutors module reads (docs/Tutor_Marketplace.md section 8): the switches, the lesson lengths, the
 * commission and the classroom cost rates behind the price floor. Definitions, floors and ceilings are in
 * {@code R__20_definitions.sql}; money settings are changed only with {@code platform.tutoring.finance}
 * ({@link TutoringSettingsGuard}). Nothing here is a constant of the product and no exchange rate has a default.
 */
@Component
class TutoringSettings {

	static final String ENABLED = "tutoring.enabled";

	static final String HOME_ENABLED = "tutoring.home_enabled";

	static final String DURATIONS = "tutoring.durations";

	static final String COMMISSION_ENABLED = "tutoring.commission_enabled";

	static final String COMMISSION_BPS = "tutoring.commission_bps";

	static final String COST_VIDEO = "classroom.cost.video_per_minute_micro_usd";

	static final String COST_AUDIO = "classroom.cost.audio_per_minute_micro_usd";

	static final String COST_SAFETY = "classroom.cost.safety_factor_pct";

	static final String COST_CURRENCY = "classroom.cost.currency";

	/** The prefix of the exchange-rate settings: one per currency. */
	static final String FX_PREFIX = "classroom.cost.fx.";

	private final SettingsService settings;

	TutoringSettings(SettingsService settings) {
		this.settings = settings;
	}

	boolean enabled(String country) {
		return this.settings.getBoolean(ENABLED, SettingScope.country(country));
	}

	boolean homeEnabled(String country) {
		return this.settings.getBoolean(HOME_ENABLED, SettingScope.country(country));
	}

	/** The lesson lengths a tutor may price, ascending. */
	List<Integer> durations(String country) {
		int[] values = this.settings.getObject(DURATIONS, SettingScope.country(country), int[].class).orElse(new int[0]);
		return Arrays.stream(values).boxed().distinct().sorted().toList();
	}

	boolean commissionEnabled(String country) {
		return this.settings.getBoolean(COMMISSION_ENABLED, SettingScope.country(country));
	}

	int commissionBps(String country) {
		return integer(COMMISSION_BPS, SettingScope.country(country));
	}

	/** The provider's price of a participant-minute of the media format, in millionths of the cost currency. */
	long ratePerMinuteMicro(ServiceMedia media) {
		return integer((media == ServiceMedia.AUDIO) ? COST_AUDIO : COST_VIDEO, SettingScope.platform());
	}

	int safetyFactorPct() {
		return integer(COST_SAFETY, SettingScope.platform());
	}

	String costCurrency() {
		return this.settings.getString(COST_CURRENCY, SettingScope.platform())
			.orElseThrow(() -> new IllegalStateException("Setting " + COST_CURRENCY + " has no value"));
	}

	/**
	 * Units of {@code currency} for one unit of the cost currency: 1 for the cost currency itself, the platform administrator's value
	 * for any other, and empty when none was set (or the currency has no setting): the caller refuses (fail closed).
	 */
	Optional<BigDecimal> exchangeRate(String currency) {
		if (currency.equals(costCurrency())) {
			return Optional.of(BigDecimal.ONE);
		}
		try {
			return this.settings.getObject(FX_PREFIX + currency, SettingScope.platform(), BigDecimal.class).filter((rate) -> rate.signum() > 0);
		}
		catch (ApiException ex) {
			return Optional.empty();
		}
	}

	private int integer(String key, SettingScope scope) {
		return this.settings.getInt(key, scope).orElseThrow(() -> new IllegalStateException("Setting " + key + " has no value"));
	}

}
