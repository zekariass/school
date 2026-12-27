package com.nemaz.school.assignments.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentModels.AssignmentObjectivesRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentPublishRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentUpdateRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentView;
import com.nemaz.school.assignments.application.AssignmentModels.StudentAssignmentEntry;
import com.nemaz.school.assignments.application.AssignmentQueries;
import com.nemaz.school.assignments.application.AssignmentTranslations;
import com.nemaz.school.translation.ItemTranslationView;
import com.nemaz.school.assignments.application.AssignmentService;
import com.nemaz.school.assignments.application.AssignmentTags;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;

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
 * Assignments of a class: set by its LEAD, CO_TEACHER and the SUBJECT_TEACHER of the subject, read by those teachers, the students
 * addressed and their guardians. School-scoped: 404 {@code school.not_found} for callers who cannot see the school, 403
 * {@code assignments.feature_disabled} when the school has not got the feature, 404 {@code assignments.not_found} for assignments the
 * caller may not see (exactly like unknown ids), 403 {@code assignments.not_allowed} for ones they see but may not change. Files are
 * uploaded first (purpose ASSIGNMENT, context SCHOOL, through {@code /api/v1/media/uploads}) and attached here by id.
 */
@RestController
@Tag(name = "assignments")
public class AssignmentController {

	private static final String BASE = "/api/v1/schools/{schoolId}/assignments";

	private final AssignmentService service;

	private final AssignmentQueries queries;

	private final AssignmentTags tags;

	private final AssignmentTranslations translations;

	AssignmentController(AssignmentService service, AssignmentQueries queries, AssignmentTags tags,
			AssignmentTranslations translations) {
		this.translations = translations;
		this.service = service;
		this.queries = queries;
		this.tags = tags;
	}

	@PostMapping(BASE)
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createAssignment",
			summary = "Sets an assignment for a class: an ACTIVE LEAD or CO_TEACHER of the class (any of its subjects, or none), or its SUBJECT_TEACHER for their own subject only (403 assignments.not_allowed otherwise; 404 class.not_found when the class is not visible). mode DRAFT (default) or PUBLISH (SCHEDULED when publishAt is in the future). Text is plain text. Late policy: allowLate (default true) and lateUntil; maxAttempts (default 1). targetStudentIds names a subset of the class's ACTIVE students (400 assignments.target_invalid). Files are READY uploads of purpose ASSIGNMENT of the caller (409 media.scan_pending / media.quarantined while a document is scanned or was rejected). 400 assignments.* validation codes, 429 assignments.rate_limited")
	public AssignmentView create(@Valid @RequestBody AssignmentRequest request, @PathVariable UUID schoolId) {
		return this.service.create(CurrentUser.require(), schoolId, request);
	}

	@GetMapping("/api/v1/schools/{schoolId}/classes/{classId}/assignments")
	@Operation(operationId = "listClassAssignments",
			summary = "The assignments of a class that the caller may see, newest first, keyset paged: the class's reviewing teachers every status (drafts only they), its other teachers and managers every status but DRAFT, the students addressed and their guardians only PUBLISHED and CLOSED ones. An optional status filter")
	public CursorPage<AssignmentView> listClass(@PathVariable UUID schoolId, @PathVariable UUID classId,
			@RequestParam(required = false) AssignmentStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.queries.listClass(CurrentUser.require(), schoolId, classId, status, cursor, limit);
	}

	@GetMapping("/api/v1/schools/{schoolId}/students/{studentId}/assignments")
	@Operation(operationId = "listStudentAssignments",
			summary = "A student's assignments with their latest attempt of each, newest first: the student themself, or a guardian with an ACTIVE, unrestricted link that allows academics. Only PUBLISHED and CLOSED assignments addressed to the student. 404 assignments.student_not_found for everybody else")
	public CursorPage<StudentAssignmentEntry> listForStudent(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@RequestParam(required = false) AssignmentStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.queries.listForStudent(CurrentUser.require(), schoolId, studentId, status, cursor, limit);
	}

	@GetMapping(BASE + "/{assignmentId}")
	@Operation(operationId = "getAssignment",
			summary = "One assignment as the caller may see it (see the list). targetStudentIds only for the class's reviewing teachers. 404 assignments.not_found for everybody else, classmates who are not addressed included")
	public AssignmentView get(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.queries.get(CurrentUser.require(), schoolId, assignmentId);
	}

	@PostMapping(BASE + "/{assignmentId}/translation")
	@Operation(operationId = "translateAssignment",
			summary = "Translate of the title and instructions (body) of a published or closed assignment the caller may see (as getAssignment: 404 assignments.not_found), into language (one of the school country's languages; default the caller's own when offered). Labelled machine translation, cached, the class's students' names masked (proposed decision D76). 409 assignments.translation_not_published for a draft or scheduled one, 403 assignments.translation_disabled unless assignments.translation.enabled; 400 translation.language_invalid, 422 translation.language_not_offered, 429 translation.rate_limited / translation.school_limit_reached, 503 translation.unavailable")
	public ItemTranslationView translate(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@RequestParam(required = false) String language) {
		return this.translations.translate(CurrentUser.require(), schoolId, assignmentId, language);
	}

	@PatchMapping(BASE + "/{assignmentId}")
	@Operation(operationId = "updateAssignment",
			summary = "Edits an assignment (its reviewing teachers). A DRAFT or SCHEDULED one changes in every field; a published one only title, instructions, dueAt, allowLate, lateUntil, maxAttempts (never lower: 409 assignments.attempts_lower) and files (409 assignments.published_locked for the rest). 409 assignments.invalid_state when ARCHIVED")
	public AssignmentView update(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentUpdateRequest request) {
		return this.service.update(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@PostMapping(BASE + "/{assignmentId}/publish")
	@Operation(operationId = "publishAssignment",
			summary = "Publishes a DRAFT or SCHEDULED assignment now, or schedules it at publishAt when that is in the future. The addressed students and their guardians are told (generic text). 409 assignments.invalid_state, 400 assignments.due_in_past / due_before_publish")
	public AssignmentView publish(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@RequestBody(required = false) AssignmentPublishRequest request) {
		return this.service.publish(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@PostMapping(BASE + "/{assignmentId}/close")
	@Operation(operationId = "closeAssignment", summary = "Stops accepting work on a PUBLISHED assignment (CLOSED). 409 assignments.invalid_state")
	public AssignmentView close(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.service.close(CurrentUser.require(), schoolId, assignmentId);
	}

	@PostMapping(BASE + "/{assignmentId}/reopen")
	@Operation(operationId = "reopenAssignment", summary = "Accepts work again on a CLOSED assignment (PUBLISHED). 409 assignments.invalid_state")
	public AssignmentView reopen(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.service.reopen(CurrentUser.require(), schoolId, assignmentId);
	}

	@PostMapping(BASE + "/{assignmentId}/archive")
	@Operation(operationId = "archiveAssignment",
			summary = "Archives a PUBLISHED or CLOSED assignment: students and guardians no longer see it, its reviewers do. 409 assignments.invalid_state")
	public AssignmentView archive(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.service.archive(CurrentUser.require(), schoolId, assignmentId);
	}

	@GetMapping(BASE + "/{assignmentId}/objectives")
	@Operation(operationId = "listAssignmentObjectives",
			summary = "The learning objectives of an assignment (curriculum tags), for whoever may read the assignment; empty while the school has the curriculum feature off. 404 assignments.not_found")
	public List<ObjectiveTag> objectives(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.tags.tags(CurrentUser.require(), schoolId, assignmentId);
	}

	@PutMapping(BASE + "/{assignmentId}/objectives")
	@Operation(operationId = "replaceAssignmentObjectives",
			summary = "Makes the assignment's learning objectives exactly the given ones (its reviewing teachers; 403 curriculum.tag_denied for other readers, 403 curriculum.feature_disabled while the school has the curriculum off). 422 curriculum.too_many_tags / objective_unavailable")
	public List<ObjectiveTag> replaceObjectives(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentObjectivesRequest request) {
		return this.tags.replace(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@DeleteMapping(BASE + "/{assignmentId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssignment",
			summary = "Deletes a DRAFT or SCHEDULED assignment (nobody has seen it) with its files; a published one is closed or archived. 409 assignments.invalid_state")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		this.service.delete(CurrentUser.require(), schoolId, assignmentId);
	}

}
