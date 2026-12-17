package com.nemaz.school.schoolbilling.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response shapes of school billing (M31). Ids, codes, counts, dates and amounts in minor units only. */
public final class SchoolBillingModels {

	private SchoolBillingModels() {
	}

	/** Where the school's plan with the platform stands, as of the request. */
	@Schema(name = "SchoolPlanState", description = """
			NONE: no plan was ever bought or tried (the free plan). MANUAL: a platform administrator assigned the plan by hand (billing does not \
			apply while it lasts). TRIALING: the free trial. ACTIVE: a paid year. GRACE: the paid year ended without a payment, the plan is kept \
			until graceEndsAt. EXPIRED: the plan ended; the school is on the free plan again (no data was deleted)""")
	public enum PlanState {

		NONE, MANUAL, TRIALING, ACTIVE, GRACE, EXPIRED

	}

	/** Why the school cannot ask for an invoice now (null when it can). */
	@Schema(name = "SchoolBillingBlock", description = """
			MANAGED_BY_PLATFORM: a plan assigned by hand is in force. PAID_AHEAD: the next year is already paid. NO_PRICE: no plan has a price \
			in the school's country""")
	public enum Block {

		MANAGED_BY_PLATFORM, PAID_AHEAD, NO_PRICE

	}

	@Schema(name = "SchoolBillingDiscount", description = "The school's own discount in force today (a percentage set by the platform)")
	public record DiscountSummary(int percentBasisPoints, @NotNull String reasonCode, @NotNull LocalDate startsOn, LocalDate endsOn) {
	}

	@Schema(name = "SchoolBillingView", description = "The school's plan with the platform, what it is counted as, and what it can do now")
	public record BillingView(@NotNull PlanState state, String planCode, String planName, Instant periodStart, Instant periodEnd, Instant graceEndsAt,
			Instant trialEndsAt, int studentCount, boolean trialAvailable, int trialDays, int graceDays, int invoiceValidDays, boolean canIssueInvoice,
			Block blocked, DiscountSummary discount, PlatformInvoice openInvoice, @NotNull String timeZone) {
	}

	@Schema(name = "SchoolPriceLine", description = """
			One line of a price: students [minStudents, maxStudents] (maxStudents null = no upper bound), how many students it priced, the \
			unit amount (one student, or the band, or the flat price), the discount in basis points and the amounts""")
	public record PriceLine(int minStudents, Integer maxStudents, int students, long unitAmountMinor, int discountBasisPoints, long subtotalMinor,
			long discountMinor) {
	}

	@Schema(name = "SchoolPlanQuote", description = """
			What one year of a plan costs this school today: list amount, the volume discount of its size, the school's own discount and what \
			would be charged (amountMinor = listAmountMinor - sizeDiscountMinor - schoolDiscountMinor). fits is false when the school has more \
			students than the plan allows (maxStudents)""")
	public record PlanQuote(@NotNull String planCode, @NotNull String planName, @NotNull String billingPeriod, @NotNull String currencyCode,
			@NotNull String pricingMode, int studentCount, long listAmountMinor, long sizeDiscountMinor, int schoolDiscountBasisPoints,
			long schoolDiscountMinor, long amountMinor, Long maxStudents, boolean fits, boolean current, @NotNull List<PriceLine> lines) {

		public PlanQuote {
			lines = List.copyOf(lines);
		}

	}

	@Schema(name = "SchoolPlanQuotes")
	public record Quotes(int studentCount, @NotNull List<PlanQuote> plans) {

		public Quotes {
			plans = List.copyOf(plans);
		}

	}

	@Schema(name = "SchoolPlanChoice", description = "The plan of the trial or of the invoice (a school plan with a price in the school's country)")
	public record PlanChoice(@NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,39}$") String planCode) {
	}

	/** An invoice and whether it was issued by this call (201) or was already open (200). */
	public record IssuedInvoice(PlatformInvoice invoice, boolean created) {
	}

	// --- per-school discounts (platform) -------------------------------------------------------------------------------

	@Schema(name = "SchoolDiscountReason")
	public enum DiscountReason {

		PILOT, PARTNERSHIP, NON_PROFIT, HARDSHIP, LOYALTY, OTHER

	}

	@Schema(name = "SchoolDiscountState", description = "SCHEDULED: starts later. ACTIVE: in force today. ENDED: past its last day. REVOKED")
	public enum DiscountState {

		SCHEDULED, ACTIVE, ENDED, REVOKED

	}

	@Schema(name = "SchoolDiscount", description = "A percentage off a school's plan set by a platform billing person; applies to invoices issued while it is in force")
	public record DiscountView(@NotNull UUID id, @NotNull UUID schoolId, String schoolName, int percentBasisPoints, @NotNull DiscountReason reasonCode,
			String note, @NotNull LocalDate startsOn, LocalDate endsOn, @NotNull DiscountState state, @NotNull Instant createdAt, Instant revokedAt) {
	}

	@Schema(name = "CreateSchoolDiscountRequest", description = """
			A percentage off (basis points, 1 to 10000) with a reason code and an optional note (at most 500 characters; kept in the discount \
			only, never in audit rows or notifications), from startsOn (default today in the school's zone, never in the past) until endsOn \
			(inclusive, optional). It may not overlap another discount of the school that is not revoked""")
	public record CreateDiscountRequest(@NotNull @Min(1) @Max(10000) Integer percentBasisPoints, @NotNull DiscountReason reasonCode,
			@Size(max = 500) String note, LocalDate startsOn, LocalDate endsOn) {

		@Override
		public String toString() {
			// the note is a person's text: never in a log line
			return "CreateDiscountRequest[percentBasisPoints=" + this.percentBasisPoints + ", reasonCode=" + this.reasonCode + ", startsOn="
					+ this.startsOn + ", endsOn=" + this.endsOn + "]";
		}

	}

}
