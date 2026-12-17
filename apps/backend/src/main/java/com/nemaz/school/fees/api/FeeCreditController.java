package com.nemaz.school.fees.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.fees.application.CreditApplicationService;
import com.nemaz.school.fees.application.CreditReturnService;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationStatus;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationView;
import com.nemaz.school.fees.application.FeeCreditModels.CreditPendingCount;
import com.nemaz.school.fees.application.FeeCreditModels.CreditRejectRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnStatus;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnView;
import com.nemaz.school.fees.application.FeeCreditModels.CreditVoidRequest;
import com.nemaz.school.fees.application.FeeCreditModels.GuardianCreditView;
import com.nemaz.school.fees.application.ReceiptService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A student's credit in use (owner decision D47): applied to a later invoice, or returned to the family outside the system and
 * recorded. A bursar ({@code school.fees.record}) requests a use or records a return; a different holder of
 * {@code school.fees.verify} approves, verifies or rejects it; a different holder of {@code school.fees.void} voids it (the
 * school's single-person mode is the only exception, flagged). Staff read with {@code school.fees.read}. A school the caller cannot
 * see is 404, a member without the permission 403, a school without the feature 403 {@code fee.feature_disabled}. Guardians read
 * their own children's credit at {@code /api/v1/me/fees/credits}.
 */
@RestController
@Tag(name = "fees")
public class FeeCreditController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees";

	private final CreditApplicationService applications;

	private final CreditReturnService returns;

	private final ReceiptService receipts;

	FeeCreditController(CreditApplicationService applications, CreditReturnService returns, ReceiptService receipts) {
		this.applications = applications;
		this.returns = returns;
		this.receipts = receipts;
	}

	// --- applied to a later invoice -------------------------------------------------------------------

	@GetMapping(BASE + "/credit-applications")
	@Operation(operationId = "listFeeCreditApplications", summary = "Uses of students' credit on later invoices, newest first, by status or student (school.fees.read): the approval queue is status=PENDING")
	public CursorPage<CreditApplicationView> listApplications(@PathVariable UUID schoolId,
			@RequestParam(required = false) CreditApplicationStatus status, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.applications.list(CurrentUser.require(), schoolId, status, studentId, cursor, limit);
	}

	@PostMapping(BASE + "/credit-applications")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "requestFeeCreditApplication", summary = "Asks to pay an open invoice of the student from the student's credit (school.fees.record). It stays PENDING (nothing moves) until a second person approves it. 400 fee.amount_invalid; 404 fee.student_not_found, fee.invoice_not_found; 409 fee.invoice_not_payable, fee.credit_insufficient (more than the credit has free), fee.credit_more_than_open; 429 fee.rate_limited")
	public CreditApplicationView requestApplication(@PathVariable UUID schoolId, @Valid @RequestBody CreditApplicationRequest request) {
		return this.applications.request(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/credit-applications/{applicationId}")
	@Operation(operationId = "getFeeCreditApplication", summary = "One use of a student's credit (school.fees.read). 404 fee.credit_application_not_found")
	public CreditApplicationView getApplication(@PathVariable UUID schoolId, @PathVariable UUID applicationId) {
		return this.applications.get(CurrentUser.require(), schoolId, applicationId);
	}

	@PostMapping(BASE + "/credit-applications/{applicationId}/approve")
	@Operation(operationId = "approveFeeCreditApplication", summary = "Approves a PENDING use of credit (school.fees.verify, never the requester unless the school is in single-person mode, which is flagged): the credit pays the invoice (allocations, the credit reduced, the invoice settled). 403 fee.second_person_required; 409 fee.credit_application_state, fee.credit_insufficient, fee.credit_more_than_open, fee.nothing_due, fee.invoice_not_payable; 429 fee.rate_limited")
	public CreditApplicationView approveApplication(@PathVariable UUID schoolId, @PathVariable UUID applicationId) {
		return this.applications.approve(CurrentUser.require(), schoolId, applicationId);
	}

	@PostMapping(BASE + "/credit-applications/{applicationId}/reject")
	@Operation(operationId = "rejectFeeCreditApplication", summary = "Refuses a PENDING use of credit with a reason code (school.fees.verify, never the requester unless in single-person mode). No money moves. 403 fee.second_person_required; 409 fee.credit_application_state")
	public CreditApplicationView rejectApplication(@PathVariable UUID schoolId, @PathVariable UUID applicationId,
			@Valid @RequestBody CreditRejectRequest request) {
		return this.applications.reject(CurrentUser.require(), schoolId, applicationId, request);
	}

	@PostMapping(BASE + "/credit-applications/{applicationId}/void")
	@Operation(operationId = "voidFeeCreditApplication", summary = "Voids an APPLIED use of credit with a reason code (school.fees.void, never the requester unless in single-person mode): negative allocations, the credit restored, the invoice settled again; nothing is deleted. 403 fee.second_person_required; 409 fee.credit_application_state")
	public CreditApplicationView voidApplication(@PathVariable UUID schoolId, @PathVariable UUID applicationId,
			@Valid @RequestBody CreditVoidRequest request) {
		return this.applications.voidApplication(CurrentUser.require(), schoolId, applicationId, request);
	}

	// --- returned to the family -----------------------------------------------------------------------

	@GetMapping(BASE + "/credit-returns")
	@Operation(operationId = "listFeeCreditReturns", summary = "Credit returned to families outside the system, newest first, by status or student (school.fees.read): the verification queue is status=PENDING")
	public CursorPage<CreditReturnView> listReturns(@PathVariable UUID schoolId, @RequestParam(required = false) CreditReturnStatus status,
			@RequestParam(required = false) UUID studentId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.returns.list(CurrentUser.require(), schoolId, status, studentId, cursor, limit);
	}

	@PostMapping(BASE + "/credit-returns")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "recordFeeCreditReturn", summary = "Records money of a student's credit returned to the family outside the system (school.fees.record). It stays PENDING (the credit is not reduced) until a second person verifies it. 400 fee.amount_invalid, fee.returned_on_invalid, fee.reference_invalid, fee.reference_required; 404 fee.student_not_found; 409 fee.credit_insufficient; 429 fee.rate_limited")
	public CreditReturnView recordReturn(@PathVariable UUID schoolId, @Valid @RequestBody CreditReturnRequest request) {
		return this.returns.record(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/credit-returns/{returnId}")
	@Operation(operationId = "getFeeCreditReturn", summary = "One credit return (school.fees.read). 404 fee.credit_return_not_found")
	public CreditReturnView getReturn(@PathVariable UUID schoolId, @PathVariable UUID returnId) {
		return this.returns.get(CurrentUser.require(), schoolId, returnId);
	}

	@PostMapping(BASE + "/credit-returns/{returnId}/verify")
	@Operation(operationId = "verifyFeeCreditReturn", summary = "Verifies a PENDING credit return (school.fees.verify, never the recorder unless in single-person mode, which is flagged): the credit is reduced. 403 fee.second_person_required; 409 fee.credit_return_state, fee.credit_insufficient; 429 fee.rate_limited")
	public CreditReturnView verifyReturn(@PathVariable UUID schoolId, @PathVariable UUID returnId) {
		return this.returns.verify(CurrentUser.require(), schoolId, returnId);
	}

	@PostMapping(BASE + "/credit-returns/{returnId}/reject")
	@Operation(operationId = "rejectFeeCreditReturn", summary = "Refuses a PENDING credit return with a reason code (school.fees.verify, never the recorder unless in single-person mode). The credit is not touched. 403 fee.second_person_required; 409 fee.credit_return_state")
	public CreditReturnView rejectReturn(@PathVariable UUID schoolId, @PathVariable UUID returnId,
			@Valid @RequestBody CreditRejectRequest request) {
		return this.returns.reject(CurrentUser.require(), schoolId, returnId, request);
	}

	@PostMapping(BASE + "/credit-returns/{returnId}/void")
	@Operation(operationId = "voidFeeCreditReturn", summary = "Voids a VERIFIED credit return with a reason code (school.fees.void, never the recorder unless in single-person mode): the credit is restored by a reversal; nothing is deleted. 403 fee.second_person_required; 409 fee.credit_return_state")
	public CreditReturnView voidReturn(@PathVariable UUID schoolId, @PathVariable UUID returnId, @Valid @RequestBody CreditVoidRequest request) {
		return this.returns.voidReturn(CurrentUser.require(), schoolId, returnId, request);
	}

	@GetMapping(BASE + "/credit-pending-count")
	@Operation(operationId = "getFeeCreditPendingCount", summary = "How many uses of credit and credit returns wait for a second person (school.fees.read)")
	public CreditPendingCount pendingCount(@PathVariable UUID schoolId) {
		return this.applications.pendingCount(CurrentUser.require(), schoolId);
	}

	// --- guardians ------------------------------------------------------------------------------------

	@GetMapping("/api/v1/me/fees/credits")
	@Operation(operationId = "listMyChildrenFeeCredits", summary = "The credit of the caller's children per school and currency, with its latest movements (uses on invoices, returns, reversals), optionally of one child. Only through an ACTIVE, unrestricted link with can_view_fees, only schools with the feature; everybody else gets an empty list. No staff, reference or reason")
	public List<GuardianCreditView> myCredits(@RequestParam(required = false) UUID studentId) {
		return this.receipts.myCredits(CurrentUser.require(), studentId);
	}

}
