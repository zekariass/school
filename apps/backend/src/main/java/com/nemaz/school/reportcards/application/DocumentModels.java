package com.nemaz.school.reportcards.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response shapes of the report-card endpoints. None carries a mark, a rank or a comment. */
public final class DocumentModels {

	private DocumentModels() {
	}

	@Schema(name = "SchoolDocumentType")
	public enum DocumentType {

		REPORT_CARD, TRANSCRIPT

	}

	@Schema(name = "SchoolDocumentStatus")
	public enum DocumentStatus {

		PENDING_SIGNATURE, ISSUED, SUPERSEDED, REVOKED, CANCELLED

	}

	@Schema(name = "TranscriptPurpose")
	public enum TranscriptPurpose {

		TRANSFER, STUDENT_COPY, SCHOLARSHIP, OTHER

	}

	@Schema(name = "SchoolDocumentRevocationReason")
	public enum RevocationReason {

		CORRECTION, ISSUED_IN_ERROR, FRAUD, OTHER

	}

	@Schema(name = "TranscriptRequestStatus")
	public enum RequestStatus {

		OPEN, FULFILLED, DECLINED

	}

	@Schema(name = "TranscriptDeclineReason")
	public enum DeclineReason {

		NO_PUBLISHED_RESULTS, DUPLICATE, CONTACT_SCHOOL, OTHER

	}

	@Schema(name = "ReportCardOutcome")
	public enum IssueOutcome {

		/** Issued: the PDF exists. */
		ISSUED,
		/** Prepared; waits for the second person. */
		AWAITING_SIGNATURE,
		/** An issued card exists already (send {@code replace} to correct it). */
		ALREADY_ISSUED,
		/** A card waits for its signature already. */
		ALREADY_PENDING,
		/** The student has no published result for the class and period. */
		NO_PUBLISHED_RESULT,
		/** A text of this student's card holds a character the printed font cannot show. */
		UNPRINTABLE_TEXT

	}

	@Schema(name = "ReportCardIssueRequest")
	public record ClassIssueRequest(@NotNull UUID academicPeriodId, @Size(max = 200) List<@NotNull UUID> studentIds, UUID templateId,
			@Size(max = 8) String language,
			@Schema(description = "Correct cards already issued: the new card supersedes the old one") Boolean replace) {
	}

	@Schema(name = "ReportCardIssueItem")
	public record ClassIssueItem(@NotNull UUID studentId, @NotNull IssueOutcome outcome, UUID documentId) {
	}

	@Schema(name = "ReportCardIssueResult")
	public record ClassIssueResult(@NotNull List<ClassIssueItem> items) {
	}

	@Schema(name = "TranscriptPrepareRequest")
	public record TranscriptRequestBody(@NotNull TranscriptPurpose purpose,
			@Schema(description = "The academic years to include; absent = every year with published results") @Size(max = 12) List<@NotNull UUID> academicYearIds,
			UUID templateId, @Size(max = 8) String language,
			@Schema(description = "An issued transcript of the same student that the new one supersedes") UUID replacesDocumentId,
			@Schema(description = "A family's open transcript request this transcript answers") UUID requestId) {
	}

	@Schema(name = "SchoolDocumentRevokeRequest")
	public record RevokeRequest(@NotNull RevocationReason reasonCode) {
	}

	@Schema(name = "SchoolDocumentCan", description = "What the caller may do with this document now. The action still decides: signing also refuses when the results changed")
	public record DocumentCan(@Schema(description = "Open the issued PDF (mediaId)") boolean open, boolean preview, boolean sign,
			boolean cancel, @Schema(description = "Issue the report card again, or replace the transcript") boolean replace, boolean revoke,
			boolean printData) {
	}

	@Schema(name = "SchoolDocument")
	public record DocumentView(@NotNull UUID id, @NotNull DocumentType documentType, @NotNull DocumentStatus status, String serialNo,
			TranscriptPurpose purpose, @NotNull UUID studentId, String studentName, UUID classId, String className, UUID academicPeriodId,
			String periodName, @NotNull String language, @NotNull Instant preparedAt,
			@Schema(description = "True when the caller prepared it, so they cannot sign it") boolean preparedByMe, Instant issuedAt,
			LocalDate issuedOn, @Schema(description = "The PDF (GET /media/{id}/url); only while ISSUED") UUID mediaId, UUID replacesId,
			Instant endedAt, @NotNull DocumentCan can) {

		@Override
		public String toString() {
			return "SchoolDocument[id=" + this.id + "]";
		}

	}

	@Schema(name = "MySchoolDocument")
	public record MyDocumentView(@NotNull UUID id, @NotNull DocumentType documentType, String serialNo, TranscriptPurpose purpose,
			String className, String periodName, @NotNull LocalDate issuedOn, @NotNull UUID mediaId) {

		@Override
		public String toString() {
			return "MySchoolDocument[id=" + this.id + "]";
		}

	}

	@Schema(name = "TranscriptRequestCreate")
	public record TranscriptRequestCreate(@Schema(description = "The child (guardians); absent for a student asking for themself") UUID studentId,
			@NotNull TranscriptPurpose purpose) {
	}

	@Schema(name = "TranscriptRequestDecline")
	public record TranscriptRequestDecline(@NotNull DeclineReason reasonCode) {
	}

	@Schema(name = "TranscriptRequestItem")
	public record TranscriptRequestView(@NotNull UUID id, @NotNull UUID studentId, String studentName, @NotNull TranscriptPurpose purpose,
			@NotNull RequestStatus status, @NotNull Instant requestedAt, Instant decidedAt, UUID documentId, DeclineReason declineReason) {

		@Override
		public String toString() {
			return "TranscriptRequest[id=" + this.id + "]";
		}

	}

	@Schema(name = "FamilyDocumentStudent", description = "A student whose documents the caller reads, at a school with report cards on")
	public record FamilyStudent(@NotNull UUID schoolId, @NotNull UUID studentId,
			@Schema(description = "False while a transcript request is open") boolean canRequestTranscript) {
	}

	@Schema(name = "FamilyDocumentCapabilities")
	public record FamilyCapabilities(@NotNull List<FamilyStudent> students) {
	}

	@Schema(name = "SchoolDocumentTemplate")
	public record TemplateView(@NotNull UUID id, @NotNull String code, @NotNull DocumentType documentType, @NotNull String name, int version,
			boolean showsRank, @Schema(description = "Used when a request names no template") boolean defaultTemplate) {
	}

	@Schema(name = "ReportCardCapabilities")
	public record Capabilities(boolean enabled, boolean canIssue, boolean canSign, boolean canRead, boolean secondSignatureRequired,
			@Schema(description = "False while the server has no verification key or address configured: nothing can be issued") boolean readyToIssue,
			@NotNull List<String> languages) {
	}

	@Schema(name = "DocumentVerificationStatus")
	public enum VerificationStatus {

		VALID, SUPERSEDED, REVOKED,
		/** A fee receipt the school cancelled: it is no proof of payment. */
		VOIDED, UNKNOWN

	}

	/** What kind of printed paper the public check recognised. */
	@Schema(name = "VerifiedDocumentType")
	public enum VerifiedType {

		REPORT_CARD, TRANSCRIPT, RECEIPT

	}

	@Schema(name = "DocumentVerificationRequest")
	public record VerificationRequest(@Schema(description = "The token of the document's QR code") String token) {

		@Override
		public String toString() {
			return "DocumentVerificationRequest[redacted]";
		}

	}

	/**
	 * Everything the public verification answers: nothing about the student. The number and the amount are sent for a fee receipt
	 * only (what the holder of the paper compares it with).
	 */
	@Schema(name = "DocumentVerification")
	public record Verification(@NotNull VerificationStatus status, VerifiedType documentType, String schoolName, LocalDate issuedOn,
			@Schema(description = "A fee receipt's number") String receiptNumber,
			@Schema(description = "A fee receipt's amount in minor units of currencyCode") Long amountMinor,
			@Schema(description = "A fee receipt's currency") String currencyCode) {
	}

}
