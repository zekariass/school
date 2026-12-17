package com.nemaz.school.schoolbilling.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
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
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.BillingView;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.Block;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.DiscountSummary;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.DiscountView;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.IssuedInvoice;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.PlanChoice;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.PlanQuote;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.PlanState;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.PriceLine;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.Quotes;
import com.nemaz.school.subscriptions.PlanInfo;
import com.nemaz.school.subscriptions.PlanPricing;
import com.nemaz.school.subscriptions.SchoolPriceQuote;
import com.nemaz.school.subscriptions.SchoolSubscriptions;
import com.nemaz.school.subscriptions.SchoolSubscriptions.SchoolRun;
import com.nemaz.school.subscriptions.SubscriptionService;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A school's own plan with the platform (M31), for its plan managers ({@code school.plan.manage}; 404 for whoever cannot see the
 * school, 403 for a member without it, 403 {@code school_billing.disabled} while the switch is off for the school).
 * <ul>
 * <li><b>Size:</b> the price is for the school's ACTIVE students counted at that moment ({@link SchoolStudentCount}); the invoice keeps
 * the count and the breakdown it was issued with, so a school that grows or shrinks pays the new size on its next invoice.</li>
 * <li><b>Trial:</b> once per school and only for a school that never had any plan row ({@code school_billing.trial_days}, 0 = none),
 * of a plan that has a price in its country and fits its size.</li>
 * <li><b>Invoice:</b> one open invoice per school; asking again for the same plan answers it (same price, same number); asking for
 * another plan voids the open one first unless money for it may still arrive. A year at most ahead; the plan of a paid year in force
 * is not changed (that would need proration); a plan assigned by hand blocks billing while it lasts.</li>
 * </ul>
 * Every mutation takes the school's billing lock first ({@link SchoolBillingLock}), the order the settlement uses.
 */
@Service
@Transactional
public class SchoolBillingService {

	static final String SUBSCRIBER_TYPE = "SCHOOL";

	private static final String RATE = "school-billing";

	private static final int PER_HOUR = 30;

	private static final String RATE_CODE = "school_billing.rate_limited";

	private final SchoolGate gate;

	private final SchoolBillingSettings settings;

	private final SchoolBillingLock lock;

	private final SchoolStudentCount students;

	private final SchoolDiscountService discounts;

	private final SchoolSubscriptions subscriptions;

	private final SubscriptionService plans;

	private final PlanPricing pricing;

	private final PlatformInvoices invoices;

	private final CountryResolver countries;

	private final TenantDirectory tenants;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	SchoolBillingService(SchoolGate gate, SchoolBillingSettings settings, SchoolBillingLock lock, SchoolStudentCount students,
			SchoolDiscountService discounts, SchoolSubscriptions subscriptions, SubscriptionService plans, PlanPricing pricing, PlatformInvoices invoices,
			CountryResolver countries, TenantDirectory tenants, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.gate = gate;
		this.settings = settings;
		this.lock = lock;
		this.students = students;
		this.discounts = discounts;
		this.subscriptions = subscriptions;
		this.plans = plans;
		this.pricing = pricing;
		this.invoices = invoices;
		this.countries = countries;
		this.tenants = tenants;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- reads -------------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public BillingView view(CurrentUser user, UUID schoolId) {
		requireManager(user, schoolId);
		Instant now = this.clock.instant();
		SchoolRun run = this.subscriptions.current(schoolId).orElse(null);
		int count = this.students.active(schoolId);
		Optional<DiscountView> discount = this.discounts.inForce(schoolId);
		String country = country(schoolId);
		boolean priced = anyPrice(country, now, count, discount);
		Block block = blockFor(run, now, priced, schoolId);
		int trialDays = this.settings.trialDays(schoolId);
		boolean trialAvailable = trialDays > 0 && priced && !this.subscriptions.everSubscribed(schoolId);
		String planName = (run != null) ? planName(user, run.planCode()) : null;
		return new BillingView(state(run, now), (run != null) ? run.planCode() : null, planName, (run != null) ? run.periodStart() : null,
				(run != null) ? run.periodEnd() : null, (run != null && run.billingManaged() && !run.trial()) ? run.graceEndsAt() : null,
				(run != null) ? run.trialEndsAt() : null, count, trialAvailable, trialDays, this.settings.graceDays(schoolId),
				this.settings.invoiceValidDays(schoolId), block == null, block,
				discount.map((d) -> new DiscountSummary(d.percentBasisPoints(), d.reasonCode().name(), d.startsOn(), d.endsOn())).orElse(null),
				this.invoices.open(SUBSCRIBER_TYPE, schoolId).orElse(null), this.countries.schoolZone(schoolId).getId());
	}

	/** What a year of every plan the school could buy costs it today, for its size and with its discount. */
	@Transactional(readOnly = true)
	public Quotes quotes(CurrentUser user, UUID schoolId) {
		requireManager(user, schoolId);
		Instant now = this.clock.instant();
		int count = this.students.active(schoolId);
		int discountBp = this.discounts.inForce(schoolId).map(DiscountView::percentBasisPoints).orElse(0);
		String country = country(schoolId);
		SchoolRun run = this.subscriptions.current(schoolId).orElse(null);
		String currentPlan = (run != null && run.inForce(now)) ? run.planCode() : null;
		List<PlanQuote> quotes = new ArrayList<>();
		for (PlanInfo plan : this.plans.schoolPlans(user.locale())) {
			this.pricing.quoteForSchool(plan.code(), country, now, count, discountBp)
				.ifPresent((q) -> quotes.add(quote(plan.name(), q, plan.code().equals(currentPlan))));
		}
		return new Quotes(count, quotes);
	}

	@Transactional(readOnly = true)
	public CursorPage<PlatformInvoice> invoices(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		requireManager(user, schoolId);
		return this.invoices.list(SUBSCRIBER_TYPE, schoolId, cursor, limit);
	}

	/** One of the school's plan invoices (a paid one is the receipt); anybody else's is 404 {@code billing.invoice_not_found}. */
	@Transactional(readOnly = true)
	public PlatformInvoice invoice(CurrentUser user, UUID schoolId, UUID invoiceId) {
		requireManager(user, schoolId);
		return this.invoices.find(invoiceId, SUBSCRIBER_TYPE, schoolId).orElseThrow(() -> ApiException.notFound("billing.invoice_not_found"));
	}

	// --- the trial ---------------------------------------------------------------------------------------------------

	public BillingView startTrial(CurrentUser user, UUID schoolId, PlanChoice choice) {
		requireManager(user, schoolId);
		this.limiter.consume(RATE, user.userId().toString(), PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		this.lock.lock(schoolId);
		Instant now = this.clock.instant();
		int days = this.settings.trialDays(schoolId);
		if (days <= 0) {
			throw ApiException.conflict("school_billing.trial_unavailable");
		}
		if (this.subscriptions.everSubscribed(schoolId)) {
			throw ApiException.conflict("school_billing.trial_used");
		}
		int count = this.students.active(schoolId);
		SchoolPriceQuote quote = this.pricing.quoteForSchool(choice.planCode(), country(schoolId), now, count, 0)
			.orElseThrow(() -> ApiException.unprocessable("school_billing.no_price"));
		if (!quote.fits()) {
			throw ApiException.conflict("school_billing.plan_too_small");
		}
		Instant end = now.plus(Duration.ofDays(days));
		SchoolRun run = this.subscriptions.startTrial(schoolId, quote.price().planId(), now, end);
		this.audit.record(AuditEntry.of("school_billing.trial_start", AuditOutcome.SUCCESS)
			.target("subscription", run.id())
			.school(schoolId)
			.metadata("plan", quote.price().planCode())
			.metadata("days", days)
			.metadata("studentCount", count)
			.metadata("endsAt", end.toString()));
		return view(user, schoolId);
	}

	// --- invoices ----------------------------------------------------------------------------------------------------

	/** The open invoice of the plan if there is one, else a new one for the next year at today's price and size. */
	public IssuedInvoice issueInvoice(CurrentUser user, UUID schoolId, PlanChoice choice) {
		requireManager(user, schoolId);
		this.limiter.consume(RATE, user.userId().toString(), PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		this.lock.lock(schoolId);
		Instant now = this.clock.instant();
		LocalDate todayUtc = LocalDate.ofInstant(now, ZoneOffset.UTC);
		Optional<PlatformInvoice> open = this.invoices.open(SUBSCRIBER_TYPE, schoolId);
		if (open.isPresent()) {
			boolean stale = open.get().dueDate().isBefore(todayUtc);
			if (!stale && open.get().planCode().equals(choice.planCode())) {
				return new IssuedInvoice(open.get(), false);
			}
			// past its last valid day (the hourly job has not voided it yet) or for another plan: replaced, unless money for it may still
			// arrive (a checkout open at the provider, or a confirmed payment that is not settled yet)
			if (this.invoices.paymentInProgress(open.get().id())) {
				throw ApiException.conflict("billing.payment_in_progress");
			}
			this.invoices.voidOpen(SUBSCRIBER_TYPE, schoolId, stale ? "EXPIRED" : "REPLACED");
		}
		int count = this.students.active(schoolId);
		Optional<DiscountView> discount = this.discounts.inForce(schoolId);
		SchoolPriceQuote quote = this.pricing.quoteForSchool(choice.planCode(), country(schoolId), now, count,
				discount.map(DiscountView::percentBasisPoints).orElse(0))
			.orElseThrow(() -> ApiException.unprocessable("school_billing.no_price"));
		SchoolRun run = this.subscriptions.current(schoolId).orElse(null);
		if (run != null && run.live() && !run.billingManaged() && run.inForce(now)) {
			throw ApiException.conflict("school_billing.managed_by_platform");
		}
		ZoneId zone = this.countries.schoolZone(schoolId);
		if (PlanPeriods.inForce(run, now) && run.periodEnd().isAfter(PlanPeriods.plusMonths(now, zone, quote.price().periodMonths()))) {
			throw ApiException.conflict("school_billing.paid_ahead");
		}
		if (PlanPeriods.inForce(run, now) && run.status() == SubscriptionStatus.ACTIVE && now.isBefore(run.periodEnd())
				&& !run.planCode().equals(choice.planCode())) {
			// a paid year in force keeps its plan: changing it mid-year would need proration (a follow-up)
			throw ApiException.conflict("school_billing.plan_change_unsupported");
		}
		if (!quote.fits()) {
			throw ApiException.conflict("school_billing.plan_too_small");
		}
		if (quote.price().amountMinor() <= 0) {
			// a 100 % discount: nothing to collect; the platform assigns the plan by hand instead
			throw ApiException.conflict("school_billing.nothing_to_pay");
		}
		PlanPeriods.Period period = PlanPeriods.next(run, now, zone, quote.price().periodMonths(), this.settings.graceDays(schoolId));
		LocalDate due = todayUtc.plusDays(this.settings.invoiceValidDays(schoolId));
		var b = quote.breakdown();
		PlatformInvoice invoice = this.invoices.issue(SUBSCRIBER_TYPE, schoolId, quote.price(), LocalDate.ofInstant(period.start(), zone),
				LocalDate.ofInstant(period.end(), zone), due, new PlatformInvoices.Sizing(b.students(), b.mode().name(), b.sizeDiscountMinor(),
						b.schoolDiscountMinor(), discount.map(DiscountView::id).orElse(null), discount.map(DiscountView::percentBasisPoints).orElse(null)));
		return new IssuedInvoice(invoice, true);
	}

	// --- helpers -----------------------------------------------------------------------------------------------------

	/** 404 for whoever cannot see the school, 403 without the permission, 403 {@code school_billing.disabled} while it is off. */
	void requireManager(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_PLAN_MANAGE);
		if (!this.settings.enabled(schoolId)) {
			throw ApiException.forbidden("school_billing.disabled");
		}
	}

	static PlanState state(SchoolRun run, Instant now) {
		if (run == null) {
			return PlanState.NONE;
		}
		if (!run.billingManaged()) {
			return run.inForce(now) ? PlanState.MANUAL : PlanState.NONE;
		}
		if (!run.inForce(now)) {
			return PlanState.EXPIRED;
		}
		if (run.trial()) {
			return PlanState.TRIALING;
		}
		return now.isBefore(run.periodEnd()) ? PlanState.ACTIVE : PlanState.GRACE;
	}

	private Block blockFor(SchoolRun run, Instant now, boolean priced, UUID schoolId) {
		if (run != null && !run.billingManaged() && run.inForce(now)) {
			return Block.MANAGED_BY_PLATFORM;
		}
		if (!priced) {
			return Block.NO_PRICE;
		}
		if (PlanPeriods.inForce(run, now) && run.periodEnd().isAfter(PlanPeriods.plusMonths(now, this.countries.schoolZone(schoolId), 12))) {
			return Block.PAID_AHEAD;
		}
		return null;
	}

	private boolean anyPrice(String country, Instant now, int count, Optional<DiscountView> discount) {
		int bp = discount.map(DiscountView::percentBasisPoints).orElse(0);
		return this.plans.schoolPlans(java.util.Locale.ROOT).stream()
			.anyMatch((p) -> this.pricing.quoteForSchool(p.code(), country, now, count, bp).isPresent());
	}

	private String planName(CurrentUser user, String code) {
		return this.plans.schoolPlans(user.locale()).stream().filter((p) -> p.code().equals(code)).map(PlanInfo::name).findFirst().orElse(code);
	}

	private String country(UUID schoolId) {
		return this.countries.forSchool(schoolId).code();
	}

	static PlanQuote quote(String name, SchoolPriceQuote q, boolean current) {
		var b = q.breakdown();
		return new PlanQuote(q.price().planCode(), name, q.price().billingPeriod(), q.price().currencyCode(), b.mode().name(), b.students(),
				b.listAmountMinor(), b.sizeDiscountMinor(), b.schoolDiscountBp(), b.schoolDiscountMinor(), b.amountMinor(), q.maxStudents(), q.fits(),
				current, b.lines()
					.stream()
					.map((l) -> new PriceLine(l.minStudents(), l.maxStudents(), l.students(), l.unitAmountMinor(), l.discountBp(), l.subtotalMinor(),
							l.discountMinor()))
					.toList());
	}

	/** The school's name and slug (the notices' link), when it exists. */
	Optional<TenantDirectory.SchoolRef> school(UUID schoolId) {
		return this.tenants.school(schoolId);
	}

}
