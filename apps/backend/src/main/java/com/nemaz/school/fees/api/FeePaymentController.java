package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.fees.application.FeePaymentModels.CreditView;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentRequest;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentView;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptView;
import com.nemaz.school.fees.application.FeePaymentModels.RejectRequest;
import com.nemaz.school.fees.application.FeePaymentModels.VoidRequest;
import com.nemaz.school.fees.application.ManualPaymentService;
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
 * The bursar's desk and the finance manager's checks (M31b): cash, cheques and deposit slips recorded by
 * {@code school.fees.record}, verified or rejected by a different holder of {@code school.fees.verify}, voided by a different
 * holder of {@code school.fees.void} (the school's single-person mode is the only exception, flagged); receipts and a student's
 * credit for {@code school.fees.read}. A school the caller cannot see is 404, a member without the permission 403, a school without
 * the feature 403 {@code fee.feature_disabled}.
 */
@RestController
@Tag(name = "fees")
public class FeePaymentController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees";

	private final ManualPaymentService manual;

	private final ReceiptService receipts;

	FeePaymentController(ManualPaymentService manual, ReceiptService receipts) {
		this.manual = manual;
		this.receipts = receipts;
	}

	@GetMapping(BASE + "/manual-payments")
	@Operation(operationId = "listFeeManualPayments", summary = "Cash, cheques and deposit slips recorded at the school, newest first, by status, student or cash session (school.fees.read): the verification queue is status=PENDING")
	public CursorPage<ManualPaymentView> list(@PathVariable UUID schoolId, @RequestParam(required = false) ManualPaymentStatus status,
			@RequestParam(required = false) UUID studentId, @RequestParam(required = false) UUID cashSessionId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.manual.list(CurrentUser.require(), schoolId, status, studentId, cashSessionId, cursor, limit);
	}

	@PostMapping(BASE + "/manual-payments")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "recordFeeManualPayment", summary = "Records cash, a cheque or a deposit slip (school.fees.record). It stays PENDING (nothing allocated, no receipt) until a second person verifies it, except cash below the school's fees.cash.approval_threshold_minor recorded into a cash session the caller opened today, within fees.cash.session_at_once_limit_minor (both 0 = off by default), which is VERIFIED and receipted at once (verificationMode CASH_SESSION). Cash joins the caller's open cash session. 400 fee.amount_invalid, fee.received_on_invalid, fee.reference_invalid; 404 fee.student_not_found, fee.invoice_not_found; 409 fee.invoice_not_payable, fee.amount_exceeds_balance (more than is open: set allowCredit); 429 fee.rate_limited")
	public ManualPaymentView record(@PathVariable UUID schoolId, @Valid @RequestBody ManualPaymentRequest request) {
		return this.manual.record(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/manual-payments/{paymentId}")
	@Operation(operationId = "getFeeManualPayment", summary = "One manual payment (school.fees.read). 404 fee.manual_payment_not_found")
	public ManualPaymentView get(@PathVariable UUID schoolId, @PathVariable UUID paymentId) {
		return this.manual.get(CurrentUser.require(), schoolId, paymentId);
	}

	@PostMapping(BASE + "/manual-payments/{paymentId}/verify")
	@Operation(operationId = "verifyFeeManualPayment", summary = "Verifies a PENDING manual payment (school.fees.verify, never the recorder unless the school is in single-person mode, which is flagged): allocates it, keeps any rest as a credit and issues the receipt. 403 fee.second_person_required; 409 fee.manual_payment_state; 429 fee.rate_limited")
	public ManualPaymentView verify(@PathVariable UUID schoolId, @PathVariable UUID paymentId) {
		return this.manual.verify(CurrentUser.require(), schoolId, paymentId);
	}

	@PostMapping(BASE + "/manual-payments/{paymentId}/reject")
	@Operation(operationId = "rejectFeeManualPayment", summary = "Refuses a PENDING manual payment with a reason code (school.fees.verify, never the recorder unless in single-person mode). No money moves. 403 fee.second_person_required; 409 fee.manual_payment_state")
	public ManualPaymentView reject(@PathVariable UUID schoolId, @PathVariable UUID paymentId, @Valid @RequestBody RejectRequest request) {
		return this.manual.reject(CurrentUser.require(), schoolId, paymentId, request);
	}

	@PostMapping(BASE + "/manual-payments/{paymentId}/void")
	@Operation(operationId = "voidFeeManualPayment", summary = "Voids a VERIFIED manual payment and its receipt with a reason code (school.fees.void, never the recorder unless in single-person mode): its allocations and credit are reversed by negative rows and the invoices settled again; nothing is deleted. 403 fee.second_person_required; 409 fee.manual_payment_state")
	public ManualPaymentView voidPayment(@PathVariable UUID schoolId, @PathVariable UUID paymentId,
			@Valid @RequestBody VoidRequest request) {
		return this.manual.voidPayment(CurrentUser.require(), schoolId, paymentId, request);
	}

	@GetMapping(BASE + "/receipts")
	@Operation(operationId = "listFeeReceipts", summary = "The school's receipts, newest first, by student or status (school.fees.read); voided receipts stay listed")
	public CursorPage<ReceiptView> receipts(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) ReceiptStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.receipts.list(CurrentUser.require(), schoolId, studentId, status, cursor, limit);
	}

	@GetMapping(BASE + "/receipts/{receiptId}")
	@Operation(operationId = "getFeeReceipt", summary = "One receipt (school.fees.read). 404 fee.receipt_not_found")
	public ReceiptView receipt(@PathVariable UUID schoolId, @PathVariable UUID receiptId) {
		return this.receipts.get(CurrentUser.require(), schoolId, receiptId);
	}

	@GetMapping(BASE + "/students/{studentId}/credit")
	@Operation(operationId = "getFeeCredit", summary = "A student's credit at the school (overpayments kept, and their reversals) per currency (school.fees.read). 404 fee.student_not_found")
	public CreditView credit(@PathVariable UUID schoolId, @PathVariable UUID studentId) {
		return this.receipts.credit(CurrentUser.require(), schoolId, studentId);
	}

}
