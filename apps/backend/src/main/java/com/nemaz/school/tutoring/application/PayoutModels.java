package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The requests and answers of tutor payouts (M49, docs/Tutor_Marketplace.md 4.6, 5, 6.5; D60). An account number appears in exactly one
 * answer: {@link PayoutAccountNumberView}, the audited read of platform finance while verifying. Every other answer carries the
 * masked form ({@code ****1234}). Request records that hold a number redact it in {@code toString}.
 */
public final class PayoutModels {

	private PayoutModels() {
	}

	@Schema(name = "TutorPayoutMethodKind", description = "A bank account or a mobile wallet")
	public enum MethodKind {

		BANK, MOBILE_WALLET

	}

	@Schema(name = "TutorPayoutAccountStatus", description = "UNVERIFIED (added, finance has not checked it), VERIFIED (payouts may go to it), REJECTED")
	public enum AccountStatus {

		UNVERIFIED, VERIFIED, REJECTED

	}

	@Schema(name = "TutorPayoutStatus", description = """
			REQUESTED (the tutor asked), UNDER_REVIEW (a finance person took it), APPROVED (approved, by a second person above \\
			tutoring.payout_second_approval_minor), PAID (the transfer was made outside the system and recorded with its reference), REJECTED \\
			(nothing is paid; the amount is available again), FAILED (the transfer came back after PAID: the amount is credited again), \\
			WITHDRAWN (the tutor took the request back while it was still REQUESTED; nothing is paid and the amount is available again)""")
	public enum PayoutStatus {

		REQUESTED, UNDER_REVIEW, APPROVED, PAID, REJECTED, FAILED, WITHDRAWN;

		public boolean open() {
			return this == REQUESTED || this == UNDER_REVIEW || this == APPROVED;
		}

	}

	@Schema(name = "TutorPayoutAccountRejectReason", description = "Why finance refused a payout account (a closed list)")
	public enum AccountRejectReason {

		NAME_MISMATCH, ACCOUNT_NOT_FOUND, METHOD_NOT_SUPPORTED, DOCUMENTS_NEEDED, OTHER

	}

	@Schema(name = "TutorPayoutRejectReason", description = """
			Why finance rejected a payout request (a closed list). An APPROVED request is rejected only with NOT_TRANSFERRED: finance states \\
			that no money left (a transfer that was made is always recorded as PAID)""")
	public enum PayoutRejectReason {

		ACCOUNT_PROBLEM, BALANCE_CHANGED, UNDER_INVESTIGATION, DUPLICATE, NOT_TRANSFERRED, OTHER

	}

	@Schema(name = "TutorPayoutFailReason", description = "Why a recorded transfer came back (a closed list)")
	public enum PayoutFailReason {

		RETURNED_BY_BANK, ACCOUNT_CLOSED, WRONG_ACCOUNT, OTHER

	}

	// --- methods -------------------------------------------------------------------------------------

	@Schema(name = "TutorPayoutMethod", description = "A bank or wallet a tutor of the country may be paid to (data kept by platform finance)")
	public record PayoutMethodView(String code, String countryCode, MethodKind kind, String name, String accountPattern, boolean enabled, int sortOrder) {
	}

	@Schema(name = "TutorPayoutMethodRequest", description = """
			Add or change a payout method of a country. accountPattern is a regular expression the account number (letters and digits, \\
			spaces and dashes removed) must match; empty = 4 to 34 letters and digits""")
	public record PayoutMethodRequest(@NotBlank(message = "validation.required") @Pattern(regexp = "^[A-Z]{2}$", message = "validation.invalid") String countryCode,
			@NotNull(message = "validation.required") MethodKind kind,
			@NotBlank(message = "validation.required") @Size(min = 2, max = 80, message = "validation.length") String name,
			@Size(max = 200, message = "validation.length") String accountPattern, Boolean enabled, @Min(0) @Max(1000) Integer sortOrder) {
	}

	// --- accounts ------------------------------------------------------------------------------------

	@Schema(name = "TutorPayoutAccount", description = """
			A payout account as the tutor and finance see it: the number masked (****1234), never in full (finance reads it once, audited, \\
			while verifying)""")
	public record PayoutAccountView(UUID id, UUID tutorId, String methodCode, String methodName, MethodKind kind, String countryCode, String holderName,
			String accountMasked, AccountStatus status, String rejectReasonCode, Instant verifiedAt, Instant createdAt, boolean removed) {
	}

	@Schema(name = "TutorPayoutAccountCreateRequest", description = """
			Add a payout account: a method of the tutor's country, the account holder's name and the account number (spaces and dashes \\
			are removed; sealed when stored, never shown again in full)""")
	public record PayoutAccountCreateRequest(@NotBlank(message = "validation.required") String methodCode,
			@NotBlank(message = "validation.required") @Size(min = 2, max = 100, message = "validation.length") String holderName,
			@NotBlank(message = "validation.required") @Size(min = 4, max = 60, message = "validation.length") String accountNumber) {

		@Override
		public String toString() {
			return "PayoutAccountCreateRequest[methodCode=" + this.methodCode + ", holderName=<redacted>, accountNumber=<redacted>]";
		}

	}

	@Schema(name = "TutorPayoutAccountNumber", description = "The full account number, for finance while verifying (audited; Cache-Control no-store)")
	public record PayoutAccountNumberView(UUID id, String holderName, String accountNumber) {

		@Override
		public String toString() {
			return "PayoutAccountNumberView[id=" + this.id + ", <redacted>]";
		}

	}

	@Schema(name = "TutorPayoutAccountRejectRequest", description = "A reason code; no text")
	public record AccountRejectRequest(@NotNull(message = "validation.required") AccountRejectReason reasonCode) {
	}

	// --- requests ------------------------------------------------------------------------------------

	@Schema(name = "TutorPayoutCreateRequest", description = """
			Ask for a payout to one of the tutor's VERIFIED accounts: an amount in minor units of a currency the wallet holds, at least \\
			tutoring.payout_min_minor and at most the available balance (less any open request)""")
	public record PayoutCreateRequest(@NotNull(message = "validation.required") UUID accountId,
			@NotNull(message = "validation.required") @Min(1) @Max(1_000_000_000_000L) Long amountMinor,
			@NotBlank(message = "validation.required") @Pattern(regexp = "^[A-Z]{3}$", message = "validation.invalid") String currencyCode) {
	}

	@Schema(name = "TutorPayout", description = """
			A payout request: ids, money, states and who acted (ids); the account masked. A tutor sees their own; finance sees every one with \\
			secondApprovalRequired and the available balance of the tutor in its currency (availableMinor, the ledger less other open requests)""")
	public record PayoutView(UUID id, UUID tutorId, UUID accountId, String accountMasked, String methodName, String countryCode, long amountMinor,
			String currencyCode, PayoutStatus status, boolean secondApprovalRequired, Instant requestedAt, UUID reviewedBy, Instant reviewedAt,
			UUID approvedBy, Instant approvedAt, UUID secondApprovedBy, Instant secondApprovedAt, UUID paidBy, Instant paidAt, String transferReference,
			UUID rejectedBy, Instant rejectedAt, String rejectReasonCode, UUID failedBy, Instant failedAt, String failReasonCode, Instant withdrawnAt,
			Long availableMinor) {
	}

	@Schema(name = "TutorPayoutTerms", description = """
			What a tutor may ask for now: the currency of the tutor's country (the only one payouts are made in), the least amount a request \
			may have (tutoring.payout_min_minor of the country) and the most that may be asked for now (the ledger's available balance less an \
			open request, never below 0; the request itself re-checks it under the tutor's lock)""")
	public record PayoutTermsView(String countryCode, String currencyCode, long minimumMinor, long availableMinor) {
	}

	@Schema(name = "TutorPayoutRejectRequest", description = "A reason code; no text")
	public record PayoutRejectRequest(@NotNull(message = "validation.required") PayoutRejectReason reasonCode) {
	}

	@Schema(name = "TutorPayoutPaidRequest", description = "The reference of the transfer made outside the system (bank or wallet reference)")
	public record PayoutPaidRequest(@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.length") String transferReference) {
	}

	@Schema(name = "TutorPayoutFailedRequest", description = "Why the recorded transfer came back (a reason code; no text)")
	public record PayoutFailedRequest(@NotNull(message = "validation.required") PayoutFailReason reasonCode) {
	}

}
