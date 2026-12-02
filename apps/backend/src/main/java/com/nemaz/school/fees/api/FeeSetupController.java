package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.fees.application.FeeModels.FeeItemRequest;
import com.nemaz.school.fees.application.FeeModels.FeeItemUpdate;
import com.nemaz.school.fees.application.FeeModels.FeeItemView;
import com.nemaz.school.fees.application.FeeModels.FeeStructureRequest;
import com.nemaz.school.fees.application.FeeModels.FeeStructureUpdate;
import com.nemaz.school.fees.application.FeeModels.FeeStructureView;
import com.nemaz.school.fees.application.FeeModels.PaymentPlanRequest;
import com.nemaz.school.fees.application.FeeModels.PaymentPlanUpdate;
import com.nemaz.school.fees.application.FeeModels.PaymentPlanView;
import com.nemaz.school.fees.application.FeeModels.StructureStatus;
import com.nemaz.school.fees.application.FeeSetupService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The fee set-up of a school: items, structures, payment plans. School-scoped: 404 {@code school.not_found} for callers who cannot
 * see the school, 403 for members without {@code school.fees.read} (reads) or {@code school.fees.manage} (writes), 403
 * {@code fee.feature_disabled} while the school does not have the {@code fees} feature.
 */
@RestController
@Tag(name = "fees")
public class FeeSetupController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees";

	private final FeeSetupService setup;

	FeeSetupController(FeeSetupService setup) {
		this.setup = setup;
	}

	// --- items ----------------------------------------------------------------------------------------

	@GetMapping(BASE + "/items")
	@Operation(operationId = "listFeeItems", summary = "The school's fee items, newest first (school.fees.read); active filters retired items")
	public CursorPage<FeeItemView> listItems(@PathVariable UUID schoolId, @RequestParam(required = false) Boolean active,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.setup.listItems(CurrentUser.require(), schoolId, active, cursor, limit);
	}

	@PostMapping(BASE + "/items")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createFeeItem", summary = "Adds a fee item (school.fees.manage). The amount is in minor units of the school's currency (its country's). 400 fee.name_required, fee.amount_invalid, fee.year_invalid, fee.period_invalid")
	public FeeItemView createItem(@PathVariable UUID schoolId, @Valid @RequestBody FeeItemRequest request) {
		return this.setup.createItem(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/items/{itemId}")
	@Operation(operationId = "getFeeItem", summary = "One fee item (school.fees.read). 404 fee.item_not_found")
	public FeeItemView getItem(@PathVariable UUID schoolId, @PathVariable UUID itemId) {
		return this.setup.getItem(CurrentUser.require(), schoolId, itemId);
	}

	@PatchMapping(BASE + "/items/{itemId}")
	@Operation(operationId = "updateFeeItem", summary = "Renames, re-prices or retires a fee item (school.fees.manage). Invoices already issued keep their amounts")
	public FeeItemView updateItem(@PathVariable UUID schoolId, @PathVariable UUID itemId, @Valid @RequestBody FeeItemUpdate request) {
		return this.setup.updateItem(CurrentUser.require(), schoolId, itemId, request);
	}

	// --- structures -----------------------------------------------------------------------------------

	@GetMapping(BASE + "/structures")
	@Operation(operationId = "listFeeStructures", summary = "The school's fee structures with their items, newest first (school.fees.read)")
	public CursorPage<FeeStructureView> listStructures(@PathVariable UUID schoolId, @RequestParam(required = false) UUID academicYearId,
			@RequestParam(required = false) StructureStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.setup.listStructures(CurrentUser.require(), schoolId, academicYearId, status, cursor, limit);
	}

	@PostMapping(BASE + "/structures")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createFeeStructure", summary = "Creates a DRAFT fee structure of one academic year, optionally for one grade and campus, with its items and their billing cycles (school.fees.manage). 400 fee.year_invalid, fee.grade_invalid, fee.campus_invalid, fee.items_duplicate, 404 fee.item_not_found, 409 fee.item_inactive")
	public FeeStructureView createStructure(@PathVariable UUID schoolId, @Valid @RequestBody FeeStructureRequest request) {
		return this.setup.createStructure(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/structures/{structureId}")
	@Operation(operationId = "getFeeStructure", summary = "One fee structure with its items (school.fees.read). 404 fee.structure_not_found")
	public FeeStructureView getStructure(@PathVariable UUID schoolId, @PathVariable UUID structureId) {
		return this.setup.getStructure(CurrentUser.require(), schoolId, structureId);
	}

	@PatchMapping(BASE + "/structures/{structureId}")
	@Operation(operationId = "updateFeeStructure", summary = "Renames a structure or replaces its items (school.fees.manage); the items only while it is DRAFT (409 fee.structure_not_draft)")
	public FeeStructureView updateStructure(@PathVariable UUID schoolId, @PathVariable UUID structureId,
			@Valid @RequestBody FeeStructureUpdate request) {
		return this.setup.updateStructure(CurrentUser.require(), schoolId, structureId, request);
	}

	@PostMapping(BASE + "/structures/{structureId}/activate")
	@Operation(operationId = "activateFeeStructure", summary = "DRAFT to ACTIVE (school.fees.manage): assignments, schedules and runs need an ACTIVE structure. 409 fee.structure_not_draft, fee.structure_empty")
	public FeeStructureView activateStructure(@PathVariable UUID schoolId, @PathVariable UUID structureId) {
		return this.setup.activateStructure(CurrentUser.require(), schoolId, structureId);
	}

	@PostMapping(BASE + "/structures/{structureId}/archive")
	@Operation(operationId = "archiveFeeStructure", summary = "Retires a structure (school.fees.manage); refused while a live schedule uses it (409 fee.structure_in_use). Assignments and invoices stay")
	public FeeStructureView archiveStructure(@PathVariable UUID schoolId, @PathVariable UUID structureId) {
		return this.setup.archiveStructure(CurrentUser.require(), schoolId, structureId);
	}

	// --- payment plans --------------------------------------------------------------------------------

	@GetMapping(BASE + "/payment-plans")
	@Operation(operationId = "listPaymentPlans", summary = "The school's payment plans (instalments within one invoice), newest first (school.fees.read)")
	public CursorPage<PaymentPlanView> listPlans(@PathVariable UUID schoolId, @RequestParam(required = false) Boolean active,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.setup.listPlans(CurrentUser.require(), schoolId, active, cursor, limit);
	}

	@PostMapping(BASE + "/payment-plans")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createPaymentPlan", summary = "Creates a payment plan of 1 to 12 instalments whose shares add up to 10,000 basis points (school.fees.manage). 400 fee.plan_invalid")
	public PaymentPlanView createPlan(@PathVariable UUID schoolId, @Valid @RequestBody PaymentPlanRequest request) {
		return this.setup.createPlan(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/payment-plans/{planId}")
	@Operation(operationId = "getPaymentPlan", summary = "One payment plan (school.fees.read). 404 fee.plan_not_found")
	public PaymentPlanView getPlan(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		return this.setup.getPlan(CurrentUser.require(), schoolId, planId);
	}

	@PatchMapping(BASE + "/payment-plans/{planId}")
	@Operation(operationId = "updatePaymentPlan", summary = "Renames or retires a payment plan (school.fees.manage); its instalments cannot change (create a new plan)")
	public PaymentPlanView updatePlan(@PathVariable UUID schoolId, @PathVariable UUID planId, @Valid @RequestBody PaymentPlanUpdate request) {
		return this.setup.updatePlan(CurrentUser.require(), schoolId, planId, request);
	}

}
