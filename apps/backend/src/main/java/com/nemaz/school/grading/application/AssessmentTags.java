package com.nemaz.school.grading.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The learning objectives of an assessment (M16 tagging, spec section 127). The gradebook's own rules come first (an assessment
 * the caller may not read is 404, one they may read but not write 403), then {@link CurriculumTagging} checks the objectives
 * (an ACTIVE version in force that the school's education system allows, at most 50) and the {@code curriculum} feature
 * (403 {@code curriculum.feature_disabled}; reading answers an empty list while it is off). A published assessment takes no new
 * tags (409 {@code grading.assessment_published}): its evidence was fed when it was published.
 */
@Service
@Transactional
public class AssessmentTags {

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final CurriculumTagging tagging;

	AssessmentTags(GradingAccess access, AssessmentService assessments, CurriculumTagging tagging) {
		this.access = access;
		this.assessments = assessments;
		this.tagging = tagging;
	}

	@Transactional(readOnly = true)
	public List<ObjectiveTag> get(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		this.assessments.loadReadable(rights, assessmentId, false);
		return this.tagging.tagsOf(user, CurriculumTargetType.ASSESSMENT, assessmentId);
	}

	public List<ObjectiveTag> replace(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId, List<UUID> objectiveIds) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = this.assessments.loadWritable(rights, assessmentId, true);
		if (row.status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		return this.tagging.replaceTags(user, CurriculumTargetType.ASSESSMENT, assessmentId, objectiveIds);
	}

}
