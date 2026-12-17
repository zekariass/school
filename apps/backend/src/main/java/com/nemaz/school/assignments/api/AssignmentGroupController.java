package com.nemaz.school.assignments.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentExtensionService;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionHistoryEntry;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionView;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupHistoryEntry;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupMarkRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupUpdateRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupView;
import com.nemaz.school.assignments.application.AssignmentGroupService;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Group work and individual deadlines of an assignment (M17c). School-scoped like the rest of the assignments: 404
 * {@code school.not_found} for callers who cannot see the school, 403 {@code assignments.feature_disabled} without the feature, 404
 * {@code assignments.not_found} for an assignment the caller may not see, 403 {@code assignments.not_allowed} for one they see but do
 * not review. Group labels, members' names, marks and extension reasons are children's data: never in a URL, a log, an audit row,
 * an event or a notification.
 */
@RestController
@Tag(name = "assignments")
public class AssignmentGroupController {

	private static final String BASE = "/api/v1/schools/{schoolId}/assignments/{assignmentId}";

	private final AssignmentGroupService groups;

	private final AssignmentExtensionService extensions;

	AssignmentGroupController(AssignmentGroupService groups, AssignmentExtensionService extensions) {
		this.groups = groups;
		this.extensions = extensions;
	}

	// --- groups ----------------------------------------------------------------------------------

	@GetMapping(BASE + "/groups")
	@Operation(operationId = "listAssignmentGroups",
			summary = "The groups of a group assignment as the caller may read them: the class's reviewing teachers every group with its members' names, mark and extension; a student their own group with its members' names; a guardian the group of their own child with that child only (never the other members, no mark, no extension). Anybody else, and an assignment that is not group work, an empty list")
	public List<AssignmentGroupView> list(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.groups.list(CurrentUser.require(), schoolId, assignmentId);
	}

	@PostMapping(BASE + "/groups")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createAssignmentGroup",
			summary = "Forms a group of a group assignment (the assignment's reviewing teachers only; 409 assignments.not_group_work, 403 assignments.not_allowed for others who see the assignment). A label of at most 40 characters (409 assignments.group_name_taken) and members: ACTIVE students of the class the assignment is addressed to (400 assignments.group_member_invalid), at most the school's assignments.group.max_size (400 assignments.group_too_large), none in another group of the assignment (409 assignments.student_in_other_group). Allowed before and after publishing; recorded in the group history")
	public AssignmentGroupView create(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentGroupRequest request) {
		return this.groups.create(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@PatchMapping(BASE + "/groups/{groupId}")
	@Operation(operationId = "updateAssignmentGroup",
			summary = "Renames a group and/or replaces its members (the assignment's reviewing teachers only). Members added or removed are recorded in the history, with whether the group already had a hand-in; a removed member loses the group's work and their adjusted mark. 404 assignments.group_not_found")
	public AssignmentGroupView update(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID groupId,
			@Valid @RequestBody AssignmentGroupUpdateRequest request) {
		return this.groups.update(CurrentUser.require(), schoolId, assignmentId, groupId, request);
	}

	@DeleteMapping(BASE + "/groups/{groupId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssignmentGroup",
			summary = "Deletes a group that has no hand-in (409 assignments.group_has_work: the children's work stays). Its extension goes with it and the history says so")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID groupId) {
		this.groups.delete(CurrentUser.require(), schoolId, assignmentId, groupId);
	}

	@GetMapping(BASE + "/groups/history")
	@Operation(operationId = "listAssignmentGroupHistory",
			summary = "Who was added to and removed from the groups of the assignment, and when, newest first, keyset paged: the assignment's reviewing teachers only. Ids and actions only, no labels or names")
	public CursorPage<AssignmentGroupHistoryEntry> groupHistory(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.groups.history(CurrentUser.require(), schoolId, assignmentId, cursor, limit);
	}

	@PutMapping(BASE + "/groups/{groupId}/mark")
	@Operation(operationId = "putAssignmentGroupMark",
			summary = "Gives a group one mark, with the members whose own mark differs (replaces the previous one): the assignment's reviewing teachers only, while the assignment is PUBLISHED or CLOSED (409 assignments.invalid_state). Scores 0 to 99999.99 with at most two decimals (400 assignments.mark_invalid), adjustments only for members (400 assignments.mark_member_invalid). Students and guardians never read it from here: the gradebook link receives one result per student")
	public AssignmentGroupView putMark(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID groupId,
			@Valid @RequestBody AssignmentGroupMarkRequest request) {
		return this.groups.putMark(CurrentUser.require(), schoolId, assignmentId, groupId, request);
	}

	@DeleteMapping(BASE + "/groups/{groupId}/mark")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssignmentGroupMark", summary = "Takes the mark of a group back (404 assignments.mark_not_found when there is none)")
	public void deleteMark(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID groupId) {
		this.groups.deleteMark(CurrentUser.require(), schoolId, assignmentId, groupId);
	}

	// --- extensions ------------------------------------------------------------------------------

	@GetMapping(BASE + "/extensions")
	@Operation(operationId = "listAssignmentExtensions",
			summary = "The extended deadlines of the assignment (a student's, or a group's in group work), keyset paged: the assignment's reviewing teachers only. A student, a guardian or a classmate never reads this (403 assignments.not_allowed or 404): they see only their own effective deadline in the assignment view")
	public CursorPage<AssignmentExtensionView> listExtensions(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.extensions.list(CurrentUser.require(), schoolId, assignmentId, cursor, limit);
	}

	@PutMapping(BASE + "/extensions")
	@Operation(operationId = "putAssignmentExtension",
			summary = "Sets or changes the extended deadline of ONE student (an assignment for individuals) or ONE group (group work): exactly one of studentId and groupId (400 assignments.extension_target_invalid). dueAt must be in the future (400 assignments.extension_in_past) and later than the assignment's (400 assignments.extension_not_later); lateUntil only when late work is allowed and after dueAt (400 assignments.extension_late_invalid); a reason code. Allowed in every status but ARCHIVED, before and after the original deadline (409 assignments.no_deadline when the assignment has none). The student or the group's members and their guardians are told once (generic text, only once the assignment is published); nobody else. The assignment's reviewing teachers only")
	public AssignmentExtensionView putExtension(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentExtensionRequest request) {
		return this.extensions.set(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@DeleteMapping(BASE + "/extensions/{extensionId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssignmentExtension",
			summary = "Takes an extension back: the assignment's own deadline applies again (404 assignments.extension_not_found). The student or the group is told once")
	public void deleteExtension(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID extensionId) {
		this.extensions.remove(CurrentUser.require(), schoolId, assignmentId, extensionId);
	}

	@GetMapping(BASE + "/extensions/history")
	@Operation(operationId = "listAssignmentExtensionHistory",
			summary = "Every change of an extension of the assignment (who, when, the old and new dates, the reason code), newest first, keyset paged: the assignment's reviewing teachers only")
	public CursorPage<AssignmentExtensionHistoryEntry> extensionHistory(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.extensions.history(CurrentUser.require(), schoolId, assignmentId, cursor, limit);
	}

}
