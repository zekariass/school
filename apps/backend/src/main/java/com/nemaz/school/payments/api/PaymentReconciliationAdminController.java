package com.nemaz.school.payments.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.payments.application.PaymentDiscrepancies;
import com.nemaz.school.payments.application.PaymentReversals;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyDetail;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyKind;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyStatus;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyView;
import com.nemaz.school.payments.application.ReconciliationModels.IgnoreRequest;
import com.nemaz.school.payments.application.ReconciliationModels.LookupRequest;
import com.nemaz.school.payments.application.ReconciliationModels.Overview;
import com.nemaz.school.payments.application.ReconciliationModels.PaymentSummary;
import com.nemaz.school.payments.application.ReconciliationModels.ResolveRequest;
import com.nemaz.school.payments.application.ReconciliationModels.ReversalPreview;
import com.nemaz.school.payments.application.ReconciliationModels.ReversalView;
import com.nemaz.school.payments.application.ReconciliationModels.ReverseRequest;
import com.nemaz.school.payments.application.ReconciliationModels.RunView;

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
 * Platform finance's reconciliation of payments (M29): the discrepancies between our payments and the providers' own answers, the
 * reconciliation runs, finance's view of a payment, and marking a verified payment REVERSED. Permission {@code platform.payments.reconcile}
 * at platform scope only (platform administrators); everybody else is 403. Ships off ({@code payments.reconciliation.enabled}: requesting
 * a run and reversing answer 403 {@code payment.reconciliation_disabled}; the reads work and say so).
 */
@RestController
@RequestMapping("/api/v1/platform/payments")
@Tag(name = "platform-payments")
public class PaymentReconciliationAdminController {

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_PAYMENTS_RECONCILE + "')";

	private final PaymentDiscrepancies discrepancies;

	private final PaymentReversals reversals;

	PaymentReconciliationAdminController(PaymentDiscrepancies discrepancies, PaymentReversals reversals) {
		this.discrepancies = discrepancies;
		this.reversals = reversals;
	}

	@GetMapping("/reconciliation")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getPaymentReconciliationOverview", summary = """
			Whether the reconciliation is on, its window, the open discrepancies per kind, the last finished run and the run that waits or \
			runs now""")
	public Overview overview() {
		return this.discrepancies.overview();
	}

	@GetMapping("/reconciliation/runs")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPaymentReconciliationRuns", summary = "Reconciliation runs, newest first, keyset paging")
	public CursorPage<RunView> runs(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.discrepancies.runs(cursor, limit);
	}

	@PostMapping("/reconciliation/runs")
	@PreAuthorize(FINANCE)
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "requestPaymentReconciliationRun", summary = """
			Ask for a reconciliation run over the window now (the job starts it within a minute). 403 payment.reconciliation_disabled while \
			off; 409 payment.reconciliation_running while one waits or runs; rate limited (10 an hour, 429 payment.reconciliation_rate_limited, \
			503 rate_limit.unavailable); audited""")
	public RunView requestRun() {
		return this.discrepancies.requestRun(CurrentUser.require());
	}

	@GetMapping("/discrepancies")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPaymentDiscrepancies", summary = """
			Discrepancies newest first, keyset paging, narrowed by status, kind, provider, school or payment""")
	public CursorPage<DiscrepancyView> list(@RequestParam(required = false) DiscrepancyStatus status,
			@RequestParam(required = false) DiscrepancyKind kind, @RequestParam(required = false) String providerCode,
			@RequestParam(required = false) UUID schoolId, @RequestParam(required = false) UUID paymentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.discrepancies.list(status, kind, providerCode, schoolId, paymentId, cursor, limit);
	}

	@GetMapping("/discrepancies/{discrepancyId}")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getPaymentDiscrepancy", summary = """
			One discrepancy with its payment (ids, codes, amounts, references; no payer) and every discrepancy of that payment. 404 \
			payment.discrepancy_not_found""")
	public DiscrepancyDetail get(@PathVariable UUID discrepancyId) {
		return this.discrepancies.get(discrepancyId);
	}

	@PostMapping("/discrepancies/{discrepancyId}/resolve")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "resolvePaymentDiscrepancy", summary = """
			Close an OPEN discrepancy as resolved with a code. RETURNED_TO_PAYER (a mismatched payment whose money was returned outside the \
			system; needs the return's reference) also ends the payment so its payable can be paid again; on any other kind 409 \
			payment.discrepancy_resolution_invalid. 409 payment.discrepancy_decided; audited""")
	public DiscrepancyView resolve(@PathVariable UUID discrepancyId, @Valid @RequestBody ResolveRequest request) {
		return this.discrepancies.resolve(CurrentUser.require(), discrepancyId, request);
	}

	@PostMapping("/discrepancies/{discrepancyId}/ignore")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "ignorePaymentDiscrepancy", summary = "Close an OPEN discrepancy as ignored with a reason code. 409 payment.discrepancy_decided; audited")
	public DiscrepancyView ignore(@PathVariable UUID discrepancyId, @Valid @RequestBody IgnoreRequest request) {
		return this.discrepancies.ignore(CurrentUser.require(), discrepancyId, request);
	}

	@PostMapping("/lookup")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "lookupReconciledPayment", summary = """
			Find a payment by our merchant reference or the provider's reference, exactly (in the body, never a URL). 404 payment.not_found; \
			rate limited; audited without the value""")
	public PaymentSummary lookup(@Valid @RequestBody LookupRequest request) {
		return this.discrepancies.lookup(CurrentUser.require(), request.reference());
	}

	@GetMapping("/{paymentId}/reversal")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "previewPaymentReversal", summary = """
			What marking the payment reversed would do now, per owner (effects), or why it may not (refusalCode). 404 payment.not_found""")
	public ReversalPreview preview(@PathVariable UUID paymentId) {
		return this.reversals.preview(paymentId);
	}

	@PostMapping("/{paymentId}/reversal")
	@PreAuthorize(FINANCE)
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "reversePayment", summary = """
			Mark a SUCCEEDED, VERIFIED payment REVERSED (a refund made outside the system or a chargeback; always the whole payment), with a \
			reason code and the provider's or bank's reference; the payable's owner reverses its effects in the same transaction. 403 \
			payment.reconciliation_disabled; 400 payment.reversal_reference_invalid; 409 payment.already_reversed, payment.reversal_state, \
			payment.reversal_unsupported or the owner's code (fee.credit_in_use, fee.reversal_not_settled, billing.reversal_not_settled, \
			tutoring.reversal_refund_first ...); rate limited; audited""")
	public ReversalView reverse(@PathVariable UUID paymentId, @Valid @RequestBody ReverseRequest request) {
		return this.reversals.reverse(CurrentUser.require(), paymentId, request);
	}

}
