package com.nemaz.school.assignments.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentModels.AssignmentObjectivesRequest;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The learning objectives of an assignment, through the curriculum module's port ({@link CurriculumTagging}; spec section 127). The
 * authority is {@link AssignmentTagPolicy}: whoever may read the assignment reads its tags, its reviewing teachers change them
 * (403 {@code curriculum.tag_denied} for a reader who may not). While the school has the {@code curriculum} feature off, no tag is
 * returned and none can be written (403 {@code curriculum.feature_disabled}). Tags are removed with a deleted assignment.
 */
@Service
public class AssignmentTags {

	private final AssignmentAccess access;

	private final AssignmentQueries queries;

	private final CurriculumTagging tagging;

	AssignmentTags(AssignmentAccess access, AssignmentQueries queries, CurriculumTagging tagging) {
		this.access = access;
		this.queries = queries;
		this.tagging = tagging;
	}

	@Transactional(readOnly = true)
	public List<ObjectiveTag> tags(CurrentUser user, UUID schoolId, UUID assignmentId) {
		this.access.requireSchool(user, schoolId);
		this.queries.require(user, schoolId, assignmentId);
		return this.tagging.tagsOf(user, CurriculumTargetType.ASSIGNMENT, assignmentId);
	}

	@Transactional
	public List<ObjectiveTag> replace(CurrentUser user, UUID schoolId, UUID assignmentId, AssignmentObjectivesRequest request) {
		this.access.requireSchool(user, schoolId);
		this.queries.require(user, schoolId, assignmentId);
		List<UUID> ids = (request.objectiveIds() == null) ? List.of() : request.objectiveIds();
		return this.tagging.replaceTags(user, CurriculumTargetType.ASSIGNMENT, assignmentId, ids);
	}

}
