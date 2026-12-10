package com.nemaz.school.tutors.application;

import java.time.Instant;

import com.nemaz.school.billing.PlatformInvoice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Shapes of the tutor's own listing subscription (M27 part B). Ids, codes, amounts and dates only. */
public final class TutorListingModels {

	private TutorListingModels() {
	}

	/** Where the subscription is, from the times (not only the status: a job that is late changes nothing for the tutor). */
	@Schema(name = "TutorListingState", description = """
			NONE: never subscribed. TRIALING: the free trial runs. ACTIVE: a paid period runs. GRACE: the paid period ended without a payment and \
			the listing still shows until graceEndsAt. EXPIRED: the listing is hidden (the data is kept); paying lists it again""")
	public enum ListingState {

		NONE, TRIALING, ACTIVE, GRACE, EXPIRED

	}

	/** Why the tutor cannot start a trial or pay now (a code). */
	@Schema(name = "TutorSubscriptionBlock")
	public enum Block {

		NOT_VERIFIED, SUSPENDED, LISTING_NOT_APPROVED, NO_PRICE, PAID_AHEAD,
		/** The directory of the tutor's country is FREE: no trial and no invoice (tutor_listing.mode). */
		LISTING_FREE

	}

	@Schema(name = "TutorListingPrice", description = "What one period of the listing costs this tutor now (their country's price, a promotion when one is in force). An invoice keeps the price it is issued at")
	public record ListingPrice(@NotNull String planCode, @NotNull String billingPeriod, int periodMonths, @NotNull String currencyCode, long amountMinor,
			long standardAmountMinor, boolean promotional, Instant promotionEndsAt) {
	}

	@Schema(name = "TutorListingSubscription", description = """
			The tutor's own listing subscription: the state, the dates, whether the listing shows now (visible), whether a free trial can be \
			started, the price of the next period and the open invoice if there is one. Paying buys a listing, never rank""")
	public record ListingSubscriptionView(@NotNull ListingState state, boolean visible, Instant periodStart, Instant periodEnd, Instant graceEndsAt,
			Instant trialEndsAt, boolean trialAvailable, int trialDays, int graceDays, ListingPrice price, boolean canSubscribe, Block blocked,
			PlatformInvoice openInvoice) {
	}

	/** The result of asking for an invoice: the invoice and whether this call issued it (false: the open one was returned). */
	public record IssuedInvoice(PlatformInvoice invoice, boolean created) {
	}

}
