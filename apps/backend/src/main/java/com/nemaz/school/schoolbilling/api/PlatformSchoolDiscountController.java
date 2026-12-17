package com.nemaz.school.schoolbilling.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.CreateDiscountRequest;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.DiscountView;
import com.nemaz.school.schoolbilling.application.SchoolDiscountService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-school discounts on the platform's plans (M31), for platform billing people ({@code platform.billing.manage} at platform scope:
 * platform administrators only). A discount is a percentage with a reason code, applies to invoices issued while it is in force, and
 * is revoked, never edited. The size tiers of a price (volume discounts) are part of the price list ({@code /platform/billing/plans}).
 */
@RestController
@RequestMapping("/api/v1/platform/billing")
@Tag(name = "platform-billing")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_BILLING_MANAGE + "')")
public class PlatformSchoolDiscountController {

	private final SchoolDiscountService discounts;

	PlatformSchoolDiscountController(SchoolDiscountService discounts) {
		this.discounts = discounts;
	}

	@GetMapping("/school-discounts")
	@Operation(operationId = "listCurrentSchoolDiscounts", summary = "Every school discount that is in force or starts later, newest first (keyset). platform.billing.manage")
	public CursorPage<DiscountView> current(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.discounts.current(cursor, limit);
	}

	@GetMapping("/schools/{schoolId}/discounts")
	@Operation(operationId = "listSchoolDiscounts", summary = "A school's discounts, the history included, newest first. 404 school.not_found. platform.billing.manage")
	public List<DiscountView> forSchool(@PathVariable UUID schoolId) {
		return this.discounts.forSchool(schoolId);
	}

	@PostMapping("/schools/{schoolId}/discounts")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createSchoolDiscount", summary = """
			Gives a school a percentage off its plan from a day (default today in the school's zone) until a day or until revoked. It applies \
			to invoices issued while it is in force, never to one already issued. 400 school_billing.discount_in_past|discount_window_invalid, \
			404 school.not_found, 409 school_billing.discount_overlaps. Audited (the note is not). platform.billing.manage""")
	public DiscountView create(@PathVariable UUID schoolId, @Valid @RequestBody CreateDiscountRequest request) {
		return this.discounts.create(CurrentUser.require(), schoolId, request);
	}

	@PostMapping("/schools/{schoolId}/discounts/{discountId}/revoke")
	@Operation(operationId = "revokeSchoolDiscount", summary = """
			Revokes a school discount: from now on no new invoice gets it (invoices issued with it keep it). 404 \
			school_billing.discount_not_found, 409 school_billing.discount_revoked. Audited. platform.billing.manage""")
	public DiscountView revoke(@PathVariable UUID schoolId, @PathVariable UUID discountId) {
		return this.discounts.revoke(CurrentUser.require(), schoolId, discountId);
	}

}
