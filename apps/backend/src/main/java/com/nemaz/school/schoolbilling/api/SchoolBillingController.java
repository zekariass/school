package com.nemaz.school.schoolbilling.api;

import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.BillingView;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.IssuedInvoice;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.PlanChoice;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.Quotes;
import com.nemaz.school.schoolbilling.application.SchoolBillingService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A school's own plan with the platform (M31): what it has, what a year of each plan costs it for its size, the free trial, the
 * yearly invoice and the plan invoices. {@code school.plan.manage}; 404 {@code school.not_found} for whoever cannot see the school,
 * 403 for a member without the permission, 403 {@code school_billing.disabled} while school billing is off for the school. Paying is
 * the payment core's: {@code POST /payments {payableType: PLATFORM_INVOICE, payableId}}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/billing")
@Tag(name = "school-billing")
public class SchoolBillingController {

	private final SchoolBillingService billing;

	SchoolBillingController(SchoolBillingService billing) {
		this.billing = billing;
	}

	@GetMapping
	@Operation(operationId = "getSchoolBilling", summary = """
			The school's plan with the platform (state, plan, dates), its ACTIVE students counted now, the trial, its own discount, the open \
			invoice and whether it can ask for one (blocked: MANAGED_BY_PLATFORM, PAID_AHEAD, NO_PRICE). school.plan.manage; 403 \
			school_billing.disabled""")
	public BillingView get(@PathVariable UUID schoolId) {
		return this.billing.view(CurrentUser.require(), schoolId);
	}

	@GetMapping("/quotes")
	@Operation(operationId = "getSchoolPlanQuotes", summary = """
			What one year of each plan with a price in the school's country costs this school today: its ACTIVE students, the list amount, the \
			volume discount of its size, its own discount and what would be charged, with the lines. school.plan.manage""")
	public Quotes quotes(@PathVariable UUID schoolId) {
		return this.billing.quotes(CurrentUser.require(), schoolId);
	}

	@PostMapping("/trial")
	@Operation(operationId = "startSchoolPlanTrial", summary = """
			Starts the free trial of a plan (once per school, only for a school that never had a plan; school_billing.trial_days). 409 \
			school_billing.trial_unavailable|trial_used|plan_too_small, 422 school_billing.no_price, 429 school_billing.rate_limited. Audited. \
			school.plan.manage""")
	public BillingView startTrial(@PathVariable UUID schoolId, @Valid @RequestBody PlanChoice choice) {
		return this.billing.startTrial(CurrentUser.require(), schoolId, choice);
	}

	@PostMapping("/invoices")
	@Idempotent
	@Operation(operationId = "createSchoolPlanInvoice", summary = """
			The invoice for the next year of the plan at today's price for the school's size (201), or the one already open for that plan at \
			the price it was issued at (200); an open invoice of another plan is replaced. Pay it with POST /payments {payableType: \
			PLATFORM_INVOICE, payableId}. A year ahead at most. 409 school_billing.managed_by_platform|paid_ahead|plan_change_unsupported|\
			plan_too_small|nothing_to_pay, billing.payment_in_progress, 422 school_billing.no_price, 429 school_billing.rate_limited. \
			school.plan.manage""")
	public ResponseEntity<PlatformInvoice> issue(@PathVariable UUID schoolId, @Valid @RequestBody PlanChoice choice) {
		IssuedInvoice issued = this.billing.issueInvoice(CurrentUser.require(), schoolId, choice);
		return ResponseEntity.status(issued.created() ? HttpStatus.CREATED : HttpStatus.OK).body(issued.invoice());
	}

	@GetMapping("/invoices")
	@Operation(operationId = "listSchoolPlanInvoices", summary = "The school's plan invoices, newest first (keyset). school.plan.manage")
	public CursorPage<PlatformInvoice> invoices(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.billing.invoices(CurrentUser.require(), schoolId, cursor, limit);
	}

	@GetMapping("/invoices/{invoiceId}")
	@Operation(operationId = "getSchoolPlanInvoice", summary = """
			One plan invoice of the school (once PAID it is the receipt: number, period, students counted, amounts, paid date, provider). 404 \
			billing.invoice_not_found. school.plan.manage""")
	public PlatformInvoice invoice(@PathVariable UUID schoolId, @PathVariable UUID invoiceId) {
		return this.billing.invoice(CurrentUser.require(), schoolId, invoiceId);
	}

}
