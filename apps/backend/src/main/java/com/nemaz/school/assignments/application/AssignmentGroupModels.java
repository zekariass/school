package com.nemaz.school.assignments.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Requests and views of group work and individual deadlines (M17c). Schema names start with {@code Assignment} or
 * {@code Submission} (OpenAPI needs unique names). <b>Requests that carry a label or a mark override {@code toString}</b>: a
 * group's label or a score never reaches a log through a record.
 */
public final class AssignmentGroupModels {

	private AssignmentGroupModels() {
	}

	/** Why a deadline was extended: a code the teacher reads, never free text about a child. */
	public enum ExtensionReason {

		ILLNESS, ABSENCE, SUPPORT_NEEDS, TECHNICAL_PROBLEM, OTHER

	}

	public enum ExtensionAction {

		SET, CHANGED, REMOVED

	}

	public enum GroupAction {

		GROUP_CREATED, GROUP_RENAMED, GROUP_DELETED, MEMBER_ADDED, MEMBER_REMOVED

	}

	public enum ContributionAction {

		CREATE, EDIT, SUBMIT

	}

	// --- groups ----------------------------------------------------------------------------------

	@Schema(description = "A new group of a group assignment: a label such as \"Team 1\" (at most 40 characters, never text about a child) and its members, ACTIVE students of the class that the assignment is addressed to (at most the school's assignments.group.max_size; one group per student per assignment)")
	public record AssignmentGroupRequest(@NotNull @Size(min = 1, max = 40) String name, @Size(max = 30) List<UUID> memberIds) {

		@Override
		public String toString() {
			return "AssignmentGroupRequest[members=" + ((this.memberIds == null) ? 0 : this.memberIds.size()) + "]";
		}

	}

	@Schema(description = "Edits a group. A null field is unchanged; memberIds replaces the members (members added or removed are recorded, after the first hand-in too)")
	public record AssignmentGroupUpdateRequest(@Size(min = 1, max = 40) String name, @Size(max = 30) List<UUID> memberIds) {

		@Override
		public String toString() {
			return "AssignmentGroupUpdateRequest[]";
		}

	}

	@Schema(description = "One member of a group")
	public record AssignmentGroupMemberView(@NotNull UUID studentId, String displayName) {
	}

	@Schema(description = "One student's mark of a group assignment: the group's mark, or the teacher's adjustment for them")
	public record AssignmentStudentMarkView(@NotNull UUID studentId, @NotNull BigDecimal score, boolean adjusted) {
	}

	@Schema(description = "A member's adjusted mark")
	public record AssignmentGroupMarkAdjustment(@NotNull UUID studentId, @NotNull BigDecimal score) {

		@Override
		public String toString() {
			return "AssignmentGroupMarkAdjustment[]";
		}

	}

	@Schema(description = "The mark of a group: one score for everybody, and the members whose own score differs (replaces the previous mark). Scores are 0 to 99999.99 with at most two decimals; the scale belongs to the gradebook link")
	public record AssignmentGroupMarkRequest(@NotNull BigDecimal score, @Size(max = 30) List<AssignmentGroupMarkAdjustment> adjustments) {

		@Override
		public String toString() {
			return "AssignmentGroupMarkRequest[]";
		}

	}

	@Schema(description = "The mark of a group as the class's reviewing teachers see it; students and guardians never read marks from here")
	public record AssignmentGroupMarkView(@NotNull BigDecimal score, @NotNull List<AssignmentGroupMarkAdjustment> adjustments,
			@NotNull List<AssignmentStudentMarkView> studentMarks, @NotNull Instant markedAt) {
	}

	@Schema(description = "The extension of a group's deadline (only for the class's reviewing teachers)")
	public record AssignmentExtensionSummary(@NotNull UUID id, @NotNull Instant dueAt, Instant lateUntil, @NotNull ExtensionReason reasonCode) {
	}

	@Schema(description = "A group of a group assignment. The class's reviewing teachers see every group with its members, its mark and its extension; a student sees their own group with its members' names; a guardian sees the group of their own child with that child only (never the other members) and no mark")
	public record AssignmentGroupView(@NotNull UUID id, @NotNull UUID assignmentId, @NotNull String name,
			@NotNull List<AssignmentGroupMemberView> members, int memberCount,
			@Schema(description = "The state of the group's hand-in: NOT_STARTED, DRAFT, SUBMITTED, RETURNED or RESUBMIT_REQUESTED (teachers never see a draft: it shows as NOT_STARTED until handed in)") @NotNull String handInStatus,
			@Schema(description = "Only for the class's reviewing teachers") AssignmentGroupMarkView mark,
			@Schema(description = "Only for the class's reviewing teachers") AssignmentExtensionSummary extension, @NotNull Instant createdAt) {
	}

	@Schema(description = "One change of a group or its members. Ids only: no label, no name")
	public record AssignmentGroupHistoryEntry(@NotNull UUID id, @NotNull UUID groupId, UUID studentId, @NotNull GroupAction action,
			boolean afterHandIn, UUID actorId, @NotNull Instant at) {
	}

	// --- extensions ------------------------------------------------------------------------------

	@Schema(description = "Sets or changes the extension of ONE student (an assignment for individuals) or ONE group (a group assignment): name exactly one of studentId and groupId. dueAt must be in the future and later than the assignment's; lateUntil (only when the assignment allows late work) later than dueAt. Allowed in every status but ARCHIVED, before and after the original deadline")
	public record AssignmentExtensionRequest(UUID studentId, UUID groupId, @NotNull Instant dueAt, Instant lateUntil,
			@NotNull ExtensionReason reasonCode) {

		@Override
		public String toString() {
			return "AssignmentExtensionRequest[]";
		}

	}

	@Schema(description = "An extension: only for the class's reviewing teachers (classmates never learn of it; the reason is a code only teachers read)")
	public record AssignmentExtensionView(@NotNull UUID id, @NotNull UUID assignmentId, UUID studentId, UUID groupId, @NotNull Instant dueAt,
			Instant lateUntil, @NotNull ExtensionReason reasonCode, @NotNull UUID setBy, @NotNull Instant updatedAt) {
	}

	@Schema(description = "One change of an extension: who, when, the old and the new dates and the reason code")
	public record AssignmentExtensionHistoryEntry(@NotNull UUID id, UUID studentId, UUID groupId, @NotNull ExtensionAction action,
			Instant oldDueAt, Instant newDueAt, Instant oldLateUntil, Instant newLateUntil, ExtensionReason reasonCode, UUID actorId,
			@NotNull Instant at) {
	}

	@Schema(description = "The deadline that applies to one child: the assignment's, or the child's (or their group's) extension when there is one. accepting says whether work would be accepted for the child right now (and, in a group assignment, the child has a group)")
	public record AssignmentDeadlineView(@NotNull UUID studentId, Instant dueAt, Instant lateUntil, boolean extended, boolean accepting) {
	}

	@Schema(description = "One contribution to a group's hand-in: which member, what, when (version is the attempt's version after it)")
	public record SubmissionContributorView(@NotNull UUID studentId, String displayName, boolean onBehalf, @NotNull ContributionAction action,
			int version, @NotNull Instant at) {
	}

}
