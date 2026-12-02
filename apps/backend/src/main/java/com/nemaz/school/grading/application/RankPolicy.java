package com.nemaz.school.grading.application;

import java.util.UUID;

import com.nemaz.school.grading.application.MarklistModels.RankVisibility;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The one place that says who may see a student's rank (Spec_Review D26, spec §134.3.1): the school setting
 * {@code grading.rank.visibility}, resolved school, organization, country, platform (a country may default it, the Ethiopia seed
 * says OWN; everywhere else the default is NONE).
 * <ul>
 * <li>{@code NONE}: nobody. Ranks are not even computed, and a rank that an earlier setting left in the table is never returned.</li>
 * <li>{@code STAFF}: the staff who read the class's results (lead and co-teachers, graders with the read permission); families see none.</li>
 * <li>{@code OWN}: staff, and the student and their guardians see <b>their own</b> rank and the size of the ranked group, never a
 * list, never another child.</li>
 * </ul>
 * An unknown value of the setting (it cannot be written through the API) is treated as NONE, the most restrictive.
 */
@Component
class RankPolicy {

	static final String VISIBILITY = "grading.rank.visibility";

	static final String REQUIRES_ALL = "grading.rank.requires_all_subjects";

	static final String GRADE_ENABLED = "grading.rank.grade_enabled";

	private final SettingsService settings;

	RankPolicy(SettingsService settings) {
		this.settings = settings;
	}

	RankVisibility visibility(UUID schoolId) {
		try {
			return this.settings.getString(VISIBILITY, SettingScope.school(schoolId)).map(RankVisibility::valueOf).orElse(RankVisibility.NONE);
		}
		catch (RuntimeException ex) {
			return RankVisibility.NONE;
		}
	}

	/** Ranks are computed and shown to the staff of the class. */
	boolean staffMaySee(UUID schoolId) {
		return visibility(schoolId) != RankVisibility.NONE;
	}

	/** A student and their guardians may see their own rank. */
	boolean familyMaySee(UUID schoolId) {
		return visibility(schoolId) == RankVisibility.OWN;
	}

	boolean requiresAllSubjects(UUID schoolId) {
		return this.settings.getBoolean(REQUIRES_ALL, SettingScope.school(schoolId));
	}

	boolean gradeRankEnabled(UUID schoolId) {
		return this.settings.getBoolean(GRADE_ENABLED, SettingScope.school(schoolId));
	}

}
