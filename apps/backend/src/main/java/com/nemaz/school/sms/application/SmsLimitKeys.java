package com.nemaz.school.sms.application;

import java.util.List;

/**
 * The SMS limits and budgets: setting key, default and SAFE BOUND of each. The bounds equal the {@code minimum}/{@code maximum}
 * of the definitions in {@code R__20_definitions.sql} (a test compares them), so a value outside them is refused by the settings
 * service for everybody, a platform administrator included. "Weaker" means higher for a rate or a cap and lower for a cooldown, a
 * breaker threshold or a breaker time; the bound is on that side. Shown to the administrator next to each value.
 */
public enum SmsLimitKeys {

	CODES_PER_PHONE_PER_HOUR("sms.signin.codes_per_phone_per_hour", 5, 1, 10, false),

	ANY_PER_PHONE_PER_HOUR("sms.max_per_phone_per_hour", 8, 1, 20, false),

	RESEND_COOLDOWN_SECONDS("sms.signin.resend_cooldown_seconds", 30, 20, 600, false),

	PER_ADDRESS_PER_HOUR("sms.signin.per_address_per_hour", 12, 1, 30, false),

	PER_PREFIX_PER_HOUR("sms.per_prefix_per_hour", 40, 1, 200, true),

	PER_COUNTRY_PER_MINUTE("sms.per_country_per_minute", 60, 1, 300, true),

	BUDGET_HOURLY("sms.budget.hourly", 300, 1, 5000, true),

	BUDGET_DAILY("sms.budget.daily", 2000, 1, 50000, true),

	PROVIDER_MAX_ATTEMPTS("sms.provider.max_attempts", 3, 1, 4, false),

	BREAKER_FAILURES("sms.provider.breaker_failures", 5, 2, 20, false),

	BREAKER_OPEN_SECONDS("sms.provider.breaker_open_seconds", 60, 30, 900, false),

	/** Share (percent) of a country's rate and budgets that invitation codes and invitation texts may use together. */
	SHARE_INVITE_PERCENT("sms.share.invite_percent", 30, 1, 50, false),

	/** Share (percent) of a country's rate and budgets that announcement texts may use. */
	SHARE_NOTICE_PERCENT("sms.share.notice_percent", 30, 1, 50, false),

	/** Code requests by SMS one invitation may cause per day, whatever the destinations. */
	INVITE_PER_KEY_PER_DAY("sms.invite.per_key_per_day", 5, 1, 20, false);

	/** Both shares together may not exceed this, so the sign-in codes of existing accounts always keep the rest. */
	public static final int MAX_SHARED_PERCENT = 80;

	/** The deny-list setting (an array of {@code +digits} prefixes). */
	public static final String DENY_PREFIXES = "sms.deny_prefixes";

	/**
	 * The baseline of the deny list: international premium-rate, shared-cost, satellite and international-network ranges
	 * (ITU non-geographic codes). The setting may add to it, never remove from it ({@code SmsSettingsGuard}).
	 */
	public static final List<String> BASELINE_DENY_PREFIXES = List.of("+800", "+808", "+870", "+871", "+872", "+873", "+874",
			"+878", "+881", "+882", "+883", "+888", "+979");

	private final String key;

	private final int defaultValue;

	private final int min;

	private final int max;

	private final boolean perCountry;

	SmsLimitKeys(String key, int defaultValue, int min, int max, boolean perCountry) {
		this.key = key;
		this.defaultValue = defaultValue;
		this.min = min;
		this.max = max;
		this.perCountry = perCountry;
	}

	public String key() {
		return this.key;
	}

	public int defaultValue() {
		return this.defaultValue;
	}

	/** The lowest value the settings service accepts. */
	public int min() {
		return this.min;
	}

	/** The highest value the settings service accepts. */
	public int max() {
		return this.max;
	}

	/** True when a country may override the platform value. */
	public boolean perCountry() {
		return this.perCountry;
	}

	public static SmsLimitKeys ofKey(String key) {
		for (SmsLimitKeys k : values()) {
			if (k.key.equals(key)) {
				return k;
			}
		}
		return null;
	}

}
