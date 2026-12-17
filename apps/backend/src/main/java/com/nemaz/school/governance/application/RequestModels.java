package com.nemaz.school.governance.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.RetainedReason;
import io.swagger.v3.oas.annotations.media.Schema;

/** The shapes of data-subject requests: internal states, what each reader sees, and the export archive. */
public final class RequestModels {

	private RequestModels() {
	}

	public enum RequestType {

		EXPORT, ERASURE

	}

	public enum ActingAs {

		SELF, GUARDIAN

	}

	/** The stored state. */
	public enum Status {

		AWAITING_APPROVAL, HELD, APPROVED, READY, COMPLETED, PARTIALLY_COMPLETED, REFUSED, CANCELLED, EXPIRED;

		boolean open() {
			return this == AWAITING_APPROVAL || this == HELD || this == APPROVED || this == READY;
		}

		/**
		 * What the requester and a school see: a hold is never named (it could tip somebody off), so HELD and waiting for
		 * approval are both IN_REVIEW.
		 */
		PublicStatus toPublic() {
			return switch (this) {
				case AWAITING_APPROVAL, HELD -> PublicStatus.IN_REVIEW;
				case APPROVED -> PublicStatus.IN_PROGRESS;
				case READY -> PublicStatus.READY;
				case COMPLETED, PARTIALLY_COMPLETED -> PublicStatus.COMPLETED;
				case REFUSED -> PublicStatus.REFUSED;
				case CANCELLED -> PublicStatus.CANCELLED;
				case EXPIRED -> PublicStatus.EXPIRED;
			};
		}

	}

	public enum PublicStatus {

		IN_REVIEW, IN_PROGRESS, READY, COMPLETED, REFUSED, CANCELLED, EXPIRED

	}

	public enum ReasonCode {

		SCHOOL_RECORD_REQUIRED, LEGAL_OBLIGATION, IDENTITY_NOT_CONFIRMED, OTHER

	}

	public enum Decision {

		PENDING, APPROVED, REFUSED

	}

	public enum ModuleOutcome {

		ERASED, PARTLY_RETAINED, RETAINED, NOTHING_HELD, NOT_SUPPORTED, FAILED

	}

	/** A request to file: an export or an erasure of one's own data, or of one's child's ({@code subjectUserId}). */
	public record CreateRequest(RequestType type, UUID subjectUserId) {
	}

	/** A decision of a school or of the platform. */
	@Schema(name = "DataRequestDecisionRequest")
	public record DecisionRequest(DecisionAction decision, ReasonCode reasonCode) {
	}

	public enum DecisionAction {

		APPROVE, REFUSE,
		/** Platform only: a HELD request goes on when no hold applies any more. */
		RESUME

	}

	/** What the person who filed the request sees. */
	@Schema(name = "DataRequest")
	public record MyRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RequestType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectUserId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ActingAs actingAs,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PublicStatus status, ReasonCode refusalCode,
			@Schema(description = "an export: until when it can be downloaded") Instant expiresAt,
			@Schema(description = "an export: downloads left") Integer downloadsLeft,
			@Schema(description = "parts of the platform that cannot export or erase yet (they are handled by hand)", requiredMode = Schema.RequiredMode.REQUIRED) List<String> notYetSupported,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt, Instant completedAt) {
	}

	/** What a school that must approve sees. */
	@Schema(name = "SchoolDataRequest")
	public record SchoolRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RequestType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectUserId,
			@Schema(description = "The subject's display name, only when the subject is a student or staff member (any status) of this school; absent otherwise. Never in audit rows, events or the platform view") String subjectName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestedBy,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ActingAs actingAs,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PublicStatus status,
			@Schema(description = "this school's decision", requiredMode = Schema.RequiredMode.REQUIRED) Decision decision,
			ReasonCode reasonCode, Instant decidedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
	}

	@Schema(name = "DataRequestApproval")
	public record Approval(@Schema(description = "absent: the platform decides") UUID schoolId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Decision decision, ReasonCode reasonCode, UUID decidedBy,
			Instant decidedAt) {
	}

	@Schema(name = "DataRequestOutcome")
	public record Outcome(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String module,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ModuleOutcome outcome,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RetainedReason> retainedReasons) {
	}

	/** What the platform's data-protection staff see. */
	@Schema(name = "PlatformDataRequest")
	public record PlatformRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RequestType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectUserId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestedBy,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ActingAs actingAs,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Status status, ReasonCode refusalCode,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Approval> approvals,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Outcome> outcomes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attempts,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int downloadCount, Instant expiresAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt, Instant completedAt) {
	}

	/** The machine-readable archive of a person's own data, assembled at download time and never stored. */
	@Schema(name = "DataExport")
	public record Archive(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectUserId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant generatedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ExportSection> sections,
			@Schema(description = "modules that cannot export yet", requiredMode = Schema.RequiredMode.REQUIRED) List<String> notYetIncluded) {
	}

}
