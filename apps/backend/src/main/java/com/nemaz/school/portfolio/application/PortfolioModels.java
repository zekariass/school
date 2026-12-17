package com.nemaz.school.portfolio.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaSummary;
import com.nemaz.school.media.MediaVariant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Enumerations, requests and views of the portfolio API. Schema names are prefixed {@code Portfolio} (OpenAPI needs unique names). */
public final class PortfolioModels {

	private PortfolioModels() {
	}

	public enum PortfolioStatus {

		DRAFT, SUBMITTED, CHANGES_REQUESTED, APPROVED, REJECTED, ARCHIVED

	}

	/** The audience of an item, from narrowest to widest. */
	public enum PortfolioVisibility {

		STUDENT_TEACHER, GUARDIANS, CLASS, SCHOOL;

		public int rank() {
			return ordinal();
		}

		public static PortfolioVisibility least(PortfolioVisibility a, PortfolioVisibility b) {
			return (a.rank() <= b.rank()) ? a : b;
		}

		public static PortfolioVisibility ofRank(int rank) {
			return values()[Math.max(0, Math.min(values().length - 1, rank))];
		}

	}

	@Schema(description = "AUDIO and VIDEO are reserved: they are refused with 422 portfolio.item_type_unsupported until the media pipeline can process them safely")
	public enum PortfolioItemType {

		TEXT, PHOTO, DRAWING, SCAN, DOCUMENT, AUDIO, VIDEO

	}

	public enum PortfolioMode {

		DRAFT, SUBMIT

	}

	public enum PortfolioDecision {

		APPROVE, REQUEST_CHANGES, REJECT

	}

	/** How an author of a comment is shown to others: never a name for guardians and students. */
	public enum PortfolioAuthorRole {

		TEACHER, GUARDIAN, STUDENT

	}

	/** Where a featured item is highlighted (M20): the class's showcase or the school's. A feature is a mark, never an audience. */
	public enum PortfolioFeatureScope {

		CLASS, SCHOOL

	}

	public enum PortfolioCollectionType {

		SUBJECT, PROJECT, LEARNING_GOAL, CUSTOM

	}

	/** Why the files of an item are withheld from a viewer (internal; clients see {@code mediaWithheld}). */
	public enum Withheld {

		NONE, OWN_CONSENT, OTHERS

	}

	// --- requests ------------------------------------------------------------------------------

	@Schema(description = "A student's new item about their own work. Text fields are plain text (control and invisible characters are removed). mode DRAFT (default) saves privately, SUBMIT sends it for review")
	public record PortfolioItemRequest(@NotNull PortfolioItemType itemType, @NotNull @Size(max = 2000) String title,
			@Size(max = 4000) String description, @Size(max = 4000) String reflection, @Size(max = 20000) String textContent,
			LocalDate workDate, UUID classId, UUID subjectId, PortfolioVisibility visibility,
			@Size(max = 20) List<UUID> mediaIds, PortfolioMode mode, Boolean showsOtherChildren,
			@Size(max = 40) List<UUID> taggedStudentIds, Boolean confirmNoUnconsentedStudents) {
	}

	@Schema(description = "A teacher's quick capture for a student of the class: the item is approved at once. showsOtherChildren defaults to TRUE when omitted (restrictive); with files and no tagged student, confirmNoUnconsentedStudents must be true")
	public record PortfolioQuickCaptureRequest(@NotNull UUID studentId, @NotNull PortfolioItemType itemType,
			@NotNull @Size(max = 2000) String title, @Size(max = 4000) String description, @Size(max = 4000) String reflection,
			@Size(max = 20000) String textContent, LocalDate workDate, UUID subjectId, PortfolioVisibility visibility,
			@Size(max = 20) List<UUID> mediaIds, Boolean showsOtherChildren, @Size(max = 40) List<UUID> taggedStudentIds,
			Boolean confirmNoUnconsentedStudents) {
	}

	@Schema(description = "Edits a DRAFT or CHANGES_REQUESTED item (its student only). A null field is unchanged; an empty text clears it; mediaIds replaces the files")
	public record PortfolioItemUpdateRequest(@Size(max = 2000) String title, @Size(max = 4000) String description,
			@Size(max = 4000) String reflection, @Size(max = 20000) String textContent, LocalDate workDate, UUID classId,
			UUID subjectId, PortfolioVisibility visibility, @Size(max = 20) List<UUID> mediaIds, Boolean showsOtherChildren,
			@Size(max = 40) List<UUID> taggedStudentIds, Boolean confirmNoUnconsentedStudents) {
	}

	@Schema(description = "A reviewer's decision. REQUEST_CHANGES and REJECT need a note (shown to the student, never to guardians). visibility may only lower the item's audience")
	public record PortfolioReviewRequest(@NotNull PortfolioDecision decision, @Size(max = 2000) String note,
			PortfolioVisibility visibility) {
	}

	@Schema(description = "Sharing an approved item to the class story (U-26). With no other child tagged on the item, confirmNoUnconsentedStudents must be true: the sharer states that nobody without media-publication consent appears; with tagged children each of them needs consent instead")
	public record PortfolioShareRequest(Boolean confirmNoUnconsentedStudents) {
	}

	@Schema(description = "An optional note for archive, unarchive and similar actions")
	public record PortfolioNoteRequest(@Size(max = 2000) String note) {
	}

	@Schema(description = "A short encouraging comment (plain text, 1 to 500 characters)")
	public record PortfolioCommentRequest(@NotNull @Size(max = 2000) String body) {
	}

	@Schema(description = "Why a comment is hidden (audited, 1 to 200 characters)")
	public record PortfolioHideRequest(@NotNull @Size(max = 1000) String reason) {
	}

	// --- views ---------------------------------------------------------------------------------

	@Schema(description = "The class story post an item was shared as (the feed post id, a class id and a time only). Shown to the student and the item's reviewers")
	public record PortfolioStoryShareView(@NotNull UUID postId, @NotNull UUID classId, @NotNull Instant sharedAt) {
	}

	@Schema(description = "A student as classmates and families may know them: BASIC data only (never date of birth, gender or username)")
	public record PortfolioStudentView(@NotNull UUID studentId, String displayName, MediaSummary avatar,
			Map<String, Object> avatarConfig) {
	}

	@Schema(description = "One file of an item: ids and variant names, never URLs (ask GET /media/{id}/url for a signed link)")
	public record PortfolioMediaView(@NotNull UUID mediaId, int sortOrder, @NotNull MediaKind kind, @NotNull String mimeType,
			Integer width, Integer height, @NotNull List<MediaVariant> variants) {
	}

	public record PortfolioTaggedStudent(@NotNull UUID studentId, String displayName) {
	}

	@Schema(description = "What the caller may do with the item now; the server decides, clients only show or hide controls")
	public record PortfolioItemCapabilities(boolean canEdit, boolean canSubmit, boolean canDelete, boolean canReview,
			boolean canArchive, boolean canUnarchive, boolean canFeature, boolean canComment, boolean canShareToStory,
			@Schema(description = "The caller may report this item (the moderation report: POST /moderation/reports with targetType PORTFOLIO_ITEM). False for its own creator and for an item a moderation case has taken down") boolean canReport,
			@Schema(description = "The caller may add formal feedback with an optional rubric (a reviewer of a SUBMITTED or APPROVED item; needs portfolio.full.enabled)") boolean canGiveFeedback,
			@Schema(description = "The caller may change the item's learning-objective tags (a reviewer, not on an ARCHIVED item; needs portfolio.full.enabled and the curriculum feature)") boolean canTagObjectives,
			@Schema(description = "The caller may feature the item for the school's showcase (holders of school.portfolios.review; class reviewers feature for the class)") boolean canFeatureForSchool) {
	}

	@Schema(description = "One portfolio item as the caller may see it. mediaWithheld: the item has files that are hidden from the caller because media consent is missing. reviewNote is for the student and reviewers only")
	public record PortfolioItemView(@NotNull UUID id, @NotNull UUID schoolId, @NotNull PortfolioStudentView student, UUID classId,
			UUID subjectId, @NotNull PortfolioItemType itemType, String title, String description, String reflection,
			String textContent, LocalDate workDate, @NotNull PortfolioStatus status, @NotNull PortfolioVisibility visibility,
			@NotNull PortfolioVisibility effectiveVisibility, boolean featured, @NotNull PortfolioAuthorRole createdByRole,
			Instant createdAt, Instant submittedAt, Instant reviewedAt, @NotNull List<PortfolioMediaView> media,
			boolean mediaWithheld, boolean showsOtherChildren, boolean mediaConfirmed, int taggedStudentCount,
			List<PortfolioTaggedStudent> taggedStudents, String reviewNote, int commentCount,
			@NotNull PortfolioItemCapabilities capabilities,
			@Schema(description = "CLASS or SCHOOL while the item is featured, null otherwise. A feature marks the item for a showcase; the showcase still lists it only to people the item's effective visibility reaches") PortfolioFeatureScope featuredScope,
			@Schema(description = "How many PUBLISHED formal feedbacks the caller may read on this item (0 while portfolio.full.enabled is off)") int feedbackCount,
			@Schema(description = "Set while the item is shared to the class story, for the student and the reviewers only (null for everybody else and while not shared)") PortfolioStoryShareView sharedToStory) {
	}

	@Schema(description = "A row of the status history (student and reviewers only). Reviewers are named, the student is not")
	public record PortfolioHistoryEntry(@NotNull UUID id, @NotNull String action, String fromStatus, String toStatus,
			@NotNull PortfolioAuthorRole actorRole, String actorName, String note, @NotNull Instant createdAt) {
	}

	@Schema(description = "A comment. Guardians and students appear by role label only (no name, no id); mine marks the caller's own. A hidden comment is a tombstone without text")
	public record PortfolioCommentView(@NotNull UUID id, @NotNull PortfolioAuthorRole authorRole, String authorName,
			String body, @NotNull String status, boolean mine, boolean canHide, boolean canDelete, @NotNull Instant createdAt) {
	}

	@Schema(description = "What the caller may do in the school's portfolios")
	public record PortfolioCapabilities(boolean studentMayCreate, boolean canCapture, @NotNull List<UUID> captureClassIds,
			boolean reviewer, @NotNull PortfolioVisibility maxVisibility, boolean guardianComments,
			boolean shareToStoryAvailable, @NotNull List<PortfolioItemType> itemTypes,
			@NotNull List<PortfolioItemType> unsupportedItemTypes,
			@Schema(description = "Collections, formal feedback with rubrics, objective tags and showcases are switched on for the school (portfolio.full.enabled)") boolean fullEnabled,
			@Schema(description = "The caller may propose collections of their own (a student of the school, with student creation and the full portfolio on)") boolean studentMayCurate) {
	}

	// --- collections, feedback, objectives (M20) -------------------------------------------------

	@Schema(description = "A student's new collection of their own items (a term, a project, a learning goal). Plain text. visibility is STUDENT_TEACHER or GUARDIANS (default GUARDIANS; a collection never reaches classmates). itemIds are the student's own items, in the order wanted")
	public record PortfolioCollectionRequest(@NotNull @Size(max = 2000) String title, @Size(max = 4000) String description,
			PortfolioCollectionType collectionType, UUID classId, UUID subjectId, PortfolioVisibility visibility,
			@Size(max = 100) List<UUID> itemIds) {

		@Override
		public String toString() {
			return "PortfolioCollectionRequest[redacted]";
		}

	}

	@Schema(description = "Edits a DRAFT or CHANGES_REQUESTED collection (its student only). A null field is unchanged; an empty description clears it; itemIds replaces the items")
	public record PortfolioCollectionUpdateRequest(@Size(max = 2000) String title, @Size(max = 4000) String description,
			PortfolioCollectionType collectionType, UUID classId, UUID subjectId, PortfolioVisibility visibility,
			@Size(max = 100) List<UUID> itemIds) {

		@Override
		public String toString() {
			return "PortfolioCollectionUpdateRequest[redacted]";
		}

	}

	@Schema(description = "What the caller may do with the collection now; the server decides, clients only show or hide controls")
	public record PortfolioCollectionCapabilities(boolean canEdit, boolean canSubmit, boolean canDelete, boolean canReview,
			boolean canArchive, boolean canUnarchive, boolean canReopen) {
	}

	@Schema(description = "A collection as the caller may see it. items (only on the single read) are the collection's items the caller may see, each exactly as the item itself would be shown; itemCount counts only those. reviewNote is for the student and reviewers only")
	public record PortfolioCollectionView(@NotNull UUID id, @NotNull UUID schoolId, @NotNull PortfolioStudentView student, UUID classId,
			UUID subjectId, @NotNull PortfolioCollectionType collectionType, String title, String description,
			@NotNull PortfolioStatus status, @NotNull PortfolioVisibility visibility, @NotNull PortfolioVisibility effectiveVisibility,
			Instant createdAt, Instant submittedAt, Instant reviewedAt, String reviewNote, int itemCount,
			List<PortfolioItemView> items, @NotNull PortfolioCollectionCapabilities capabilities) {
	}

	@Schema(description = "One chosen rubric level for a criterion, with an optional comment (plain text, at most 300 characters)")
	public record PortfolioRubricScoreRequest(@NotNull UUID criterionId, @NotNull UUID levelId, @Size(max = 1000) String comment) {

		@Override
		public String toString() {
			return "PortfolioRubricScoreRequest[redacted]";
		}

	}

	@Schema(description = "Formal feedback of a reviewing teacher: plain text and/or a rubric of the school with one level per criterion (every criterion exactly once). Guardians never change it")
	public record PortfolioFeedbackRequest(@Size(max = 6000) String body, UUID rubricId,
			@Size(max = 100) List<PortfolioRubricScoreRequest> scores) {

		@Override
		public String toString() {
			return "PortfolioFeedbackRequest[redacted]";
		}

	}

	@Schema(description = "A rubric line of a feedback, as it was when the teacher chose it (the rubric may change later)")
	public record PortfolioRubricScoreView(@NotNull UUID criterionId, @NotNull String criterionTitle, @NotNull UUID levelId,
			@NotNull String levelLabel, @NotNull BigDecimal weight, @NotNull BigDecimal points, @NotNull BigDecimal maxPoints,
			String comment) {
	}

	@Schema(description = "A formal feedback. The author is named (a reviewer); score and maxScore are the weighted rubric totals (null without a rubric). A retracted feedback has no text")
	public record PortfolioFeedbackView(@NotNull UUID id, String authorName, String body, UUID rubricId, String rubricTitle,
			BigDecimal score, BigDecimal maxScore, @NotNull List<PortfolioRubricScoreView> scores, @NotNull String status,
			boolean mine, boolean canEdit, boolean canRetract, @NotNull Instant createdAt, Instant editedAt) {
	}

	@Schema(description = "The learning objectives of an item (curriculum objective ids from the objective picker); an empty list removes every tag")
	public record PortfolioObjectivesRequest(@Size(max = 50) List<UUID> objectiveIds) {
	}

	/** A collection row (internal). */
	public record CollectionRow(UUID id, UUID portfolioId, UUID schoolId, UUID studentId, UUID classId, UUID subjectId,
			UUID createdBy, PortfolioCollectionType type, String title, String description, PortfolioStatus status,
			PortfolioVisibility visibility, Instant createdAt, Instant submittedAt, Instant reviewedAt) {
	}

	// --- internal ------------------------------------------------------------------------------

	/** An item row (internal). */
	public record ItemRow(UUID id, UUID portfolioId, UUID schoolId, UUID studentId, UUID classId, UUID subjectId, UUID createdBy,
			PortfolioItemType itemType, String title, String description, String reflection, String textContent,
			LocalDate workDate, PortfolioStatus status, PortfolioVisibility visibility, boolean featured,
			boolean showsOthers, Instant confirmedAt, UUID confirmedBy, Instant createdAt, Instant submittedAt,
			Instant reviewedAt, Instant archivedAt, boolean hidden, boolean held, PortfolioFeatureScope featuredScope) {

		public boolean hasConfirmation() {
			return this.confirmedAt != null;
		}

	}

}
