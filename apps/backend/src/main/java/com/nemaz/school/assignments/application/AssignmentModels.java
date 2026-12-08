package com.nemaz.school.assignments.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaVariant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Enumerations, requests and views of the assignments API (M17a). Schema names are prefixed {@code Assignment} or
 * {@code Submission} (OpenAPI needs unique names). <b>Requests that carry text override {@code toString}</b>: a title, an
 * instruction, a submission or a feedback never reaches a log through a record.
 */
public final class AssignmentModels {

	private AssignmentModels() {
	}

	public enum AssignmentType {

		HOMEWORK, CLASSWORK, PROJECT, REVISION, OTHER

	}

	public enum AssignmentStatus {

		DRAFT, SCHEDULED, PUBLISHED, CLOSED, ARCHIVED

	}

	/** What a student may hand in: written text, photos, documents (PDF). */
	public enum SubmissionType {

		TEXT, PHOTO, FILE

	}

	public enum SubmissionStatus {

		DRAFT, SUBMITTED, RETURNED, RESUBMIT_REQUESTED, EXCUSED, MISSING

	}

	/** What creating an assignment does: keep it as a DRAFT (default), or PUBLISH it (now, or at publishAt). */
	public enum AssignmentMode {

		DRAFT, PUBLISH

	}

	public enum SubmissionMode {

		DRAFT, SUBMIT

	}

	public enum ReviewAction {

		RETURN, REQUEST_RESUBMISSION

	}

	/** What a teacher may mark for a student who handed nothing in. */
	public enum MarkStatus {

		MISSING, EXCUSED

	}

	// --- requests ------------------------------------------------------------------------------

	@Schema(description = "A new assignment for a class. Text is plain text. mode DRAFT (default) keeps it private to the class's teachers; PUBLISH publishes it now, or at publishAt when that is in the future (status SCHEDULED). submissionTypes defaults to TEXT, PHOTO and FILE. targetStudentIds names a subset of the class (omitted or empty: the whole class). mediaIds are READY uploads of purpose ASSIGNMENT (context SCHOOL) of the caller. maxAttempts defaults to 1; a later attempt is only started when the teacher requests a resubmission")
	public record AssignmentRequest(@NotNull UUID classId, UUID subjectId, UUID academicPeriodId, @NotNull AssignmentType assignmentType,
			@NotNull @Size(min = 1, max = 200) String title, @Size(max = 8000) String instructions,
			@Size(max = 3) List<SubmissionType> submissionTypes, Instant publishAt, Instant dueAt, Boolean allowLate, Instant lateUntil,
			Integer maxAttempts, @Size(max = 500) List<UUID> targetStudentIds, @Size(max = 10) List<UUID> mediaIds, AssignmentMode mode,
			@Schema(description = "A group assignment: the students hand in one shared piece of work per group (default false). The teacher forms the groups; fixed once the assignment is published") Boolean groupWork) {

		@Override
		public String toString() {
			return "AssignmentRequest[class=" + this.classId + "]";
		}

	}

	@Schema(description = "Edits an assignment. A null field is unchanged; an empty instruction clears it; clearDueAt and clearLateUntil remove a date; mediaIds replaces the files. Once published only title, instructions, dueAt, allowLate, lateUntil, maxAttempts (not lower) and the files change; type, subject, submission types and targets change while the assignment is a DRAFT or SCHEDULED")
	public record AssignmentUpdateRequest(AssignmentType assignmentType, UUID subjectId, @Size(min = 1, max = 200) String title,
			@Size(max = 8000) String instructions, @Size(max = 3) List<SubmissionType> submissionTypes, Instant publishAt, Instant dueAt,
			Boolean clearDueAt, Boolean allowLate, Instant lateUntil, Boolean clearLateUntil, Integer maxAttempts,
			@Size(max = 500) List<UUID> targetStudentIds, Boolean assignToAll, @Size(max = 10) List<UUID> mediaIds,
			@Schema(description = "Turns group work on or off while the assignment is a DRAFT or SCHEDULED (409 assignments.groups_exist when switching it off with groups formed)") Boolean groupWork) {

		@Override
		public String toString() {
			return "AssignmentUpdateRequest[]";
		}

	}

	@Schema(description = "Publishes a DRAFT (or SCHEDULED) assignment now, or at publishAt when that is in the future")
	public record AssignmentPublishRequest(Instant publishAt) {
	}

	@Schema(description = "Starts a submission for the caller (a student) or for the child named by studentId (a guardian with an ACTIVE, unrestricted link that allows academics). clientOpId is the idempotency key of the user's action: the same id again returns the attempt that was already created, whatever the client sent this time. mode DRAFT (default) keeps the work private to the student and their guardians; SUBMIT hands it in. Files are READY uploads of purpose SUBMISSION (context SCHOOL) of the caller")
	public record SubmissionRequest(UUID studentId, @NotNull UUID clientOpId, @Size(max = 20000) String textContent,
			@Size(max = 10) List<UUID> mediaIds, SubmissionMode mode,
			@Schema(description = "Group assignments: the group the work is for (an offline hand-in carries the id, never a name). The server uses the student's own group; a different id is 409 assignments.group_mismatch") UUID groupId) {

		@Override
		public String toString() {
			return "SubmissionRequest[op=" + this.clientOpId + "]";
		}

	}

	@Schema(description = "Edits a DRAFT submission. A null field is unchanged; empty text clears it; mediaIds replaces the files")
	public record SubmissionUpdateRequest(@Size(max = 20000) String textContent, @Size(max = 10) List<UUID> mediaIds,
			@Schema(description = "The version of the attempt the edit was made against (SubmissionView.version). Required for a group's hand-in (400 assignments.expected_version_required), where another member may have changed it: a different version is 409 assignments.submission_changed") Integer expectedVersion) {

		@Override
		public String toString() {
			return "SubmissionUpdateRequest[]";
		}

	}

	@Schema(description = "A teacher's decision on a SUBMITTED attempt: RETURN it with feedback, or REQUEST_RESUBMISSION (a new attempt can then be started while attempts are left; feedback tells what to change)")
	public record SubmissionReviewRequest(@NotNull ReviewAction action, @Size(max = 8000) String feedback) {

		@Override
		public String toString() {
			return "SubmissionReviewRequest[action=" + this.action + "]";
		}

	}

	@Schema(description = "Makes the assignment's learning objectives exactly these (an empty list removes them all; at most 50). A new tag needs an objective of an ACTIVE curriculum version in force that the school may use; one the assignment already has stays")
	public record AssignmentObjectivesRequest(@Size(max = 50) List<UUID> objectiveIds) {
	}

	@Schema(description = "Marks a student who handed nothing in as MISSING or EXCUSED")
	public record SubmissionMarkRequest(@NotNull MarkStatus status) {
	}

	// --- views ---------------------------------------------------------------------------------

	@Schema(description = "One file: ids and variant names, never URLs (ask GET /media/{id}/url for a signed link)")
	public record AssignmentFileView(@NotNull UUID mediaId, int sortOrder, @NotNull MediaKind kind, @NotNull String mimeType, Integer width,
			Integer height, @NotNull List<MediaVariant> variants) {
	}

	@Schema(description = "What the caller may do with the assignment, decided by the server (a client never derives it from a role)")
	public record AssignmentCapabilities(boolean canEdit, boolean canPublish, boolean canClose, boolean canArchive, boolean canDelete,
			boolean canReview, boolean canSubmit) {
	}

	@Schema(description = "An assignment. Teachers of the class (LEAD, CO_TEACHER, the SUBJECT_TEACHER of its subject) see targetStudentIds and every status; students and guardians only see PUBLISHED and CLOSED assignments that are addressed to the child")
	public record AssignmentView(@NotNull UUID id, @NotNull UUID schoolId, @NotNull UUID classId, String className, UUID subjectId,
			String subjectName, UUID academicPeriodId, @NotNull AssignmentType assignmentType, @NotNull String title, String instructions,
			@NotNull List<SubmissionType> submissionTypes, Instant publishAt, Instant dueAt, boolean allowLate, Instant lateUntil,
			int maxAttempts, boolean assignedToAll, @NotNull AssignmentStatus status, Instant publishedAt, Instant closedAt,
			@NotNull UUID createdBy, @NotNull Instant createdAt, @NotNull List<AssignmentFileView> files,
			@Schema(description = "The students the assignment is addressed to when it is not for the whole class; only for the class's teachers") List<UUID> targetStudentIds,
			boolean groupWork,
			@Schema(description = "Group assignments, for the class's reviewing teachers: the most students in one group (a school setting)") Integer groupMaxSize,
			@Schema(description = "For students and guardians (null for the class's teachers): the deadline that applies to each child the caller may act for, with the extension (if any) of that child or their group applied. This is the only deadline a client shows to them; dueAt and lateUntil above are the assignment's own") List<AssignmentGroupModels.AssignmentDeadlineView> myDeadlines,
			@Schema(description = "Whether a submission would still be accepted right now (published, not closed, before the deadline or late work allowed). For a student or guardian: whether it would be for at least one child of theirs, with the child's own deadline") boolean acceptingSubmissions,
			@NotNull AssignmentCapabilities capabilities) {
	}

	@Schema(description = "One attempt of a student. Feedback is shown to the student, their guardians and the class's reviewing teachers; a DRAFT only to the student and their guardians. For a group's shared hand-in the guardian of a member gets its state only (status, dates, late): textContent, feedback and contributions are absent and files is empty")
	public record SubmissionView(@NotNull UUID id, @NotNull UUID assignmentId, @Schema(description = "The student who owns the attempt; null for the shared hand-in of a group (see groupId)") UUID studentId,
			@Schema(description = "The group that owns the attempt (group assignments)") UUID groupId, @Schema(description = "The group's label") String groupName,
			int attemptNumber,
			@NotNull SubmissionStatus status, boolean late, String textContent, UUID submittedBy,
			@Schema(description = "Role of the person who handed it in: STUDENT or GUARDIAN") String submittedByRole, Instant submittedAt,
			Instant returnedAt, String feedback, @NotNull Instant createdAt, @NotNull List<AssignmentFileView> files,
			@NotNull SubmissionCapabilities capabilities, int version,
			@Schema(description = "A group's hand-in: who contributed what and when, for the class's reviewing teachers and the group's own students (never for guardians); null otherwise") List<AssignmentGroupModels.SubmissionContributorView> contributions) {
	}

	@Schema(description = "What the caller may do with this attempt")
	public record SubmissionCapabilities(boolean canEdit, boolean canSubmit, boolean canReview, boolean canMark) {
	}

	@Schema(description = "A student of an assignment as the teacher sees them: the latest attempt, or NOT_STARTED")
	public record SubmissionRosterEntry(@NotNull UUID studentId, String displayName, @NotNull String state, SubmissionView latest,
			int attempts, @Schema(description = "Group assignments: the student's group") UUID groupId, String groupName) {
	}

	@Schema(description = "An assignment in a student's list with the student's latest attempt (null when nothing was started)")
	public record StudentAssignmentEntry(@NotNull AssignmentView assignment, SubmissionView latest, int attempts,
			@Schema(description = "Whether a new attempt can be started now (none open, attempts left or no attempt yet, not marked by a teacher)") boolean canStartAttempt) {
	}

}
