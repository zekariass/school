package com.nemaz.school.fees.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The vocabulary and the request and view records of the payment side of fees (M31b): manual payments (cash, cheques, deposit
 * slips), receipts and credits. Money is integer minor units of {@code currencyCode}. Reasons are codes, never free text. No view
 * carries a payer's name, and a receipt only ever names the one student it is for.
 */
public final class FeePaymentModels {

	private FeePaymentModels() {
	}

	// --- vocabulary -----------------------------------------------------------------------------------

	/** How money reached the school outside the app. */
	public enum ManualPaymentMethod {

		CASH, CHEQUE, BANK_DEPOSIT_SLIP

	}

	public enum ManualPaymentStatus {

		/** Recorded; waits for a second person. Nothing is allocated and no receipt exists. */
		PENDING,
		/** Verified by a second person (or by the recorder in single-person mode): allocated and receipted. */
		VERIFIED,
		/** Refused by a second person: no money moved. */
		REJECTED,
		/** A verified payment taken back by a second person: its allocations are reversed and its receipt is void. */
		VOIDED

	}

	/** Why a pending payment was refused (a code only). */
	public enum RejectionReason {

		NOT_RECEIVED, WRONG_AMOUNT, WRONG_STUDENT, DUPLICATE, OTHER

	}

	/** Why a verified payment was voided (a code only). */
	public enum VoidReason {

		ERROR, DUPLICATE, WRONG_STUDENT, BOUNCED, RETURNED, OTHER

	}

	/** How a two-person rule was met: by another person, or by the recorder in the school's single-person mode (flagged). */
	public enum DecisionMode {

		SECOND_PERSON, SINGLE_PERSON

	}

	/**
	 * How a verified manual payment came to count: as {@link DecisionMode}, or CASH_SESSION: cash below the school's threshold
	 * accepted at once into the cashier's open session, to be covered by that session's sign-off.
	 */
	public enum VerificationMode {

		SECOND_PERSON, SINGLE_PERSON, CASH_SESSION

	}

	/** How the money of a receipt arrived. */
	public enum ReceiptMethod {

		ONLINE, CASH, CHEQUE, BANK_DEPOSIT_SLIP

	}

	public enum ReceiptStatus {

		ISSUED, VOIDED

	}

	/** A line of a receipt: an amount paid on one of the student's invoices (or instalments), or the credit kept for the student. */
	public enum ReceiptLineType {

		INVOICE, CREDIT

	}

	/**
	 * A movement of a student's credit: an OVERPAYMENT kept (adds), a credit APPLIED to a later invoice or RETURNED to the family
	 * outside the system (both take away, D47), or the REVERSAL of one of them (a void; the opposite amount).
	 */
	public enum CreditKind {

		OVERPAYMENT, REVERSAL, APPLIED, RETURNED

	}

	// --- manual payments ------------------------------------------------------------------------------

	/**
	 * Cash, a cheque or a deposit slip a bursar received. The currency is the school's (never sent); the amount is what was handed
	 * over. Above what the student owes (the named invoice, or all open invoices) it is refused unless {@code allowCredit} keeps the
	 * rest as a credit. Nothing is allocated until a second person verifies it.
	 */
	@Schema(name = "FeeManualPaymentRequest", description = "Records money received outside the app; a second person verifies it before it counts")
	public record ManualPaymentRequest(@NotNull UUID studentId,
			@Schema(description = "The invoice it pays; omitted: the student's oldest open invoices first") UUID invoiceId,
			@NotNull ManualPaymentMethod method, @NotNull Long amountMinor, @NotNull LocalDate receivedOn,
			@Schema(description = "The cheque or slip number (at most 60 characters)") @Size(max = 60) String reference,
			@Schema(description = "Keep what is above the open amount as a credit on the student's account") Boolean allowCredit) {

		@Override
		public String toString() {
			return "ManualPaymentRequest[" + this.studentId + " " + this.method + "]";
		}

	}

	@Schema(name = "FeeManualPaymentRejectRequest", description = "Refuses a pending manual payment with a reason code")
	public record RejectRequest(@NotNull RejectionReason reasonCode) {
	}

	@Schema(name = "FeeManualPaymentVoidRequest", description = "Voids a verified manual payment and its receipt with a reason code")
	public record VoidRequest(@NotNull VoidReason reasonCode) {
	}

	@Schema(name = "FeeManualPaymentView", description = "A manual payment as the school's finance staff see it. singlePerson flags a decision the recorder made alone in single-person mode; verificationMode CASH_SESSION is cash accepted at once into the cashier's session")
	public record ManualPaymentView(@NotNull UUID id, @NotNull UUID studentId, @NotNull String studentName, UUID invoiceId,
			String invoiceNumber, @NotNull ManualPaymentMethod method, @NotNull long amountMinor, @NotNull String currencyCode,
			@NotNull LocalDate receivedOn, String reference, @NotNull boolean allowCredit, @NotNull ManualPaymentStatus status,
			@NotNull UUID recordedBy, @NotNull String recordedByName, @NotNull Instant recordedAt, UUID verifiedBy,
			@Schema(description = "Display name of the member of staff who verified it (like recordedByName; staff only)") String verifiedByName,
			Instant verifiedAt, VerificationMode verificationMode, UUID rejectedBy,
			@Schema(description = "Display name of the member of staff who rejected it") String rejectedByName, Instant rejectedAt,
			RejectionReason rejectionCode, UUID voidedBy,
			@Schema(description = "Display name of the member of staff who voided it") String voidedByName, Instant voidedAt,
			VoidReason voidReasonCode, DecisionMode voidMode, UUID receiptId,
			@NotNull boolean singlePerson, @Schema(description = "The cash session this cash belongs to") UUID cashSessionId) {

		@Override
		public String toString() {
			return "ManualPaymentView[" + this.id + " " + this.status + "]";
		}

	}

	// --- receipts -------------------------------------------------------------------------------------

	@Schema(name = "FeeReceiptLine", description = "What a receipt paid: an amount on one of the student's invoices (and instalment), or the credit kept")
	public record ReceiptLine(@NotNull ReceiptLineType type, UUID invoiceId, String invoiceNumber, Integer installmentNo,
			@NotNull long amountMinor) {
	}

	@Schema(name = "FeeReceiptView", description = "A receipt as the school's finance staff see it (immutable; a void changes only its status)")
	public record ReceiptView(@NotNull UUID id, @NotNull String number, @NotNull UUID studentId, @NotNull String studentName,
			@NotNull ReceiptMethod method, @NotNull long amountMinor, @NotNull String currencyCode, @NotNull long allocatedMinor,
			@NotNull long creditMinor, @NotNull List<ReceiptLine> lines, @NotNull ReceiptStatus status, @NotNull Instant issuedAt,
			UUID issuedBy, UUID paymentId, UUID manualPaymentId, Instant voidedAt, UUID voidedBy, VoidReason voidReasonCode,
			@NotNull String contentSha256) {

		@Override
		public String toString() {
			return "ReceiptView[" + this.id + " " + this.status + "]";
		}

	}

	@Schema(name = "GuardianReceiptView", description = "A receipt of the guardian's child (no staff, no payer, no void reason)")
	public record GuardianReceiptView(@NotNull UUID id, @NotNull String number, @NotNull UUID schoolId, @NotNull String schoolName,
			@NotNull UUID studentId, @NotNull String studentName, @NotNull ReceiptMethod method, @NotNull long amountMinor,
			@NotNull String currencyCode, @NotNull long allocatedMinor, @NotNull long creditMinor,
			@NotNull List<ReceiptLine> lines, @NotNull ReceiptStatus status, @NotNull Instant issuedAt, Instant voidedAt) {

		@Override
		public String toString() {
			return "GuardianReceiptView[" + this.id + " " + this.status + "]";
		}

	}

	// --- credits --------------------------------------------------------------------------------------

	@Schema(name = "FeeCreditBalance", description = "The credit a student holds at the school in one currency. pendingMinor is held by applications and returns that wait for a second person; availableMinor is what a new one may still use")
	public record CreditBalance(@NotNull String currencyCode, @NotNull long balanceMinor, Long pendingMinor, Long availableMinor) {
	}

	@Schema(name = "FeeCreditEntry", description = "One movement of a student's credit: an overpayment kept, a use on a later invoice, a return to the family, or the reversal of one of them. Exactly one of paymentId, manualPaymentId, creditApplicationId and creditReturnId is set")
	public record CreditEntry(@NotNull UUID id, @NotNull CreditKind kind, @NotNull long amountMinor, @NotNull String currencyCode,
			UUID paymentId, UUID manualPaymentId, @NotNull Instant createdAt, UUID creditApplicationId, UUID creditReturnId,
			UUID reversesId, UUID invoiceId, String invoiceNumber) {
	}

	@Schema(name = "FeeCreditView", description = "A student's credit at the school: balances per currency and the latest movements (at most 100)")
	public record CreditView(@NotNull UUID studentId, @NotNull List<CreditBalance> balances, @NotNull List<CreditEntry> entries) {
	}

}
