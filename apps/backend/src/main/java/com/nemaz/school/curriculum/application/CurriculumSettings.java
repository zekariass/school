package com.nemaz.school.curriculum.application;

import java.util.UUID;

import com.nemaz.school.tenancy.FeatureService;

import org.springframework.stereotype.Component;

/**
 * The {@code curriculum} feature flag (R__20_definitions.sql: default off, entitled from SCHOOL_BASIC up). A school sees and
 * writes nothing of the module until a platform administrator switches it on for the school.
 */
@Component
class CurriculumSettings {

	static final String FEATURE = "curriculum";

	private final FeatureService features;

	CurriculumSettings(FeatureService features) {
		this.features = features;
	}

	boolean featureEnabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

}
