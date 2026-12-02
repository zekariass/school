package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.fees.application.FeeAssignmentService;
import com.nemaz.school.fees.application.FeeModels.AssignmentRequest;
import com.nemaz.school.fees.application.FeeModels.AssignmentStatus;
import com.nemaz.school.fees.application.FeeModels.AssignmentView;
import com.nemaz.school.fees.application.FeeModels.BulkAssignmentRequest;
import com.nemaz.school.fees.application.FeeModels.BulkAssignmentResult;
import com.nemaz.school.fees.application.FeeModels.DiscountRequest;
import com.nemaz.school.fees.application.FeeModels.DiscountView;
import com.nemaz.school.fees.application.FeeModels.OptionalItemsRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Who is charged what: assignments of a structure to students (one ACTIVE per student and year, by hand or in bulk) and discounts
 * (a percent or fixed amount with a reason code only). Staff only: {@code school.fees.read} to look, {@code school.fees.manage} to
 * change; teachers, students and guardians never reach it.
 */
@RestController
@Tag(name = "fees")
public class FeeAssignmentController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees";

	private final FeeAssignmentService assignments;

	FeeAssignmentController(FeeAssignmentService assignments) {
		this.assignments = assignments;
	}

	@GetMapping(BASE + "/assignments")
	@Operation(operationId = "listFeeAssignments", summary = "Fee assignments, newest first, optionally of one student, structure or status (school.fees.read)")
	public CursorPage<AssignmentView> list(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) UUID feeStructureId, @RequestParam(required = false) AssignmentStatus status,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.assignments.list(CurrentUser.require(), schoolId, studentId, feeStructureId, status, cursor, limit);
	}

	@PostMapping(BASE + "/assignments")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createFeeAssignment", summary = "Assigns an ACTIVE structure to an ACTIVE student for the structure's year (school.fees.manage). 404 fee.student_not_found, 409 fee.structure_not_active, fee.assignment_exists, fee.plan_inactive, 400 fee.optional_item_invalid")
	public AssignmentView create(@PathVariable UUID schoolId, @Valid @RequestBody AssignmentRequest request) {
		return this.assignments.assign(CurrentUser.require(), schoolId, request);
	}

	@PostMapping(BASE + "/assignments/bulk")
	@Operation(operationId = "bulkAssignFeeStructure", summary = "Assigns the structure to every ACTIVE student of a grade or class that has no ACTIVE assignment for the year (school.fees.manage); students already assigned are counted, not changed. 400 fee.bulk_target_invalid, fee.grade_invalid")
	public BulkAssignmentResult bulk(@PathVariable UUID schoolId, @Valid @RequestBody BulkAssignmentRequest request) {
		return this.assignments.assignBulk(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/assignments/{assignmentId}")
	@Operation(operationId = "getFeeAssignment", summary = "One fee assignment (school.fees.read). 404 fee.assignment_not_found")
	public AssignmentView get(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.assignments.get(CurrentUser.require(), schoolId, assignmentId);
	}

	@PutMapping(BASE + "/assignments/{assignmentId}/optional-items")
	@Operation(operationId = "setFeeAssignmentOptionalItems", summary = "Replaces the optional structure items (transport, meals) the student takes (school.fees.manage); invoices already issued are not touched. 409 fee.assignment_ended, 400 fee.optional_item_invalid")
	public AssignmentView setOptionalItems(@PathVariable UUID schoolId, @PathVariable UUID assignmentId,
			@Valid @RequestBody OptionalItemsRequest request) {
		return this.assignments.setOptionalItems(CurrentUser.require(), schoolId, assignmentId, request);
	}

	@PostMapping(BASE + "/assignments/{assignmentId}/end")
	@Operation(operationId = "endFeeAssignment", summary = "Ends an assignment (school.fees.manage): the student is not billed by later runs; issued invoices stay. Idempotent")
	public AssignmentView end(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.assignments.end(CurrentUser.require(), schoolId, assignmentId);
	}

	@GetMapping(BASE + "/discounts")
	@Operation(operationId = "listFeeDiscounts", summary = "Discounts, newest first, optionally of one student or status ACTIVE or ENDED (school.fees.read). The reason code is shown to finance staff only")
	public CursorPage<DiscountView> listDiscounts(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) String status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.assignments.listDiscounts(CurrentUser.require(), schoolId, studentId, status, cursor, limit);
	}

	@PostMapping(BASE + "/discounts")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createFeeDiscount", summary = "Gives a student a PERCENT or FIXED discount with a reason code, on one fee item or on every line (school.fees.manage); the creator is the approver. 400 fee.discount_invalid, 404 fee.student_not_found, fee.item_not_found")
	public DiscountView createDiscount(@PathVariable UUID schoolId, @Valid @RequestBody DiscountRequest request) {
		return this.assignments.createDiscount(CurrentUser.require(), schoolId, request);
	}

	@PostMapping(BASE + "/discounts/{discountId}/end")
	@Operation(operationId = "endFeeDiscount", summary = "Ends a discount (school.fees.manage): later invoices are not reduced by it. Idempotent")
	public DiscountView endDiscount(@PathVariable UUID schoolId, @PathVariable UUID discountId) {
		return this.assignments.endDiscount(CurrentUser.require(), schoolId, discountId);
	}

}
