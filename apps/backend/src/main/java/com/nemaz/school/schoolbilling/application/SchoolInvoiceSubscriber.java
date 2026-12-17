package com.nemaz.school.schoolbilling.application;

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
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.subscriptions.SchoolSubscriptions;
import com.nemaz.school.subscriptions.SchoolSubscriptions.SchoolRun;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a verified payment buys a school ({@link PlatformInvoiceSubscriber} for {@code SCHOOL}, M31): a paid year on the invoice's plan
 * that follows the run in force (its trial, its paid year or the grace after one), or starts now; and, on a reversal, the year taken
 * back. Called by billing in the transaction that marks the invoice paid, with the school's billing lock taken first.
 * <ul>
 * <li>A plan a platform administrator assigned by hand that is still in force is ended by the payment (money received is always
 * honoured; issuing is refused while such a plan is in force, so this only happens when it was assigned after the invoice).</li>
 * <li>Entitlements follow at once: the run's change publishes {@code SubscriptionAssigned} and the school's configuration is evicted.</li>
 * </ul>
 */
@Component
class SchoolInvoiceSubscriber implements PlatformInvoiceSubscriber {

	private final SchoolBillingLock lock;

	private final SchoolBillingSettings settings;

	private final SchoolSubscriptions subscriptions;

	private final CountryResolver countries;

	private final TenantDirectory tenants;

	private final AccessControl access;

	private final SchoolPlanNotices notices;

	private final AuditLog audit;

	private final Clock clock;

	SchoolInvoiceSubscriber(SchoolBillingLock lock, SchoolBillingSettings settings, SchoolSubscriptions subscriptions, CountryResolver countries,
			TenantDirectory tenants, AccessControl access, SchoolPlanNotices notices, AuditLog audit, Clock clock) {
		this.lock = lock;
		this.settings = settings;
		this.subscriptions = subscriptions;
		this.countries = countries;
		this.tenants = tenants;
		this.access = access;
		this.notices = notices;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	public String subscriberType() {
		return SchoolBillingService.SUBSCRIBER_TYPE;
	}

	@Override
	public void lock(UUID subscriberId) {
		if (subscriberId != null) {
			this.lock.lock(subscriberId);
		}
	}

	/**
	 * A plan manager of the school ({@code school.plan.manage} at it), signed in as the payer, while school billing is on for the school
	 * (read live, per attempt). Anybody else is "not found" to the payment core.
	 */
	@Override
	@Transactional(readOnly = true)
	public boolean mayPay(UUID payerId, UUID subscriberId) {
		if (payerId == null || subscriberId == null || this.tenants.school(subscriberId).isEmpty()) {
			return false;
		}
		CurrentUser user = CurrentUser.current().filter((u) -> u.userId().equals(payerId)).orElse(null);
		return user != null && this.access.can(user, Permissions.SCHOOL_PLAN_MANAGE, AccessScope.school(subscriberId))
				&& this.settings.enabled(subscriberId);
	}

	@Override
	public Applied settled(PaidInvoice invoice) {
		UUID schoolId = invoice.subscriberId();
		Instant now = this.clock.instant();
		ZoneId zone = this.countries.schoolZone(schoolId);
		int months = months(invoice.billingPeriod());
		int graceDays = this.settings.graceDays(schoolId);
		SchoolRun current = this.subscriptions.current(schoolId).orElse(null);
		boolean renewal = PlanPeriods.inForce(current, now) && current.live();
		if (current != null && current.live() && !renewal) {
			// a plan assigned by hand, or a billing run whose grace ended before the job moved it on: it ends here
			if (current.billingManaged()) {
				this.subscriptions.restore(current.id(), SubscriptionStatus.EXPIRED, current.periodEnd(), current.graceEndsAt(), now);
			}
			else {
				this.subscriptions.cancel(current.id(), now);
			}
		}
		PlanPeriods.Period period = PlanPeriods.next(renewal ? current : null, now, zone, months, graceDays);
		SchoolRun run = renewal ? this.subscriptions.renew(current.id(), invoice.planId(), period.end(), period.graceEnds())
				: this.subscriptions.startPaid(schoolId, invoice.planId(), period.start(), period.end(), period.graceEnds());
		this.audit.record(AuditEntry.of("school_billing.paid", AuditOutcome.SUCCESS)
			.target("subscription", run.id())
			.school(schoolId)
			.metadata("invoiceId", invoice.invoiceId().toString())
			.metadata("plan", invoice.planCode())
			.metadata("renewal", renewal)
			.metadata("periodEnd", period.end().toString()));
		this.notices.once(SchoolPlanNotices.PAID, schoolId, "SCHOOL_PLAN_PAYMENT", invoice.invoiceId());
		return new Applied(run.id(), LocalDate.ofInstant(period.start(), zone), LocalDate.ofInstant(period.end(), zone));
	}

	/**
	 * The platform took back a paid invoice (money returned outside the system, D37): the run loses one year. If nothing paid is left it
	 * ends at once (CANCELLED: the school is on the free plan again, no data is touched); otherwise it keeps the shorter period and, if that
	 * is already over, lapses into the grace or ends. A reversal of an invoice applied to another run changes nothing.
	 */
	@Override
	public void reversed(PaidInvoice invoice) {
		UUID schoolId = invoice.subscriberId();
		if (schoolId == null) {
			return;
		}
		SchoolRun run = this.subscriptions.current(schoolId).filter((r) -> r.live() && r.billingManaged()).orElse(null);
		if (run == null || (invoice.subscriptionId() != null && !invoice.subscriptionId().equals(run.id()))) {
			return;
		}
		Instant now = this.clock.instant();
		ZoneId zone = this.countries.schoolZone(schoolId);
		Instant newEnd = PlanPeriods.minusMonths(run.periodEnd(), zone, months(invoice.billingPeriod()));
		boolean ended = !newEnd.isAfter(run.periodStart());
		SubscriptionStatus status;
		Instant end = run.periodEnd();
		Instant grace = run.graceEndsAt();
		if (ended) {
			status = SubscriptionStatus.CANCELLED;
		}
		else {
			end = newEnd;
			grace = newEnd.plus(Duration.ofDays(this.settings.graceDays(schoolId)));
			status = now.isBefore(end) ? SubscriptionStatus.ACTIVE : now.isBefore(grace) ? SubscriptionStatus.PAST_DUE : SubscriptionStatus.EXPIRED;
		}
		this.subscriptions.restore(run.id(), status, end, grace, now);
		this.audit.record(AuditEntry.of("school_billing.reversed", AuditOutcome.SUCCESS)
			.target("subscription", run.id())
			.school(schoolId)
			.metadata("invoiceId", invoice.invoiceId().toString())
			.metadata("status", status.name()));
		if (status == SubscriptionStatus.CANCELLED || status == SubscriptionStatus.EXPIRED) {
			this.notices.once(SchoolPlanNotices.EXPIRED, schoolId, "SCHOOL_PLAN_REVERSAL", invoice.invoiceId());
		}
	}

	private static int months(String billingPeriod) {
		return switch (billingPeriod) {
			case "MONTHLY" -> 1;
			case "TERMLY" -> 4;
			case "HALF_YEARLY" -> 6;
			case "YEARLY" -> 12;
			default -> throw new IllegalStateException("Unknown billing period " + billingPeriod);
		};
	}

}
