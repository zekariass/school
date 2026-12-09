package com.nemaz.school.fees.application;

import java.util.UUID;

import com.nemaz.school.fees.application.FeeModels.ApprovalMode;
import com.nemaz.school.tenancy.FeatureService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The {@code fees} feature flag (default OFF) and the {@code fees.*} settings of a school (R__20_definitions.sql). Every default is
 * the restrictive one: a second person is required, single-person mode is off.
 */
@Component
public class FeeSettings {

	public static final String FEATURE = "fees";

	static final String SECOND_APPROVAL = "fees.second_approval";

	static final String SINGLE_PERSON_MODE = "fees.single_person_mode";

	static final String DUE_DAYS_BEFORE = "fees.reminders.due_days_before";

	static final String CASH_APPROVAL_THRESHOLD = "fees.cash.approval_threshold_minor";

	static final String CASH_SESSION_AT_ONCE_LIMIT = "fees.cash.session_at_once_limit_minor";

	private final SettingsService settings;

	private final FeatureService features;

	FeeSettings(SettingsService settings, FeatureService features) {
		this.settings = settings;
		this.features = features;
	}

	public boolean featureEnabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	/**
	 * How a second-person rule is met at the school: SINGLE_PERSON when the school is in single-person mode (the creator may
	 * approve), DISABLED when it switched second approval off, SECOND_PERSON otherwise (a different person must approve). The two
	 * exceptions are flagged in the audit wherever they are used.
	 */
	ApprovalMode approvalMode(UUID schoolId) {
		if (this.settings.getBoolean(SINGLE_PERSON_MODE, SettingScope.school(schoolId))) {
			return ApprovalMode.SINGLE_PERSON;
		}
		if (!this.settings.getBoolean(SECOND_APPROVAL, SettingScope.school(schoolId))) {
			return ApprovalMode.DISABLED;
		}
		return ApprovalMode.SECOND_PERSON;
	}

	/**
	 * Cash below this amount (minor units of the school's currency) that joins an open cash session is verified at once and covered
	 * by the session's sign-off; 0, the default, means no threshold: every manual payment needs a second person.
	 */
	long cashApprovalThreshold(UUID schoolId) {
		return this.settings.getInt(CASH_APPROVAL_THRESHOLD, SettingScope.school(schoolId)).orElse(0);
	}

	/** The most cash one session may count at once; 0, the default, means nothing counts at once, whatever the threshold. */
	long cashSessionAtOnceLimit(UUID schoolId) {
		return this.settings.getInt(CASH_SESSION_AT_ONCE_LIMIT, SettingScope.school(schoolId)).orElse(0);
	}

	/** Days before the due date of the INVOICE_DUE reminder; 0 = no reminder. */
	int dueDaysBefore(UUID schoolId) {
		return this.settings.getInt(DUE_DAYS_BEFORE, SettingScope.school(schoolId)).orElse(0);
	}

}
