package com.nemaz.school.lessonplans.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.SchoolTemplateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateView;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A school's templates, behind the school's access rules: staff read, {@code school.lesson_plans.manage} writes. */
@Service
@Transactional
public class LessonPlanSetup {

	private final LessonPlanAccess access;

	private final LessonPlanTemplateService templates;

	LessonPlanSetup(LessonPlanAccess access, LessonPlanTemplateService templates) {
		this.access = access;
		this.templates = templates;
	}

	@Transactional(readOnly = true)
	public List<TemplateView> templates(CurrentUser user, UUID schoolId, Level level) {
		this.access.require(user, schoolId);
		return this.templates.applicable(schoolId, level);
	}

	public TemplateView createTemplate(CurrentUser user, UUID schoolId, SchoolTemplateRequest request) {
		this.access.requireManage(user, schoolId);
		return this.templates.createForSchool(schoolId, request);
	}

	public TemplateView setTemplateActive(CurrentUser user, UUID schoolId, UUID templateId, boolean active) {
		this.access.requireManage(user, schoolId);
		return this.templates.setActive(schoolId, templateId, active);
	}

}
