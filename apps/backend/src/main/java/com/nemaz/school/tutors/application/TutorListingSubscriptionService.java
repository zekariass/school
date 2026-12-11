package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.subscriptions.PlanPricing;
import com.nemaz.school.subscriptions.PriceQuote;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.subscriptions.TutorSubscription;
import com.nemaz.school.subscriptions.TutorSubscriptions;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.TutorListingStatus;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorListingModels.Block;
import com.nemaz.school.tutors.application.TutorListingModels.IssuedInvoice;
import com.nemaz.school.tutors.application.TutorListingModels.ListingPrice;
import com.nemaz.school.tutors.application.TutorListingModels.ListingState;
import com.nemaz.school.tutors.application.TutorListingModels.ListingSubscriptionView;
import com.nemaz.school.tutors.application.TutorModels.ListingStatus;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A tutor's own listing subscription (D35, M27 part B): a free trial once, then a paid period per invoice, a grace after a missed
 * payment, then the listing is hidden and the data kept. Everything the tutor can do here is their own ({@code /tutors/me/...}); the
 * tutor profile row is locked first in every mutation (the order the review and the settlement use), so one tutor changes one thing at
 * a time.
 * <ul>
 * <li><b>The numbers are configuration</b> ({@link ListingSettings}) and the price is the platform's price list for the tutor's
 * country ({@link PlanPricing}): a country without a price cannot be subscribed (422 {@code tutor.subscription_no_price}), a trial
 * included, so nobody is given a trial they could never convert.</li>
 * <li><b>Who may start:</b> a VERIFIED tutor whose listing is approved ({@code LISTED}); a tutor who already subscribed once may also
 * renew while an edit of the text waits for review. A suspended tutor never.</li>
 * <li><b>A trial</b> is once per tutor and only before any other run; it has no grace.</li>
 * <li><b>An invoice</b> is for the next period at the price of that moment; asking again answers the open one (same price, same
 * number). A tutor cannot pay more than one period ahead. Paying is the payment core's; what paying buys is
 * {@link TutorInvoiceSubscriber#settled}.</li>
 * <li><b>Paying buys a listing, not rank:</b> nothing here touches the order of search results.</li>
 * </ul>
 */
@Service
@Transactional
public class TutorListingSubscriptionService {

	/** The plan a tutor pays for. A plan code is data (the platform adds the plan and sets its prices); this is its name. */
	public static final String PLAN_CODE = "TUTOR_PRO";

	static final String SUBSCRIBER_TYPE = "TUTOR";

	private static final String BILLING_RATE = "tutor-listing-billing";

	private static final int BILLING_PER_HOUR = 30;

	private static final String RATE_CODE = "tutor.rate_limited";

	private final TutorAccess access;

	private final TutorSubscriptions subscriptions;

	private final PlanPricing pricing;

	private final PlatformInvoices invoices;

	private final ListingSettings settings;

	private final CountryResolver countries;

	private final TutorListingStatus listingStatus;

	private final ListingEvents events;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	TutorListingSubscriptionService(TutorAccess access, TutorSubscriptions subscriptions, PlanPricing pricing, PlatformInvoices invoices,
			ListingSettings settings, CountryResolver countries, TutorListingStatus listingStatus, ListingEvents events, RateLimiter limiter,
			AuditLog audit, Clock clock) {
		this.access = access;
		this.subscriptions = subscriptions;
		this.pricing = pricing;
		this.invoices = invoices;
		this.settings = settings;
		this.countries = countries;
		this.listingStatus = listingStatus;
		this.events = events;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- the view ----------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public ListingSubscriptionView view(CurrentUser user) {
		Profile p = this.access.requireOwn(user.userId());
		Instant now = this.clock.instant();
		TutorSubscription run = this.subscriptions.current(p.userId()).orElse(null);
		Optional<PriceQuote> quote = this.pricing.quote(PLAN_CODE, p.countryCode(), now);
		int trialDays = this.settings.trialDays(p.countryCode());
		Block start = blockFor(p, run, quote.isPresent(), now, false);
		Block pay = blockFor(p, run, quote.isPresent(), now, true);
		boolean trialAvailable = trialDays > 0 && run == null && start == null;   // never while the directory is FREE (start is LISTING_FREE then)
		return new ListingSubscriptionView(state(run, now), this.listingStatus.isContactable(p.userId()), (run != null) ? run.periodStart() : null,
				(run != null) ? run.periodEnd() : null, (run != null && !run.trial()) ? run.graceEndsAt() : null, (run != null) ? run.trialEndsAt() : null,
				trialAvailable, trialDays, this.settings.graceDays(p.countryCode()), quote.map(TutorListingSubscriptionService::price).orElse(null),
				pay == null, (pay != null) ? pay : null, this.invoices.open(SUBSCRIBER_TYPE, p.userId()).orElse(null));
	}

	static ListingState state(TutorSubscription run, Instant now) {
		if (run == null) {
			return ListingState.NONE;
		}
		if (run.live() && run.graceEndsAt() != null && now.isBefore(run.graceEndsAt())) {
			if (now.isBefore(run.periodEnd())) {
				return (run.status() == SubscriptionStatus.TRIALING) ? ListingState.TRIALING : ListingState.ACTIVE;
			}
			return ListingState.GRACE;
		}
		return ListingState.EXPIRED;
	}

	private static ListingPrice price(PriceQuote q) {
		return new ListingPrice(q.planCode(), q.billingPeriod(), q.periodMonths(), q.currencyCode(), q.amountMinor(), q.standardAmountMinor(),
				q.promotional(), q.promotionEndsAt());
	}

	/** Why this tutor cannot start or pay now; null when they can. */
	private Block blockFor(Profile p, TutorSubscription run, boolean priced, Instant now, boolean invoice) {
		if (this.settings.free(p.countryCode())) {
			return Block.LISTING_FREE;
		}
		if (p.verification() == VerificationStatus.SUSPENDED || p.listing() == ListingStatus.SUSPENDED
				|| (run != null && run.status() == SubscriptionStatus.SUSPENDED)) {
			// M49: platform operations suspended the run: neither a trial nor an invoice until they reinstate it
			return Block.SUSPENDED;
		}
		if (p.verification() != VerificationStatus.VERIFIED) {
			return Block.NOT_VERIFIED;
		}
		boolean approved = p.listing() == ListingStatus.LISTED || (run != null && p.listing() == ListingStatus.PENDING_REVIEW);
		if (!approved) {
			return Block.LISTING_NOT_APPROVED;
		}
		if (!priced) {
			return Block.NO_PRICE;
		}
		if (invoice && run != null && ListingPeriods.inForce(run, now) && run.periodEnd() != null) {
			int months = this.pricing.quote(PLAN_CODE, p.countryCode(), now).map(PriceQuote::periodMonths).orElse(1);
			if (run.periodEnd().isAfter(ListingPeriods.plusMonths(now, zone(p.countryCode()), months))) {
				return Block.PAID_AHEAD;
			}
		}
		return null;
	}

	private ZoneId zone(String country) {
		return this.countries.forCountry(country).zone();
	}

	// --- the trial ---------------------------------------------------------------------------------

	/** Starts the free trial (once per tutor, before any other run). */
	public ListingSubscriptionView startTrial(CurrentUser user) {
		this.limiter.consume(BILLING_RATE, user.userId().toString(), BILLING_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Profile p = this.access.requireOwnForUpdate(user.userId());
		Instant now = this.clock.instant();
		TutorSubscription run = this.subscriptions.current(p.userId()).orElse(null);
		if (this.settings.free(p.countryCode())) {
			throw ApiException.conflict("tutor.listing_free");
		}
		int days = this.settings.trialDays(p.countryCode());
		if (days <= 0) {
			throw ApiException.conflict("tutor.trial_unavailable");
		}
		if (run != null || this.subscriptions.trialUsed(p.userId())) {
			throw ApiException.conflict("tutor.trial_used");
		}
		Optional<PriceQuote> quote = this.pricing.quote(PLAN_CODE, p.countryCode(), now);
		requireMayStart(blockFor(p, null, quote.isPresent(), now, false));
		Instant end = now.plus(Duration.ofDays(days));
		TutorSubscription started = this.subscriptions.startTrial(p.userId(), quote.orElseThrow().planId(), now, end);
		this.audit.record(AuditEntry.of("tutor.listing.trial_start", AuditOutcome.SUCCESS)
			.target("subscription", started.id())
			.metadata("tutor", p.userId().toString())
			.metadata("days", days)
			.metadata("endsAt", end.toString()));
		this.events.changed(p.userId(), Reason.SUBSCRIPTION_STARTED);
		return view(user);
	}

	// --- invoices ----------------------------------------------------------------------------------

	/** The open invoice if there is one, else a new one for the next period at today's price. */
	public IssuedInvoice issueInvoice(CurrentUser user) {
		this.limiter.consume(BILLING_RATE, user.userId().toString(), BILLING_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Profile p = this.access.requireOwnForUpdate(user.userId());
		if (this.settings.free(p.countryCode())) {
			throw ApiException.conflict("tutor.listing_free");
		}
		Instant now = this.clock.instant();
		Optional<PlatformInvoice> open = this.invoices.open(SUBSCRIBER_TYPE, p.userId());
		if (open.isPresent()) {
			if (!open.get().dueDate().isBefore(LocalDate.ofInstant(now, java.time.ZoneOffset.UTC))) {
				return new IssuedInvoice(open.get(), false);
			}
			// past its last valid day and the hourly job has not voided it yet: it cannot be paid, so the tutor gets a new one at today's price,
			// unless money for it may still arrive (a checkout open at the provider, or a confirmed payment not settled yet)
			if (this.invoices.paymentInProgress(open.get().id())) {
				throw ApiException.conflict("billing.payment_in_progress");
			}
			this.invoices.voidOpen(SUBSCRIBER_TYPE, p.userId(), "EXPIRED");
		}
		TutorSubscription run = this.subscriptions.current(p.userId()).orElse(null);
		Optional<PriceQuote> priced = this.pricing.quote(PLAN_CODE, p.countryCode(), now);
		requireMayStart(blockFor(p, run, priced.isPresent(), now, true));
		PriceQuote quote = priced.orElseThrow();
		ZoneId zone = zone(p.countryCode());
		ListingPeriods.Period period = ListingPeriods.next(run, now, zone, quote.periodMonths(), this.settings.graceDays(p.countryCode()));
		LocalDate due = LocalDate.ofInstant(now, java.time.ZoneOffset.UTC).plusDays(this.settings.invoiceValidDays(p.countryCode()));
		PlatformInvoice invoice = this.invoices.issue(SUBSCRIBER_TYPE, p.userId(), quote, LocalDate.ofInstant(period.start(), zone),
				LocalDate.ofInstant(period.end(), zone), due);
		return new IssuedInvoice(invoice, true);
	}

	@Transactional(readOnly = true)
	public CursorPage<PlatformInvoice> invoices(CurrentUser user, String cursor, Integer limit) {
		Profile p = this.access.requireOwn(user.userId());
		return this.invoices.list(SUBSCRIBER_TYPE, p.userId(), cursor, limit);
	}

	/** One of the tutor's own invoices; anybody else's is 404. */
	@Transactional(readOnly = true)
	public PlatformInvoice invoice(CurrentUser user, UUID invoiceId) {
		Profile p = this.access.requireOwn(user.userId());
		return this.invoices.find(invoiceId, SUBSCRIBER_TYPE, p.userId()).orElseThrow(() -> ApiException.notFound("billing.invoice_not_found"));
	}

	// --- helpers -----------------------------------------------------------------------------------

	private static void requireMayStart(Block block) {
		if (block == null) {
			return;
		}
		switch (block) {
			case SUSPENDED -> throw ApiException.forbidden("tutor.suspended");
			case NOT_VERIFIED -> throw ApiException.conflict("tutor.not_verified");
			case LISTING_NOT_APPROVED -> throw ApiException.conflict("tutor.subscription_listing_not_approved");
			case NO_PRICE -> throw ApiException.unprocessable("tutor.subscription_no_price");
			case PAID_AHEAD -> throw ApiException.conflict("tutor.subscription_paid_ahead");
			case LISTING_FREE -> throw ApiException.conflict("tutor.listing_free");
		}
	}

}
