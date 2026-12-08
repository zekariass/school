package com.nemaz.school.assignments.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentModels.SubmissionMarkRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionReviewRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionRosterEntry;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionUpdateRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionView;
import com.nemaz.school.assignments.application.SubmissionService;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;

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
 * Submissions: a student's attempts at an assignment (the student, or a guardian helping a child), and the teacher's review. A
 * submission is visible to the student, their guardians and the assignment's reviewing teachers (once it is no longer a draft),
 * never to classmates: anybody else gets 404. Text and files are children's work: they are never in a URL, a log, an audit row or
 * a notification.
 */
@RestController
@Tag(name = "assignments")
public class SubmissionController {

	private static final String BASE = "/api/v1/schools/{schoolId}/assignments/{assignmentId}";

	private final SubmissionService service;

	SubmissionController(SubmissionService service) {
		this.service = service;
	}

	@PostMapping(BASE + "/submissions")
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createSubmission",
			summary = "Starts an attempt for the caller (a student) or for the child studentId (a guardian with an ACTIVE, unrestricted link that allows academics; the attempt records who handed it in). Idempotent by clientOpId (no Idempotency-Key header): the same id again returns the attempt that already exists, whatever else was sent. mode DRAFT (default) or SUBMIT. Only while the assignment is PUBLISHED and before its deadline, or after it when late work is allowed (409 assignments.closed / past_due; the attempt is marked late). Only the first attempt, or a new one after the teacher asked for a resubmission and attempts are left (409 assignments.attempt_in_progress / already_submitted / attempt_closed / marked_by_teacher / no_attempts_left). Files are READY uploads of purpose SUBMISSION of the caller of the kinds the assignment accepts (409 media.scan_pending / media.quarantined for a document that is scanned or rejected). 403 assignments.not_allowed for everybody who is not that student or their guardian; the shared work of a group assignment is written by the members themselves only (403 for their guardians)")
	public SubmissionView create(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @Valid @RequestBody SubmissionRequest request) {
		return this.service.create(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@GetMapping(BASE + "/submissions")
	@Operation(operationId = "listAssignmentSubmissions",
			summary = "The assignment's addressed students with their latest handed-in attempt (state NOT_STARTED, SUBMITTED, RETURNED, RESUBMIT_REQUESTED, EXCUSED or MISSING; a draft is invisible to teachers), keyset paged by student: the assignment's reviewing teachers only (403 assignments.not_allowed for others who see the assignment)")
	public CursorPage<SubmissionRosterEntry> roster(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.service.roster(CurrentUser.require(), schoolId, assignmentId, cursor, limit);
	}

	@GetMapping(BASE + "/students/{studentId}/submissions")
	@Operation(operationId = "listStudentSubmissions",
			summary = "The attempts of one student at the assignment, oldest first, as far as the caller may read them (the student and their guardians: every attempt; the reviewing teachers: those handed in). Nothing readable is an empty list")
	public List<SubmissionView> attempts(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID studentId) {
		return this.service.attempts(CurrentUser.require(), schoolId, assignmentId, studentId);
	}

	@GetMapping(BASE + "/submissions/{submissionId}")
	@Operation(operationId = "getSubmission", summary = "One attempt. 404 assignments.submission_not_found for everybody who may not read it, classmates included. The guardian of a member of a group gets the state of the shared hand-in without its work")
	public SubmissionView get(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID submissionId) {
		return this.service.get(CurrentUser.require(), schoolId, assignmentId, submissionId);
	}

	@PatchMapping(BASE + "/submissions/{submissionId}")
	@Operation(operationId = "updateSubmission",
			summary = "Edits a DRAFT attempt (the student or their guardian; 409 assignments.not_draft otherwise, 409 assignments.closed / past_due when the assignment no longer accepts work)")
	public SubmissionView update(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID submissionId,
			@Valid @RequestBody SubmissionUpdateRequest request) {
		return this.service.update(CurrentUser.require(), schoolId, assignmentId, submissionId, request);
	}

	@PostMapping(BASE + "/submissions/{submissionId}/submit")
	@Operation(operationId = "submitSubmission",
			summary = "Hands a DRAFT attempt in (the student or their guardian). Handing in what is already handed in returns it unchanged. 400 assignments.submission_empty, 409 assignments.closed / past_due")
	public SubmissionView submit(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID submissionId) {
		return this.service.submit(CurrentUser.require(), schoolId, assignmentId, submissionId);
	}

	@PostMapping(BASE + "/submissions/{submissionId}/review")
	@Operation(operationId = "reviewSubmission",
			summary = "A reviewing teacher RETURNs a handed-in attempt with feedback, or asks for a resubmission (REQUEST_RESUBMISSION: a new attempt can then be started while attempts are left; 409 assignments.no_attempts_left raises with maxAttempts first). The student and their guardians are told (generic text). 409 assignments.not_submitted")
	public SubmissionView review(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID submissionId,
			@Valid @RequestBody SubmissionReviewRequest request) {
		return this.service.review(CurrentUser.require(), schoolId, assignmentId, submissionId, request);
	}

	@PutMapping(BASE + "/students/{studentId}/mark")
	@Operation(operationId = "markStudentSubmission",
			summary = "A reviewing teacher marks an addressed student who handed nothing in as MISSING or EXCUSED (an unsubmitted draft of theirs is discarded). 409 assignments.mark_not_allowed once something was handed in, 404 assignments.student_not_found")
	public SubmissionView mark(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID studentId,
			@Valid @RequestBody SubmissionMarkRequest request) {
		return this.service.mark(CurrentUser.require(), schoolId, assignmentId, studentId, request.status());
	}

	@DeleteMapping(BASE + "/students/{studentId}/mark")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "unmarkStudentSubmission", summary = "Takes a MISSING or EXCUSED mark back. 404 assignments.submission_not_found when there is none")
	public void unmark(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @PathVariable UUID studentId) {
		this.service.unmark(CurrentUser.require(), schoolId, assignmentId, studentId);
	}

}
