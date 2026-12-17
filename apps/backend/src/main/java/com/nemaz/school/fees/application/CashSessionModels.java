package com.nemaz.school.fees.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.fees.application.FeePaymentModels.DecisionMode;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * The vocabulary and the request and view records of cashier sessions (M31b). Money is integer minor units of the session's one
 * currency. Reasons are codes, never free text. No view names a family or a student (the session's payments do, on their own
 * list).
 */
public final class CashSessionModels {

	private CashSessionModels() {
	}

	public enum CashSessionStatus {

		/** Cash the cashier records now belongs to it. */
		OPEN,
		/** Counted by the cashier; waits for a different person. */
		CLOSED,
		/** The latest count was signed off. Final. */
		SIGNED_OFF,
		/** The latest count was sent back: the cashier counts again. */
		REJECTED

	}

	/** Why what was counted differs from what was expected (a code only). */
	public enum CashDifferenceReason {

		WRONG_CHANGE, ENTRY_ERROR, UNRECORDED_MONEY, CASH_PAID_OUT, MISSING_CASH, OTHER

	}

	/** Why a count was sent back (a code only). */
	public enum CashRejectionReason {

		RECOUNT_NEEDED, ENTRY_WRONG, DIFFERENCE_UNEXPLAINED, MONEY_NOT_HANDED_OVER, OTHER

	}

	/** Why somebody other than the cashier counted the session (a code only). */
	public enum CashAbsenceReason {

		CASHIER_UNAVAILABLE, CASHIER_LEFT, ACCESS_REMOVED, OTHER

	}

	public enum CashDecision {

		SIGNED_OFF, REJECTED

	}

	@Schema(name = "FeeCashSessionOpenRequest", description = "Opens the caller's cash session; the currency is the school's")
	public record CashSessionOpenRequest(
			@Schema(description = "The cash in the drawer before the first payment (minor units, 0 or more)") @NotNull Long openingFloatMinor,
			@Schema(description = "The campus of the desk; omitted: the school as a whole") UUID campusId) {

		@Override
		public String toString() {
			return "CashSessionOpenRequest[" + this.campusId + "]";
		}

	}

	@Schema(name = "FeeCashSessionCloseRequest", description = "The cash the cashier counted, opening float included")
	public record CashSessionCloseRequest(@NotNull Long countedMinor,
			@Schema(description = "Required when the count differs from what is expected") CashDifferenceReason differenceReasonCode) {

		@Override
		public String toString() {
			return "CashSessionCloseRequest[" + this.differenceReasonCode + "]";
		}

	}

	@Schema(name = "FeeCashSessionCloseForCashierRequest", description = "The count of an absent cashier's session, by somebody else, with the reason")
	public record CashSessionCloseForCashierRequest(@NotNull Long countedMinor,
			@Schema(description = "Required when the count differs from what is expected") CashDifferenceReason differenceReasonCode,
			@NotNull CashAbsenceReason absenceReasonCode) {

		@Override
		public String toString() {
			return "CashSessionCloseForCashierRequest[" + this.absenceReasonCode + "]";
		}

	}

	@Schema(name = "FeeCashSessionSignOffRequest", description = "Signs off the count the caller looked at")
	public record CashSessionSignOffRequest(@NotNull UUID countId) {
	}

	@Schema(name = "FeeCashSessionRejectRequest", description = "Sends the count the caller looked at back to the cashier")
	public record CashSessionRejectRequest(@NotNull UUID countId, @NotNull CashRejectionReason reasonCode) {
	}

	@Schema(name = "FeeCashCountView", description = "One closing of a cash session, as it was counted (never edited), and what was decided about it")
	public record CashCountView(@NotNull UUID id, @NotNull int attempt, @NotNull long expectedMinor, @NotNull long countedMinor,
			@Schema(description = "countedMinor less expectedMinor") @NotNull long differenceMinor,
			CashDifferenceReason differenceReasonCode, @NotNull Instant countedAt, CashDecision decision, UUID decidedBy,
			String decidedByName, Instant decidedAt, DecisionMode decisionMode, CashRejectionReason rejectionCode,
			@Schema(description = "Who counted: the cashier, or somebody else for an absent one") @NotNull UUID countedBy,
			@NotNull String countedByName, @Schema(description = "Set when somebody else than the cashier counted") CashAbsenceReason absenceReasonCode) {

		@Override
		public String toString() {
			return "CashCountView[" + this.id + " " + this.decision + "]";
		}

	}

	@Schema(name = "FeeCashSessionView", description = "A cashier's session. cashMinor and expectedMinor are what the session's payments say now (waiting and verified ones; rejected and voided ones do not count)")
	public record CashSessionView(@NotNull UUID id, UUID campusId, String campusName, @NotNull UUID cashierId,
			@NotNull String cashierName, @NotNull String currencyCode, @NotNull long openingFloatMinor,
			@NotNull CashSessionStatus status, @NotNull Instant openedAt, @NotNull int paymentCount,
			@Schema(description = "Payments of the session still waiting for a second person") @NotNull int pendingCount,
			@Schema(description = "Payments accepted at once under the school's threshold") @NotNull int acceptedAtOnceCount,
			@NotNull long cashMinor, @Schema(description = "openingFloatMinor plus cashMinor") @NotNull long expectedMinor,
			@Schema(description = "A payment was rejected or voided since the latest count: a waiting count must be counted again; a signed-off one no longer matches the session's payments") @NotNull boolean changedSinceCount,
			@Schema(description = "Oldest first") @NotNull List<CashCountView> counts, @NotNull boolean singlePerson) {

		@Override
		public String toString() {
			return "CashSessionView[" + this.id + " " + this.status + "]";
		}

	}

}
