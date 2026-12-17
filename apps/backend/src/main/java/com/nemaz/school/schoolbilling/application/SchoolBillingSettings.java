package com.nemaz.school.schoolbilling.application;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The numbers of school billing, all of them settings (platform or country value; the switch also per school). The definitions carry
 * the floors and ceilings ({@code R__20_definitions.sql}); nothing here is a constant of the product. Read at the school's scope, so a
 * country's value wins over the platform's (and a school's own switch over both).
 */
@Component
public class SchoolBillingSettings {

	public static final String ENABLED = "school_billing.enabled";

	static final String TRIAL_DAYS = "school_billing.trial_days";

	static final String GRACE_DAYS = "school_billing.grace_days";

	static final String RENEWAL_REMINDER_DAYS = "school_billing.renewal_reminder_days";

	static final String GRACE_REMINDER_DAYS = "school_billing.grace_reminder_days";

	static final String INVOICE_VALID_DAYS = "school_billing.invoice_valid_days";

	private final SettingsService settings;

	SchoolBillingSettings(SettingsService settings) {
		this.settings = settings;
	}

	boolean enabled(UUID schoolId) {
		return this.settings.getBoolean(ENABLED, SettingScope.school(schoolId));
	}

	int trialDays(UUID schoolId) {
		return integer(TRIAL_DAYS, schoolId);
	}

	int graceDays(UUID schoolId) {
		return integer(GRACE_DAYS, schoolId);
	}

	int invoiceValidDays(UUID schoolId) {
		return integer(INVOICE_VALID_DAYS, schoolId);
	}

	/** Days before the end of a trial or paid year at which the plan managers are reminded (nearest reached offset wins). */
	List<Integer> renewalReminderDays(UUID schoolId) {
		return days(RENEWAL_REMINDER_DAYS, schoolId);
	}

	/** Days before the grace ends at which the plan managers are warned. */
	List<Integer> graceReminderDays(UUID schoolId) {
		return days(GRACE_REMINDER_DAYS, schoolId);
	}

	private int integer(String key, UUID schoolId) {
		return this.settings.getInt(key, SettingScope.school(schoolId))
			.orElseThrow(() -> new IllegalStateException("Setting " + key + " has no value"));
	}

	private List<Integer> days(String key, UUID schoolId) {
		int[] values = this.settings.getObject(key, SettingScope.school(schoolId), int[].class).orElse(new int[0]);
		return Arrays.stream(values).boxed().distinct().sorted().toList();
	}

}
