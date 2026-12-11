package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.billing.PaidInvoice;
import com.nemaz.school.billing.PlatformInvoiceSubscriber;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.subscriptions.TutorSubscription;
import com.nemaz.school.subscriptions.TutorSubscriptions;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a verified payment buys a tutor ({@link PlatformInvoiceSubscriber} for {@code TUTOR}): a paid period that follows the one in
 * force, or starts now when the listing had lapsed; and, on a reversal, the period taken back. Called by billing in the same
 * transaction that marks the invoice paid, with the tutor's profile locked first.
 * <ul>
 * <li><b>Relisting needs no review</b>: nothing here touches {@code listing_status}; a tutor whose approved text did not change is
 * visible again the moment the new period starts, and one whose text changed meanwhile is {@code PENDING_REVIEW} and stays hidden until
 * a reviewer approves it (the period still runs).</li>
 * <li><b>Paying never changes rank</b>: the order of the directory does not read the subscription.</li>
 * </ul>
 */
@Component
class TutorInvoiceSubscriber implements PlatformInvoiceSubscriber {

	private final TutorAccess access;

	private final TutorSubscriptions subscriptions;

	private final ListingSettings settings;

	private final CountryResolver countries;

	private final ListingEvents events;

	private final TutorListingNotices notices;

	private final AuditLog audit;

	private final Clock clock;

	TutorInvoiceSubscriber(TutorAccess access, TutorSubscriptions subscriptions, ListingSettings settings, CountryResolver countries, ListingEvents events,
			TutorListingNotices notices, AuditLog audit, Clock clock) {
		this.access = access;
		this.subscriptions = subscriptions;
		this.settings = settings;
		this.countries = countries;
		this.events = events;
		this.notices = notices;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	public String subscriberType() {
		return TutorListingSubscriptionService.SUBSCRIBER_TYPE;
	}

	@Override
	public void lock(UUID subscriberId) {
		if (subscriberId != null && this.access.hasProfile(subscriberId)) {
			this.access.require(subscriberId, true);
		}
	}

	/** The tutor themself, while not suspended and while the directory is on in their country (read live, per attempt). */
	@Override
	@Transactional(readOnly = true)
	public boolean mayPay(UUID payerId, UUID subscriberId) {
		if (payerId == null || !payerId.equals(subscriberId) || !this.access.hasProfile(subscriberId)) {
			return false;
		}
		Profile p = this.access.require(subscriberId, false);
		return p.verification() != VerificationStatus.SUSPENDED && this.access.enabled(p.countryCode());
	}

	@Override
	public Applied settled(PaidInvoice invoice) {
		Profile p = this.access.require(invoice.subscriberId(), true);
		Instant now = this.clock.instant();
		ZoneId zone = this.countries.forCountry(p.countryCode()).zone();
		TutorSubscription current = this.subscriptions.current(p.userId()).orElse(null);
		if (current != null && current.status() == SubscriptionStatus.SUSPENDED) {
			return settledWhileSuspended(p, current, invoice, now, zone);
		}
		ListingPeriods.Period period = ListingPeriods.next(current, now, zone, months(invoice.billingPeriod()), this.settings.graceDays(p.countryCode()));
		boolean renewal = current != null && current.live();
		TutorSubscription run = renewal ? this.subscriptions.renew(current.id(), period.end(), period.graceEnds())
				: this.subscriptions.startPaid(p.userId(), invoice.planId(), period.start(), period.end(), period.graceEnds());
		this.audit.record(AuditEntry.of("tutor.listing.paid", AuditOutcome.SUCCESS)
			.target("subscription", run.id())
			.metadata("tutor", p.userId().toString())
			.metadata("invoiceId", invoice.invoiceId().toString())
			.metadata("renewal", renewal)
			.metadata("periodEnd", period.end().toString()));
		this.events.changed(p.userId(), renewal ? Reason.SUBSCRIPTION_RENEWED : Reason.SUBSCRIPTION_STARTED);
		this.notices.once(TutorListingNotices.PAID, p.userId(), "TUTOR_LISTING_PAYMENT", invoice.invoiceId());
		return new Applied(run.id(), LocalDate.ofInstant(period.start(), zone), LocalDate.ofInstant(period.end(), zone));
	}

	/**
	 * An invoice issued before platform operations suspended the run (M49) was paid afterwards: the money is honoured by adding its period
	 * to the suspended run (from its end, or from now when that is past), which stays SUSPENDED and hidden; a reinstatement shows it again
	 * with the time paid for. No second run is started beside a suspended one.
	 */
	private Applied settledWhileSuspended(Profile p, TutorSubscription current, PaidInvoice invoice, Instant now, ZoneId zone) {
		Instant base = current.periodEnd().isAfter(now) ? current.periodEnd() : now;
		Instant end = ListingPeriods.plusMonths(base, zone, months(invoice.billingPeriod()));
		Instant grace = end.plus(Duration.ofDays(this.settings.graceDays(p.countryCode())));
		this.subscriptions.restore(current.id(), SubscriptionStatus.SUSPENDED, current.periodStart(), end, grace, now);
		this.audit.record(AuditEntry.of("tutor.listing.paid", AuditOutcome.SUCCESS)
			.target("subscription", current.id())
			.metadata("tutor", p.userId().toString())
			.metadata("invoiceId", invoice.invoiceId().toString())
			.metadata("renewal", true)
			.metadata("suspended", true)
			.metadata("periodEnd", end.toString()));
		this.notices.once(TutorListingNotices.PAID, p.userId(), "TUTOR_LISTING_PAYMENT", invoice.invoiceId());
		return new Applied(current.id(), LocalDate.ofInstant(base, zone), LocalDate.ofInstant(end, zone));
	}

	/**
	 * The platform took back a paid invoice (money returned outside the system): the run loses one period. If nothing paid is left in
	 * the run it ends at once (CANCELLED, hidden); otherwise it keeps the shorter period and, if that is already over, lapses into the
	 * grace or ends. A reversal of an older invoice shortens the run by one period all the same (a deliberate approximation: the
	 * platform voided a payment, the tutor loses the time it bought).
	 */
	@Override
	public void reversed(PaidInvoice invoice) {
		if (invoice.subscriberId() == null || !this.access.hasProfile(invoice.subscriberId())) {
			return;
		}
		Profile p = this.access.require(invoice.subscriberId(), true);
		// a suspended run (M49) loses the period too and stays suspended (or ends when nothing paid is left)
		TutorSubscription run = this.subscriptions.current(p.userId())
			.filter((r) -> r.live() || r.status() == SubscriptionStatus.SUSPENDED)
			.orElse(null);
		if (run == null || (invoice.subscriptionId() != null && !invoice.subscriptionId().equals(run.id()))) {
			return;
		}
		Instant now = this.clock.instant();
		ZoneId zone = this.countries.forCountry(p.countryCode()).zone();
		Instant newEnd = ListingPeriods.minusMonths(run.periodEnd(), zone, months(invoice.billingPeriod()));
		boolean ended = !newEnd.isAfter(run.periodStart());
		SubscriptionStatus status;
		Instant end = run.periodEnd();
		Instant grace = run.graceEndsAt();
		if (ended) {
			status = SubscriptionStatus.CANCELLED;
		}
		else {
			end = newEnd;
			grace = newEnd.plus(Duration.ofDays(this.settings.graceDays(p.countryCode())));
			status = (run.status() == SubscriptionStatus.SUSPENDED) ? SubscriptionStatus.SUSPENDED
					: now.isBefore(end) ? SubscriptionStatus.ACTIVE : now.isBefore(grace) ? SubscriptionStatus.PAST_DUE : SubscriptionStatus.EXPIRED;
		}
		this.subscriptions.restore(run.id(), status, run.periodStart(), end, grace, now);
		this.audit.record(AuditEntry.of("tutor.listing.reversed", AuditOutcome.SUCCESS)
			.target("subscription", run.id())
			.metadata("tutor", p.userId().toString())
			.metadata("invoiceId", invoice.invoiceId().toString())
			.metadata("status", status.name()));
		this.events.changed(p.userId(), Reason.SUBSCRIPTION_REVERSED);
		if (status == SubscriptionStatus.CANCELLED || status == SubscriptionStatus.EXPIRED) {
			this.notices.once(TutorListingNotices.EXPIRED, p.userId(), "TUTOR_LISTING_REVERSAL", invoice.invoiceId());
		}
	}

	private static int months(String billingPeriod) {
		return switch (billingPeriod) {
			case "MONTHLY" -> 1;
			case "HALF_YEARLY" -> 6;
			case "YEARLY" -> 12;
			default -> throw new IllegalStateException("A tutor listing is billed monthly, half-yearly or yearly, not " + billingPeriod);
		};
	}

}
