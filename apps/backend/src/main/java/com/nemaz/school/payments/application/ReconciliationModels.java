package com.nemaz.school.payments.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and answer shapes of platform finance's reconciliation (M29). Ids, codes, amounts and references; never a payer or a name. */
public final class ReconciliationModels {

	private ReconciliationModels() {
	}

	/** What disagrees between our payment and the provider. */
	@Schema(name = "PaymentDiscrepancyKind", description = """
			MISSED_SUCCESS: the provider confirmed a success we had not recorded (applied through the verified path); AMOUNT_MISMATCH, \
			CURRENCY_MISMATCH, REFERENCE_MISMATCH: the provider reports another amount, currency or payment; STATUS_MISMATCH: the provider \
			reports another status (for example FAILED for a payment we hold as SUCCEEDED); UNKNOWN_AT_PROVIDER: the provider does not know \
			a payment we hold as SUCCEEDED""")
	public enum DiscrepancyKind {

		MISSED_SUCCESS, AMOUNT_MISMATCH, CURRENCY_MISMATCH, REFERENCE_MISMATCH, STATUS_MISMATCH, UNKNOWN_AT_PROVIDER

	}

	@Schema(name = "PaymentDiscrepancyStatus")
	public enum DiscrepancyStatus {

		OPEN, RESOLVED, IGNORED

	}

	/** Why a person closes a discrepancy as resolved. REVERSAL_RECORDED and AUTO_APPLIED are set by the system only. */
	@Schema(name = "PaymentDiscrepancyResolution", description = """
			PROVIDER_CORRECTED: the provider corrected its own record; RETURNED_TO_PAYER: the money of a mismatched payment was returned \
			outside the system (ends the payment so it can be paid again; needs the return's reference); RECORDED_ELSEWHERE: settled by \
			another record; OTHER""")
	public enum ResolveCode {

		PROVIDER_CORRECTED, RETURNED_TO_PAYER, RECORDED_ELSEWHERE, OTHER

	}

	@Schema(name = "PaymentDiscrepancyIgnoreReason")
	public enum IgnoreCode {

		TEST_TRANSACTION, KNOWN_PROVIDER_ISSUE, DUPLICATE, OTHER

	}

	@Schema(name = "PaymentReversalReason", description = """
			REFUND_OUTSIDE: finance returned the money outside the system; CHARGEBACK: the payer's bank or wallet took it back; \
			PROVIDER_REVERSED: the provider reversed it; OTHER""")
	public enum ReversalReason {

		REFUND_OUTSIDE, CHARGEBACK, PROVIDER_REVERSED, OTHER

	}

	@Schema(name = "PaymentReconciliationRunTrigger")
	public enum RunTrigger {

		SCHEDULED, MANUAL

	}

	@Schema(name = "PaymentReconciliationRunStatus")
	public enum RunStatus {

		REQUESTED, RUNNING, COMPLETED, FAILED

	}

	@Schema(name = "PaymentDiscrepancy", description = "A difference between our payment and the provider's own answer")
	public record DiscrepancyView(@NotNull UUID id, @NotNull UUID paymentId, @NotNull String providerCode, UUID schoolId,
			@NotNull DiscrepancyKind kind, @Schema(description = "STATUS_QUERY or SETTLEMENT_REPORT") @NotNull String source,
			@Schema(description = "Our payment status when it was found") @NotNull String ourStatus, @NotNull String ourVerification,
			long ourAmountMinor, @NotNull String ourCurrencyCode,
			@Schema(description = "PENDING, SUCCEEDED, FAILED, CANCELLED or NOT_FOUND; null when the provider reported none") String providerStatus,
			Long providerAmountMinor, String providerCurrencyCode, UUID runId, @NotNull Instant detectedAt, @NotNull Instant lastSeenAt,
			int seenCount, @NotNull DiscrepancyStatus status,
			@Schema(description = "A resolution or ignore code; AUTO_APPLIED and REVERSAL_RECORDED are the system's") String resolutionCode,
			String resolutionReference, @Schema(description = "Who decided; null for AUTO_APPLIED") UUID resolvedBy, Instant resolvedAt) {
	}

	@Schema(name = "ReconciledPayment", description = "A payment as platform finance sees it: ids, codes, amounts and references; no payer")
	public record PaymentSummary(@NotNull UUID id, @NotNull String payableType, @NotNull UUID payableId, UUID schoolId,
			@NotNull String countryCode, @NotNull String providerCode,
			@Schema(description = "INITIATED, PENDING, SUCCEEDED, FAILED, CANCELLED or REVERSED") @NotNull String status,
			@Schema(description = "PENDING, VERIFIED or MISMATCH") @NotNull String verificationStatus, long amountMinor,
			@NotNull String currencyCode, @NotNull String merchantReference, String providerReference, String failureReason,
			@NotNull Instant initiatedAt, Instant completedAt, Instant reconciledAt, ReversalView reversal) {
	}

	@Schema(name = "PaymentReversal", description = "Finance's record that a payment was reversed (always the whole payment)")
	public record ReversalView(@NotNull UUID id, @NotNull UUID paymentId, @NotNull ReversalReason reasonCode, @NotNull String providerReference,
			long amountMinor, @NotNull String currencyCode, UUID discrepancyId, @NotNull UUID reversedBy, @NotNull Instant reversedAt) {
	}

	@Schema(name = "PaymentDiscrepancyDetail")
	public record DiscrepancyDetail(@NotNull DiscrepancyView discrepancy, @NotNull PaymentSummary payment,
			@Schema(description = "Every discrepancy of the same payment, newest first (this one included)") @NotNull List<DiscrepancyView> history) {
	}

	@Schema(name = "PaymentReversalPreview", description = """
			What marking the payment reversed would do now. effects are codes per owner (FEE_ALLOCATIONS_REVERSED, FEE_RECEIPT_VOIDED, \
			FEE_INVOICE_REOPENED, FEE_CREDIT_REVERSED, BILLING_INVOICE_VOIDED, BILLING_PERIOD_TAKEN_BACK, BILLING_SURPLUS_ONLY, \
			TUTORING_ALREADY_REFUNDED, SCHOOL_SETTLEMENT_REVERSED); refusalCode is the error code when it may not happen""")
	public record ReversalPreview(@NotNull PaymentSummary payment, boolean allowed, String refusalCode,
			@Schema(description = "The refusal in the caller's language (the same sentence the reversal would answer)") String refusalMessage,
			@NotNull List<String> effects) {
	}

	@Schema(name = "ReversePaymentRequest")
	public record ReverseRequest(@NotNull ReversalReason reasonCode,
			@Schema(description = "The provider's or the bank's reference of the refund or chargeback (letters, digits, space and ._/#:-)") @NotBlank @Size(max = 100) String providerReference,
			@Schema(description = "The discrepancy this answers, if any (it is resolved as REVERSAL_RECORDED)") UUID discrepancyId) {
	}

	@Schema(name = "ResolvePaymentDiscrepancyRequest")
	public record ResolveRequest(@NotNull ResolveCode resolutionCode,
			@Schema(description = "Required for RETURNED_TO_PAYER: the return's reference") @Size(max = 100) String reference) {
	}

	@Schema(name = "IgnorePaymentDiscrepancyRequest")
	public record IgnoreRequest(@NotNull IgnoreCode reasonCode) {
	}

	@Schema(name = "PaymentLookupRequest", description = "Find a payment by our merchant reference or the provider's reference (in the body, never a URL)")
	public record LookupRequest(@NotBlank @Size(max = 200) String reference) {

		@Override
		public String toString() {
			return "LookupRequest[redacted]";
		}

	}

	@Schema(name = "PaymentReconciliationRun")
	public record RunView(@NotNull UUID id, @NotNull RunTrigger trigger, UUID requestedBy, @NotNull Instant windowFrom, @NotNull Instant windowTo,
			@NotNull RunStatus status, String failureCode, int checked, int applied, int discrepancies, int providerErrors, int deferred,
			@NotNull Instant requestedAt, Instant startedAt, Instant finishedAt) {
	}

	@Schema(name = "PaymentDiscrepancyCount")
	public record KindCount(@NotNull DiscrepancyKind kind, long open) {
	}

	@Schema(name = "PaymentReconciliationOverview")
	public record Overview(boolean enabled, int windowDays, long openDiscrepancies, @NotNull List<KindCount> openByKind, RunView lastRun,
			@Schema(description = "The run that waits or runs now, if any") RunView openRun) {
	}

}
