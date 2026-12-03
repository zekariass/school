package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeePaymentModels.GuardianReceiptView;
import com.nemaz.school.fees.application.ReceiptService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The receipts of the signed-in adult's own children: through an ACTIVE, not custody-restricted link with {@code can_view_fees}, or
 * as the in-app payer of the receipt while such a link exists (checked on every request), only for schools that have the feature.
 * Everybody else gets an empty list and 404 for one receipt, exactly like a receipt that does not exist.
 */
@RestController
@Tag(name = "fees")
public class MyReceiptsController {

	private final ReceiptService receipts;

	MyReceiptsController(ReceiptService receipts) {
		this.receipts = receipts;
	}

	@GetMapping("/api/v1/me/fees/receipts")
	@Operation(operationId = "listMyChildrenReceipts", summary = "The receipts of the caller's children, newest first, optionally of one child (voided ones show as VOIDED, without a reason)")
	public CursorPage<GuardianReceiptView> list(@RequestParam(required = false) UUID studentId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.receipts.mine(CurrentUser.require(), studentId, cursor, limit);
	}

	@GetMapping("/api/v1/me/fees/receipts/{receiptId}")
	@Operation(operationId = "getMyChildReceipt", summary = "One receipt of the caller's child. 404 fee.receipt_not_found for anybody who may not read it and for an unknown id alike")
	public GuardianReceiptView get(@PathVariable UUID receiptId) {
		return this.receipts.mine(CurrentUser.require(), receiptId);
	}

}
