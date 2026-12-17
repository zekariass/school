package com.nemaz.school.subscriptions.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.subscriptions.application.PlanPriceModels.CreatePlanPriceRequest;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanPriceList;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanPriceView;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanSummary;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanUpdateRequest;
import com.nemaz.school.subscriptions.application.PlanPriceModels.RetirePlanPriceRequest;
import com.nemaz.school.subscriptions.application.PlanPriceService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's plans and their prices per country (platform administrators). Prices are versioned data: a new version with an
 * effective date, a promotion, a retirement; nothing is edited or deleted, and nothing already issued changes.
 */
@RestController
@RequestMapping("/api/v1/platform/billing/plans")
@Tag(name = "platform-billing")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_BILLING_MANAGE + "')")
public class PlanPriceController {

	private final PlanPriceService prices;

	PlanPriceController(PlanPriceService prices) {
		this.prices = prices;
	}

	@GetMapping
	@Operation(operationId = "listBillingPlans", summary = "Every plan (school and tutor) with its billing period and whether it can be bought. platform.billing.manage")
	public List<PlanSummary> plans() {
		return this.prices.plans();
	}

	@PatchMapping("/{planCode}")
	@Operation(operationId = "updateBillingPlan", summary = """
			Change a plan's billing period (a tutor plan is MONTHLY, HALF_YEARLY or YEARLY: 400 billing.period_not_supported) and whether it can be bought \
			(active=false: no new subscription or invoice, what was issued stays payable). A price is for the billing period the plan had when it was added: after the period changes the old prices are no longer quoted and each country needs a new price. 404 billing.plan_not_found. Audited. platform.billing.manage""")
	public PlanSummary updatePlan(@PathVariable String planCode, @Valid @RequestBody PlanUpdateRequest request) {
		return this.prices.updatePlan(CurrentUser.require(), planCode, request);
	}

	@GetMapping("/{planCode}/prices")
	@Operation(operationId = "listPlanPrices", summary = """
			Every version of the plan's prices (optionally of one country), the history included, with where each is in time \
			(SCHEDULED, CURRENT, SUPERSEDED, EXPIRED, RETIRED). 404 billing.plan_not_found. platform.billing.manage""")
	public PlanPriceList list(@PathVariable String planCode, @RequestParam(required = false) String countryCode) {
		return this.prices.prices(planCode, countryCode);
	}

	@PostMapping("/{planCode}/prices")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createPlanPrice", summary = """
			Add a price version for a plan in a country: a STANDARD price (a change of the price; it must start after the country's latest \
			standard price) or a PROMOTION (needs an end, the standard price's currency, an amount not above it, no overlap). It applies from \
			effectiveFrom (default now, never in the past) to new quotes only: invoices already issued keep their price. 400 \
			billing.amount_invalid|country_invalid|currency_invalid|effective_in_past|effective_too_far|window_invalid|promotion_not_lower, \
			409 billing.price_not_newer|no_standard_price|promotion_currency_mismatch|promotion_overlaps, 422 billing.currency_not_collectable (no enabled payment provider of the country collects the currency). Audited. platform.billing.manage""")
	public PlanPriceView create(@PathVariable String planCode, @Valid @RequestBody CreatePlanPriceRequest request) {
		return this.prices.create(CurrentUser.require(), planCode, request);
	}

	@PostMapping("/{planCode}/prices/{priceId}/retire")
	@Operation(operationId = "retirePlanPrice", summary = """
			Stop offering a price version from a date (default now). Retiring the standard price in force means the country cannot be \
			subscribed (renewals included) until a newer standard price is added; an invoice already issued stays payable. 404 \
			billing.price_not_found, 409 billing.price_retired. Audited. platform.billing.manage""")
	public PlanPriceView retire(@PathVariable String planCode, @PathVariable UUID priceId, @RequestBody(required = false) RetirePlanPriceRequest request) {
		return this.prices.retire(CurrentUser.require(), planCode, priceId, request);
	}

}
