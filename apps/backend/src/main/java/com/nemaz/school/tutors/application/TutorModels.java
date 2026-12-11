package com.nemaz.school.tutors.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests, views and enumerations of the tutor API (M25). Names are unique across the OpenAPI document. Nothing here carries
 * a phone number, an e-mail address or an address, and a tutor's view never carries the reviewer's notes or identity.
 */
public final class TutorModels {

	private TutorModels() {
	}

	// --- enumerations ----------------------------------------------------------------------------

	/** The profile's verification state (the request statuses below are the steps of one review). */
	@Schema(name = "TutorVerificationStatus")
	public enum VerificationStatus {

		UNVERIFIED, PENDING_REVIEW, VERIFIED, SUSPENDED, REJECTED

	}

	/** The listing review: LISTED means approved for listing; being found also needs VERIFIED (and, from M27, a subscription). */
	@Schema(name = "TutorListingStatus")
	public enum ListingStatus {

		DRAFT, PENDING_REVIEW, LISTED, PAUSED, EXPIRED, SUSPENDED

	}

	@Schema(name = "TutorRequestStatus")
	public enum RequestStatus {

		DRAFT, PENDING_REVIEW, NEEDS_INFO, VERIFIED, REJECTED

	}

	/** NEW: the first review (or a new one after a rejection); CHANGE: a verified tutor changed a qualification or a document. */
	@Schema(name = "TutorRequestOrigin")
	public enum RequestOrigin {

		NEW, CHANGE

	}

	@Schema(name = "TutorDocumentStatus")
	public enum DocumentStatus {

		PENDING, ACCEPTED, REJECTED

	}

	@Schema(name = "TutorQualificationType")
	public enum QualificationType {

		DEGREE, DIPLOMA, CERTIFICATE, TEACHING_LICENSE, EXPERIENCE

	}

	@Schema(name = "TutorQualificationStatus")
	public enum QualificationStatus {

		PENDING, VERIFIED, REJECTED

	}

	/** Why a reviewer asked for more, rejected or declined: a code, never free text, is what the tutor sees. */
	@Schema(name = "TutorReasonCode")
	public enum ReasonCode {

		INCOMPLETE, UNREADABLE, MISMATCH, EXPIRED, NOT_ACCEPTED, NOT_ELIGIBLE, OTHER

	}

	@Schema(name = "TutorProficiency")
	public enum Proficiency {

		NATIVE, FLUENT, CONVERSATIONAL

	}

	@Schema(name = "TutorRequestDecision")
	public enum RequestDecision {

		VERIFY, NEEDS_INFO, REJECT

	}

	@Schema(name = "TutorItemDecision")
	public enum ItemDecision {

		ACCEPTED, REJECTED

	}

	@Schema(name = "TutorListingDecision")
	public enum ListingDecision {

		APPROVE, REJECT

	}

	// --- tutor: profile --------------------------------------------------------------------------

	@Schema(name = "TutorCapabilities", description = "What the caller's clients may offer. enabled=false means the directory is off for the caller's country: show nothing")
	public record Capabilities(boolean enabled, String countryCode, boolean hasProfile, boolean eligible) {
	}

	@Schema(name = "CreateTutorProfileRequest")
	public record CreateProfileRequest(@NotBlank(message = "validation.required") @Size(min = 2, max = 2, message = "validation.invalid") String countryCode,
			@NotNull(message = "validation.required") Boolean adultConfirmed, @Size(max = 120, message = "validation.tooLong") String headline,
			@Size(max = 2000, message = "validation.tooLong") String bio, @Min(0) @Max(70) Integer yearsExperience) {
	}

	@Schema(name = "UpdateTutorProfileRequest", description = "Changes the profile; absent fields stay. photoMediaId is an AVATAR upload of the tutor (clearPhoto removes it). countryCode only before a first submission")
	public record UpdateProfileRequest(@Size(min = 2, max = 2, message = "validation.invalid") String countryCode,
			@Size(max = 120, message = "validation.tooLong") String headline, @Size(max = 2000, message = "validation.tooLong") String bio,
			@Min(0) @Max(70) Integer yearsExperience, UUID photoMediaId, Boolean clearPhoto) {
	}

	@Schema(name = "TutorSubjectView", description = "A listed subject; the curriculum subject and level range are the tutor's optional link (M26)")
	public record SubjectView(UUID id, String subjectName, UUID curriculumSubjectId, UUID levelFromId, UUID levelToId) {
	}

	@Schema(name = "TutorSubjectsRequest", description = "The whole list of subjects (at most 20; names are unique ignoring case)")
	public record SubjectsRequest(@NotNull(message = "validation.required") @Size(max = 20, message = "validation.tooMany") List<@NotBlank(message = "validation.required") @Size(max = 80, message = "validation.tooLong") String> subjects) {
	}

	@Schema(name = "TutorLanguageView")
	public record LanguageView(String languageCode, Proficiency proficiency) {
	}

	@Schema(name = "TutorLanguageEntry")
	public record LanguageEntry(@NotBlank(message = "validation.required") @Size(max = 12, message = "validation.tooLong") String languageCode,
			@NotNull(message = "validation.required") Proficiency proficiency) {
	}

	@Schema(name = "TutorLanguagesRequest", description = "The whole list of languages (at most 10; a language once)")
	public record LanguagesRequest(@NotNull(message = "validation.required") @Size(max = 10, message = "validation.tooMany") List<@Valid LanguageEntry> languages) {
	}

	@Schema(name = "TutorQualificationRequest")
	public record QualificationRequest(@NotNull(message = "validation.required") QualificationType type,
			@NotBlank(message = "validation.required") @Size(max = 160, message = "validation.tooLong") String title,
			@Size(max = 160, message = "validation.tooLong") String institution, @Min(1900) @Max(2100) Integer yearAwarded,
			UUID documentMediaId) {
	}

	@Schema(name = "TutorQualificationUpdateRequest", description = "Changes a qualification; absent fields stay. clearDocument removes the document")
	public record QualificationUpdateRequest(QualificationType type, @Size(max = 160, message = "validation.tooLong") String title,
			@Size(max = 160, message = "validation.tooLong") String institution, @Min(1900) @Max(2100) Integer yearAwarded,
			UUID documentMediaId, Boolean clearDocument) {
	}

	@Schema(name = "TutorQualificationView", description = "A qualification of the tutor; status and reasonCode are the reviewer's decision (a code, never text)")
	public record QualificationView(UUID id, QualificationType type, String title, String institution, Integer yearAwarded, UUID documentMediaId,
			QualificationStatus status, String reasonCode) {
	}

	@Schema(name = "TutorProfileView", description = "The tutor's own profile. It never carries the reviewer's notes or identity, only reason codes")
	public record ProfileView(UUID tutorId, String countryCode, String headline, String bio, Integer yearsExperience, UUID photoMediaId,
			VerificationStatus verificationStatus, Instant verifiedAt, ListingStatus listingStatus, String listingReasonCode, Instant listedAt,
			int contentRev, List<SubjectView> subjects, List<LanguageView> languages, List<QualificationView> qualifications,
			boolean returnedToReview, TutorDirectoryModels.SettingsView settings, List<TutorDirectoryModels.LocationView> locations,
			List<TutorDirectoryModels.AvailabilityView> availability) {
	}

	// --- tutor: verification ---------------------------------------------------------------------

	@Schema(name = "TutorVerificationDocumentView")
	public record DocumentView(UUID mediaId, DocumentStatus status, String reasonCode) {
	}

	@Schema(name = "TutorRequirementView", description = "One thing the country asks for, with the tutor's document for it")
	public record RequirementView(String code, String name, boolean mandatory, boolean requiresDocument, DocumentView document) {
	}

	@Schema(name = "TutorVerificationView", description = "The tutor's verification: the country's requirements, the open or last request and what is left to do")
	public record VerificationView(VerificationStatus profileStatus, UUID requestId, RequestStatus requestStatus, RequestOrigin origin, Instant submittedAt,
			Instant reviewedAt, String reasonCode, List<RequirementView> requirements, boolean canEditDocuments, boolean canSubmit) {
	}

	@Schema(name = "AttachTutorDocumentRequest")
	public record AttachDocumentRequest(@NotNull(message = "validation.required") UUID mediaId) {
	}

	// --- reviewers -------------------------------------------------------------------------------

	@Schema(name = "TutorReviewQueueItem")
	public record QueueItem(UUID requestId, UUID tutorId, String displayName, String countryCode, RequestStatus status, RequestOrigin origin,
			Instant submittedAt, int documentCount) {
	}

	@Schema(name = "TutorReviewDocumentView")
	public record ReviewDocument(String requirementCode, String requirementName, boolean mandatory, UUID mediaId, String mimeType, DocumentStatus status,
			String reasonCode) {
	}

	@Schema(name = "TutorReviewQualificationView")
	public record ReviewQualification(UUID id, QualificationType type, String title, String institution, Integer yearAwarded, UUID documentMediaId,
			String documentMimeType, QualificationStatus status, String reasonCode) {
	}

	@Schema(name = "TutorReviewDetail", description = "A submitted verification request as a reviewer sees it. Every read is audited and rate limited")
	public record ReviewDetail(UUID requestId, UUID tutorId, String displayName, String maskedPhone, String countryCode, RequestStatus status,
			RequestOrigin origin, Instant submittedAt, Instant reviewedAt, String reasonCode, String reviewerNotes, VerificationStatus profileStatus,
			ListingStatus listingStatus, String headline, List<ReviewDocument> documents, List<ReviewQualification> qualifications) {
	}

	@Schema(name = "TutorItemDecisionRequest", description = "Accept or reject one document or qualification; a rejection needs a reason code")
	public record ItemDecisionRequest(@NotNull(message = "validation.required") ItemDecision decision, ReasonCode reasonCode) {
	}

	@Schema(name = "TutorRequestDecisionRequest", description = "Decide a request. VERIFY needs every mandatory document accepted; NEEDS_INFO and REJECT need a reason code. The note (at most 500 characters) is internal: the tutor never sees it")
	public record RequestDecisionRequest(@NotNull(message = "validation.required") RequestDecision decision, ReasonCode reasonCode,
			@Size(max = 500, message = "validation.tooLong") String note) {
	}

	@Schema(name = "TutorListingReviewItem", description = """
			A listing waiting for review: the text and photo the tutor wants shown, and the revision the decision must name. serviceTexts are \
			the descriptions and travel descriptions of all the tutor's services, paused ones included (M44), read by families like the bio. \
			otherContent is what other parts of the listing wait for (M47: the title, description and image of each group class submitted for review)""")
	public record ListingReviewItem(UUID tutorId, String displayName, String countryCode, String headline, String bio, Integer yearsExperience,
			UUID photoMediaId, List<String> subjects, List<String> neighbourhoods, List<String> serviceTexts, Instant submittedAt, int contentRev,
			VerificationStatus verificationStatus, List<ReviewContentItem> otherContent) {
	}

	@Schema(name = "TutorListingReviewContent", description = """
			Reviewed content of the listing beyond the profile: its kind (GROUP_CLASS), id, title, longer words and picture (a media id the \
			reviewer may read)""")
	public record ReviewContentItem(String kind, UUID id, String title, String text, UUID mediaId) {
	}

	@Schema(name = "TutorListingDecisionRequest", description = "Approve or reject the listing text and photo of one revision (409 tutor.listing_changed when the tutor changed it meanwhile); a rejection needs a reason code")
	public record ListingDecisionRequest(@NotNull(message = "validation.required") ListingDecision decision, ReasonCode reasonCode,
			@NotNull(message = "validation.required") Integer contentRev) {
	}

	@Schema(name = "TutorSuspendRequest")
	public record SuspendRequest(@NotNull(message = "validation.required") ReasonCode reasonCode) {
	}

	// --- what a country asks of a tutor (platform configuration) -------------------------------------

	@Schema(name = "TutorRequirementPolicyView", description = """
			One verification requirement of a country as the platform configures it. requiredForMinors: a tutor teaches children (online or at \
			home) only when every such requirement is accepted""")
	public record RequirementPolicyView(String code, String name, boolean mandatory, boolean requiresDocument, int sortOrder, boolean requiredForMinors) {
	}

	@Schema(name = "TutorRequirementPolicyUpdate", description = "Change whether a requirement is mandatory, where it is listed and whether it is required before teaching children; a value left out stays")
	public record RequirementPolicyUpdate(Boolean mandatory,
			@Min(value = 0, message = "validation.invalid") @Max(value = 32767, message = "validation.invalid") Integer sortOrder,
			Boolean requiredForMinors) {
	}

}
