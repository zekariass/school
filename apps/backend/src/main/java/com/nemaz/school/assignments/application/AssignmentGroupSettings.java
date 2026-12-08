package com.nemaz.school.assignments.application;

import java.util.UUID;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/** The school's decision about group work: the most students in one group ({@code assignments.group.max_size}, default 6). */
@Component
class AssignmentGroupSettings {

	static final String MAX_SIZE = "assignments.group.max_size";

	static final int DEFAULT_MAX_SIZE = 6;

	private final SettingsService settings;

	AssignmentGroupSettings(SettingsService settings) {
		this.settings = settings;
	}

	int maxSize(UUID schoolId) {
		return this.settings.getInt(MAX_SIZE, SettingScope.school(schoolId)).orElse(DEFAULT_MAX_SIZE);
	}

}
