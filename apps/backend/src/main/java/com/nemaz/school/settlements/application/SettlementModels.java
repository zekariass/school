package com.nemaz.school.settlements.application;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and answers of school payouts (D46). An account number appears in exactly one answer: {@link AccountNumberView}, the audited
 * read of platform finance while verifying. Every other answer carries the masked form ({@code ****1234}). Request records that hold a
 * number redact it in {@code toString}. Nothing here names a child or a payer: a payment is an id, an amount and a receipt number.
 */
public final class SettlementModels {

	private SettlementModels() {
	}

	@Schema(name = "SchoolSettlementEntryType", description = """
			PAYMENT (an in-app payment collected for the school, credited after the hold period), PROCESSING_COST (the platform's cost on it), \\
			REVERSAL and PROCESSING_COST_REVERSAL (the payment core reversed the payment), PAYOUT (a transfer to the school was recorded), \\
			PAYOUT_RETURNED (that transfer came back)""")
	public enum EntryType {

		PAYMENT, PROCESSING_COST, REVERSAL, PROCESSING_COST_REVERSAL, PAYOUT, PAYOUT_RETURNED;

		/** The entries a payout's statement covers (the payout's own entries are the payout itself). */
		public boolean paymentSide() {
			return this != PAYOUT && this != PAYOUT_RETURNED;
		}

	}

	@Schema(name = "SchoolPayoutAccountStatus", description = "UNVERIFIED (registered, platform finance has not checked it), VERIFIED (payouts may go to it), REJECTED")
	public enum AccountStatus {

		UNVERIFIED, VERIFIED, REJECTED

	}

	@Schema(name = "SchoolPayoutAccountRejectReason", description = "Why platform finance refused a school's payout account (a closed list)")
	public enum AccountRejectReason {

		NAME_MISMATCH, ACCOUNT_NOT_FOUND, NOT_THE_SCHOOLS_ACCOUNT, DOCUMENTS_NEEDED, OTHER

	}

	@Schema(name = "SchoolPayoutStatus", description = """
			CREATED (platform finance prepared it), UNDER_REVIEW (the first approval was given; somebody who is neither the creator nor the \\
			first approver must give the second), APPROVED (both approvals: every payout needs two), PAID \\
			(the transfer was made outside the system and recorded with its reference), REJECTED (nothing is paid; the entries it covered are \\
			owed again), FAILED (the transfer came back after PAID: the amount is owed again)""")
	public enum PayoutStatus {

		CREATED, UNDER_REVIEW, APPROVED, PAID, REJECTED, FAILED;

		public boolean open() {
			return this == CREATED || this == UNDER_REVIEW || this == APPROVED;
		}

	}

	@Schema(name = "SchoolPayoutRejectReason", description = """
			Why platform finance rejected a payout (a closed list). An APPROVED payout is rejected only with NOT_TRANSFERRED: finance states that \\
			no money left (a transfer that was made is always recorded as PAID)""")
	public enum PayoutRejectReason {

		ACCOUNT_PROBLEM, BALANCE_CHANGED, UNDER_INVESTIGATION, DUPLICATE, NOT_TRANSFERRED, OTHER

	}

	@Schema(name = "SchoolPayoutFailReason", description = "Why a recorded transfer came back (a closed list)")
	public enum PayoutFailReason {

		RETURNED_BY_BANK, ACCOUNT_CLOSED, WRONG_ACCOUNT, OTHER

	}

	// --- accounts ------------------------------------------------------------------------------------

	@Schema(name = "SchoolPayoutAccount", description = """
			The bank account a school is paid to, as the school and platform finance see it: the number masked (****1234), never in full \\
			(finance reads it once, audited, while verifying)""")
	public record AccountView(UUID id, UUID schoolId, String schoolName, String bankName, String holderName, String accountMasked,
			AccountStatus status, String rejectReasonCode, Instant verifiedAt, Instant createdAt) {
	}

	@Schema(name = "SchoolPayoutAccountRequest", description = """
			Register the school's payout bank account (it replaces the current one, which then needs nothing more): the bank's name, the \\
			account holder's name and the account number (spaces and dashes are removed; 4 to 34 letters and digits; sealed when stored, never \\
			shown again in full). Platform finance checks it before any payout goes to it""")
	public record AccountRequest(@NotBlank(message = "validation.required") @Size(min = 2, max = 80, message = "validation.length") String bankName,
			@NotBlank(message = "validation.required") @Size(min = 2, max = 100, message = "validation.length") String holderName,
			@NotBlank(message = "validation.required") @Size(min = 4, max = 60, message = "validation.length") String accountNumber) {

		@Override
		public String toString() {
			return "AccountRequest[<redacted>]";
		}

	}

	@Schema(name = "SchoolPayoutAccountNumber", description = "The full account number, for platform finance while verifying (audited; Cache-Control no-store)")
	public record AccountNumberView(UUID id, String holderName, String accountNumber) {

		@Override
		public String toString() {
			return "AccountNumberView[id=" + this.id + ", <redacted>]";
		}

	}

	@Schema(name = "SchoolPayoutAccountRejectRequest", description = "A reason code; no text")
	public record AccountRejectRequest(@NotNull(message = "validation.required") AccountRejectReason reasonCode) {
	}

	// --- balances and the ledger -------------------------------------------------------------------------

	@Schema(name = "SchoolSettlementOverview", description = """
			What the platform owes the school, in the currency of the school's country. pendingMinor: collected, still in the hold period; \\
			availableMinor: past the hold period and not yet paid out (a payout in progress included; negative after a reversal of money already \\
			paid out); inOpenPayoutMinor: the payout in progress; payableNowMinor: what a new payout would cover now; paidOutMinor: transferred \\
			to the school so far (net of transfers that came back). enabled false: school payouts are not switched on for the school's country \\
			(every other figure is then null)""")
	public record OverviewView(boolean enabled, UUID schoolId, String currencyCode, Integer holdDays, Long pendingMinor, Long availableMinor,
			Long inOpenPayoutMinor, Long payableNowMinor, Long paidOutMinor, AccountView account, UUID openPayoutId, PayoutStatus openPayoutStatus) {
	}

	@Schema(name = "SchoolSettlementEntry", description = """
			One entry of a school's settlement ledger: signed minor units (what it adds to or takes from what the platform owes the school). A \\
			payment's entries name the payment and, once the school issued it, the receipt number; a payout's entries name the payout""")
	public record EntryView(UUID id, EntryType entryType, long amountMinor, String currencyCode, UUID paymentId, String receiptNumber,
			UUID payoutId, Integer costBps, Instant occurredAt, Instant availableAt) {
	}

	@Schema(name = "SchoolPayoutLine", description = "One line of a payout's statement: a ledger entry the payout covers, with its payment and receipt number")
	public record LineView(UUID entryId, EntryType entryType, long amountMinor, String currencyCode, UUID paymentId, String receiptNumber,
			Instant occurredAt, Instant availableAt) {
	}

	@Schema(name = "SchoolSettlementBalance", description = """
			A school's balance in one currency, for platform finance: pending, available, payable now (uncovered and past the hold), the payout in \\
			progress and the account's status (null without an account)""")
	public record BalanceView(UUID schoolId, String schoolName, String countryCode, String currencyCode, long pendingMinor, long availableMinor,
			long payableNowMinor, long inOpenPayoutMinor, AccountStatus accountStatus, UUID openPayoutId, PayoutStatus openPayoutStatus) {
	}

	// --- payouts -------------------------------------------------------------------------------------

	@Schema(name = "SchoolPayoutCreateRequest", description = """
			Prepare a payout for a school: every entry of its ledger that is past the hold period at the cut-off (default now; never in the \\
			future) and not covered by another payout, in the currency of the school's country""")
	public record PayoutCreateRequest(@NotNull(message = "validation.required") UUID schoolId, Instant cutoffAt) {
	}

	@Schema(name = "SchoolPayout", description = """
			A payout to a school: ids, money, states and when. Platform finance also sees who acted (ids) and, while it is open, availableMinor \\
			(the school's available balance now, which the approvals check the amount against); the school sees neither""")
	public record PayoutView(UUID id, UUID schoolId, String schoolName, UUID accountId, String accountMasked, String bankName, String countryCode,
			String currencyCode, long amountMinor, Instant cutoffAt, int lineCount, PayoutStatus status,
			Instant createdAt, UUID createdBy, UUID approvedBy, Instant approvedAt, UUID secondApprovedBy, Instant secondApprovedAt, UUID paidBy,
			Instant paidAt, String transferReference, UUID rejectedBy, Instant rejectedAt, String rejectReasonCode, UUID failedBy, Instant failedAt,
			String failReasonCode, Long availableMinor) {
	}

	@Schema(name = "SchoolPayoutRejectRequest", description = "A reason code; no text")
	public record PayoutRejectRequest(@NotNull(message = "validation.required") PayoutRejectReason reasonCode) {
	}

	@Schema(name = "SchoolPayoutPaidRequest", description = "The reference of the bank transfer made outside the system")
	public record PayoutPaidRequest(@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.length") String transferReference) {
	}

	@Schema(name = "SchoolPayoutFailedRequest", description = "Why the recorded transfer came back (a reason code; no text)")
	public record PayoutFailedRequest(@NotNull(message = "validation.required") PayoutFailReason reasonCode) {
	}

}
