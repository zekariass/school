package com.nemaz.school.subscriptions.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response shapes of the platform's plan and price administration. */
public final class PlanPriceModels {

	private PlanPriceModels() {
	}

	/** STANDARD is the price a country pays; a PROMOTION is a temporary lower price in the same currency. */
	@Schema(name = "PlanPriceKind")
	public enum PriceKind {

		STANDARD, PROMOTION

	}

	/** Where a price version is in time, as of the request. */
	@Schema(name = "PlanPriceState", description = "SCHEDULED: not started yet. CURRENT: in force. SUPERSEDED: a newer standard price started. EXPIRED: a promotion that ended. RETIRED: withdrawn")
	public enum PriceState {

		SCHEDULED, CURRENT, SUPERSEDED, EXPIRED, RETIRED

	}

	/**
	 * How a price version prices (M31): FLAT the same amount for everybody (tutor plans; a school plan priced the same whatever its
	 * size), BAND by the size band of the school's student count, PER_STUDENT per student with graduated volume discounts.
	 */
	@Schema(name = "PlanPricingMode", description = "FLAT: amountMinor whatever the size. BAND (school plans): the size band the school's ACTIVE student count falls in gives the amount, less the band's discount. PER_STUDENT (school plans): amountMinor per student, each tier's discount applies to the students in it (graduated)")
	public enum PricingMode {

		FLAT, BAND, PER_STUDENT

	}

	@Schema(name = "PlanPriceTier", description = "Students [minStudents, maxStudents] (maxStudents null = no upper bound). BAND: amountMinor is the band's yearly price; PER_STUDENT: no amount. discountBasisPoints is the percent off in basis points (1000 = 10 percent) for the band, or for the students in the tier")
	public record PlanPriceTier(@NotNull @Min(0) Integer minStudents, @Min(0) Integer maxStudents, @Min(0) Long amountMinor,
			@NotNull @Min(0) @Max(10000) Integer discountBasisPoints) {
	}

	@Schema(name = "PlanSummary")
	public record PlanSummary(@NotNull String code, @NotNull String audience, @NotNull String name, String billingPeriod, boolean active) {
	}

	@Schema(name = "PlanUpdateRequest", description = "The billing period (MONTHLY, HALF_YEARLY or YEARLY for a tutor plan) and whether the plan can be bought; a field left out stays")
	public record PlanUpdateRequest(@Pattern(regexp = "^(MONTHLY|TERMLY|HALF_YEARLY|YEARLY)$") String billingPeriod, Boolean active) {
	}

	@Schema(name = "PlanPrice", description = "One version of a price for one billing period (the plan's period when it was added). Prices are versioned and never edited: a change is a new version with an effective date; after the plan's period changes the prices of the old period are no longer quoted, so each country needs a new price")
	public record PlanPriceView(@NotNull UUID id, @NotNull String planCode, String billingPeriod, @NotNull String countryCode, @NotNull String currencyCode, long amountMinor,
			@NotNull PriceKind kind, @NotNull Instant effectiveFrom, Instant effectiveUntil, Instant retiredAt, @NotNull PriceState state,
			@NotNull Instant createdAt, @NotNull PricingMode pricingMode, @NotNull List<PlanPriceTier> tiers) {

		public PlanPriceView {
			tiers = List.copyOf(tiers);
		}

	}

	@Schema(name = "PlanPriceList")
	public record PlanPriceList(@NotNull String planCode, @NotNull List<PlanPriceView> prices) {

		public PlanPriceList {
			prices = List.copyOf(prices);
		}

	}

	@Schema(name = "CreatePlanPriceRequest", description = """
			A new price version for a plan in a country. effectiveFrom defaults to now and may not be in the past or more than two years \
			ahead; a STANDARD price must start after the plan's latest standard price of that country and takes effect for quotes from \
			then on (invoices already issued keep their price). A PROMOTION needs effectiveUntil, the same currency as the standard price, \
			an amount not above it and no overlap with another promotion (never for a school plan). pricingMode (default FLAT): a school plan \
			may be priced by size, BAND (amountMinor 0 or left out, the amounts are the tiers') or PER_STUDENT (amountMinor per student, the \
			tiers carry the volume discounts); tiers start at 0, follow each other without a gap and the last has no maxStudents""")
	public record CreatePlanPriceRequest(@NotBlank @Pattern(regexp = "^[A-Z]{2}$") String countryCode,
			@NotBlank @Pattern(regexp = "^[A-Z]{3}$") String currencyCode, Long amountMinor, @NotNull PriceKind kind, Instant effectiveFrom,
			Instant effectiveUntil, PricingMode pricingMode, @Valid @Size(max = 20) List<PlanPriceTier> tiers) {

		public CreatePlanPriceRequest {
			tiers = (tiers == null) ? List.of() : List.copyOf(tiers);
		}

		/** The request before M31 (a FLAT price, no tiers). */
		public CreatePlanPriceRequest(String countryCode, String currencyCode, Long amountMinor, PriceKind kind, Instant effectiveFrom, Instant effectiveUntil) {
			this(countryCode, currencyCode, amountMinor, kind, effectiveFrom, effectiveUntil, null, null);
		}

	}

	@Schema(name = "RetirePlanPriceRequest", description = "When the price stops being offered (default now; not in the past). Nothing already issued changes")
	public record RetirePlanPriceRequest(Instant effectiveAt) {
	}

}
