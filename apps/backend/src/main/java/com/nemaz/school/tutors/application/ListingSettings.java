package com.nemaz.school.tutors.application;

import java.util.Arrays;
import java.util.List;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The tutor listing's numbers, all of them platform settings (a platform or country value; the definitions carry the floors and
 * ceilings, see {@code R__20_definitions.sql}): nothing here is a constant of the product. A platform administrator changes them in
 * the console (audited) and the next read applies them; a run already in progress keeps the grace it was given when it started.
 */
@Component
class ListingSettings {

	static final String TRIAL_DAYS = "tutor_listing.trial_days";

	static final String GRACE_DAYS = "tutor_listing.grace_days";

	static final String RENEWAL_REMINDER_DAYS = "tutor_listing.renewal_reminder_days";

	static final String GRACE_REMINDER_DAYS = "tutor_listing.grace_reminder_days";

	static final String INVOICE_VALID_DAYS = "tutor_listing.invoice_valid_days";

	static final String MODE = "tutor_listing.mode";

	static final String SEARCH_PER_HOUR = "tutor_directory.search_per_hour";

	static final String SEARCH_PER_DAY = "tutor_directory.search_per_day";

	static final String PROFILE_READS_PER_HOUR = "tutor_directory.profile_reads_per_hour";

	private final SettingsService settings;

	ListingSettings(SettingsService settings) {
		this.settings = settings;
	}

	/** Whether the directory of the country is FREE (no listing subscription is asked for, none can be started); PAID otherwise. */
	boolean free(String country) {
		return "FREE".equals(this.settings.getString(MODE, SettingScope.country(country)).orElse("PAID"));
	}

	int trialDays(String country) {
		return integer(TRIAL_DAYS, country);
	}

	int graceDays(String country) {
		return integer(GRACE_DAYS, country);
	}

	int invoiceValidDays(String country) {
		return integer(INVOICE_VALID_DAYS, country);
	}

	int searchPerHour(String country) {
		return integer(SEARCH_PER_HOUR, country);
	}

	int searchPerDay(String country) {
		return integer(SEARCH_PER_DAY, country);
	}

	int profileReadsPerHour(String country) {
		return integer(PROFILE_READS_PER_HOUR, country);
	}

	/** Days before the end of a trial or paid period at which the tutor is reminded (nearest reached offset wins). */
	List<Integer> renewalReminderDays(String country) {
		return days(RENEWAL_REMINDER_DAYS, country);
	}

	/** Days before the grace ends at which a tutor who has not paid is warned. */
	List<Integer> graceReminderDays(String country) {
		return days(GRACE_REMINDER_DAYS, country);
	}

	private int integer(String key, String country) {
		return this.settings.getInt(key, SettingScope.country(country))
			.orElseThrow(() -> new IllegalStateException("Setting " + key + " has no value"));
	}

	private List<Integer> days(String key, String country) {
		int[] values = this.settings.getObject(key, SettingScope.country(country), int[].class).orElse(new int[0]);
		return Arrays.stream(values).boxed().distinct().sorted().toList();
	}

}
