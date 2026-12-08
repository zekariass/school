package com.nemaz.school.fees.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.fees.application.FeePaymentModels.CreditKind;
import com.nemaz.school.fees.application.FeePaymentModels.DecisionMode;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The vocabulary and the request and view records of a student's credit in use (owner decision D47): a credit <b>applied</b> to a
 * later invoice of the same student, and a credit <b>returned</b> to the family outside the system (mobile money, a bank, a cheque,
 * cash) and recorded. Both need a second person. Money is integer minor units of {@code currencyCode}; reasons are codes. Staff views
 * name the staff who acted; guardian views never do, and carry no reference.
 */
public final class FeeCreditModels {

	private FeeCreditModels() {
	}

	// --- vocabulary -----------------------------------------------------------------------------------

	public enum CreditApplicationStatus {

		/** Requested; waits for a second person. Nothing is allocated yet. */
		PENDING,
		/** Approved: the credit paid the invoice (allocations and a negative APPLIED credit row). */
		APPLIED,
		/** Refused by a second person: no money moved. */
		REJECTED,
		/** An applied credit taken back by a second person: negative allocations and the credit restored by a REVERSAL. */
		VOIDED

	}

	public enum CreditReturnStatus {

		/** Recorded by the bursar; waits for a second person. The credit is not reduced yet. */
		PENDING,
		/** Verified: the credit is reduced by a negative RETURNED row. */
		VERIFIED,
		/** Refused by a second person: the credit was not touched. */
		REJECTED,
		/** A verified return taken back (the transfer failed, an error): the credit restored by a REVERSAL. */
		VOIDED

	}

	/** How the money went back to the family, outside the system. */
	public enum CreditReturnMethod {

		MOBILE_MONEY, BANK_TRANSFER, CHEQUE, CASH

	}

	/** Why a pending application or return was refused (a code only). */
	public enum CreditRejectionReason {

		WRONG_AMOUNT, WRONG_STUDENT, WRONG_INVOICE, NOT_RETURNED, DUPLICATE, OTHER

	}

	/** Why an applied credit or a verified return was voided (a code only). */
	public enum CreditVoidReason {

		ERROR, DUPLICATE, WRONG_STUDENT, WRONG_INVOICE, TRANSFER_FAILED, OTHER

	}

	// --- requests -------------------------------------------------------------------------------------

	/**
	 * Use part of a student's credit to pay one of the student's open invoices (same school and currency). The amount is at most
	 * what the credit still has free and what is still open on the invoice; nothing moves until a second person approves.
	 */
	@Schema(name = "FeeCreditApplicationRequest", description = "Asks to pay an open invoice of the student from the student's credit; a second person approves it before money moves")
	public record CreditApplicationRequest(@NotNull UUID studentId, @NotNull UUID invoiceId, @NotNull Long amountMinor) {

		@Override
		public String toString() {
			return "CreditApplicationRequest[" + this.studentId + " " + this.invoiceId + "]";
		}

	}

	/**
	 * Money of the credit handed back to the family outside the system, recorded by the bursar. The currency is the school's (never
	 * sent). A reference (the transfer, mobile-money or cheque number) is required unless the method is CASH.
	 */
	@Schema(name = "FeeCreditReturnRequest", description = "Records money of a student's credit returned to the family outside the system; a second person verifies it before the credit is reduced")
	public record CreditReturnRequest(@NotNull UUID studentId, @NotNull CreditReturnMethod method, @NotNull Long amountMinor,
			@NotNull LocalDate returnedOn,
			@Schema(description = "The transfer, mobile-money or cheque number (at most 60 characters; required unless CASH)") @Size(max = 60) String reference) {

		@Override
		public String toString() {
			return "CreditReturnRequest[" + this.studentId + " " + this.method + "]";
		}

	}

	@Schema(name = "FeeCreditRejectRequest", description = "Refuses a pending credit application or return with a reason code")
	public record CreditRejectRequest(@NotNull CreditRejectionReason reasonCode) {
	}

	@Schema(name = "FeeCreditVoidRequest", description = "Voids an applied credit or a verified return with a reason code")
	public record CreditVoidRequest(@NotNull CreditVoidReason reasonCode) {
	}

	// --- staff views ----------------------------------------------------------------------------------

	@Schema(name = "FeeCreditApplicationView", description = "A credit application as the school's finance staff see it. singlePerson flags a decision the requester made alone in single-person mode")
	public record CreditApplicationView(@NotNull UUID id, @NotNull UUID studentId, @NotNull String studentName, @NotNull UUID invoiceId,
			@NotNull String invoiceNumber, @NotNull long amountMinor, @NotNull String currencyCode, @NotNull CreditApplicationStatus status,
			@NotNull UUID requestedBy, @NotNull String requestedByName, @NotNull Instant requestedAt, UUID approvedBy, Instant approvedAt,
			DecisionMode approvalMode, UUID rejectedBy, Instant rejectedAt, CreditRejectionReason rejectionCode, DecisionMode rejectionMode,
			UUID voidedBy, Instant voidedAt, CreditVoidReason voidReasonCode, DecisionMode voidMode, @NotNull boolean singlePerson, String approvedByName, String rejectedByName, String voidedByName) {

		@Override
		public String toString() {
			return "CreditApplicationView[" + this.id + " " + this.status + "]";
		}

	}

	@Schema(name = "FeeCreditReturnView", description = "A credit return as the school's finance staff see it. singlePerson flags a decision the recorder made alone in single-person mode")
	public record CreditReturnView(@NotNull UUID id, @NotNull UUID studentId, @NotNull String studentName, @NotNull CreditReturnMethod method,
			@NotNull long amountMinor, @NotNull String currencyCode, @NotNull LocalDate returnedOn, String reference,
			@NotNull CreditReturnStatus status, @NotNull UUID recordedBy, @NotNull String recordedByName, @NotNull Instant recordedAt,
			UUID verifiedBy, Instant verifiedAt, DecisionMode verificationMode, UUID rejectedBy, Instant rejectedAt,
			CreditRejectionReason rejectionCode, DecisionMode rejectionMode, UUID voidedBy, Instant voidedAt, CreditVoidReason voidReasonCode,
			DecisionMode voidMode, @NotNull boolean singlePerson, String verifiedByName, String rejectedByName, String voidedByName) {

		@Override
		public String toString() {
			return "CreditReturnView[" + this.id + " " + this.status + "]";
		}

	}

	@Schema(name = "FeeCreditPendingCount", description = "How many credit uses and returns wait for a second person")
	public record CreditPendingCount(@NotNull int applications, @NotNull int returns) {
	}

	// --- guardian views -------------------------------------------------------------------------------

	@Schema(name = "GuardianFeeCreditEntry", description = "One movement of the child's credit (no staff, no reference, no reason): invoiceId and invoiceNumber for a use, returnMethod and returnedOn for a return, reversesId for a reversal")
	public record GuardianCreditEntry(@NotNull UUID id, @NotNull CreditKind kind, @NotNull long amountMinor, @NotNull Instant createdAt,
			UUID invoiceId, String invoiceNumber, CreditReturnMethod returnMethod, LocalDate returnedOn, UUID reversesId) {
	}

	@Schema(name = "GuardianFeeCreditView", description = "The credit a child of the caller holds at one school in one currency, with its latest movements (at most 100)")
	public record GuardianCreditView(@NotNull UUID studentId, @NotNull String studentName, @NotNull UUID schoolId, @NotNull String schoolName,
			@NotNull String currencyCode, @NotNull long balanceMinor, @NotNull List<GuardianCreditEntry> entries) {

		@Override
		public String toString() {
			return "GuardianCreditView[" + this.studentId + " " + this.schoolId + "]";
		}

	}

}
