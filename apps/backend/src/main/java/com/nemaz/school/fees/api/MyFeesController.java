package com.nemaz.school.fees.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeModels.ChildBalanceView;
import com.nemaz.school.fees.application.FeeModels.GuardianInvoiceSummary;
import com.nemaz.school.fees.application.FeeModels.GuardianInvoiceView;
import com.nemaz.school.fees.application.GuardianFeeService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The fees of the signed-in adult's own children: only through an ACTIVE, not custody-restricted link with {@code can_view_fees}
 * (checked on every request), only for schools that have the feature. Nobody else sees a balance: a teacher, a student or a guardian
 * without the flag gets empty lists and 404 for a single invoice, exactly like an invoice that does not exist.
 */
@RestController
@Tag(name = "fees")
public class MyFeesController {

	private final GuardianFeeService fees;

	MyFeesController(GuardianFeeService fees) {
		this.fees = fees;
	}

	@GetMapping("/api/v1/me/fees/balances")
	@Operation(operationId = "listMyChildrenFeeBalances", summary = "What each of the caller's children owes, per school: the open invoices only (children with nothing open are not listed). canPay: the caller's can_pay_fees flag, the school can take an online payment in this currency now, and no confirmed in-app payment of these invoices is still being settled")
	public List<ChildBalanceView> balances() {
		return this.fees.balances(CurrentUser.require());
	}

	@GetMapping("/api/v1/me/fees/invoices")
	@Operation(operationId = "listMyChildrenInvoices", summary = "The invoices of the caller's children (ISSUED, PARTIALLY_PAID, PAID, OVERDUE), newest first, optionally of one child. A child the caller may not see fees of yields an empty list")
	public CursorPage<GuardianInvoiceSummary> invoices(@RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.fees.invoices(CurrentUser.require(), studentId, cursor, limit);
	}

	@GetMapping("/api/v1/me/fees/invoices/{invoiceId}")
	@Operation(operationId = "getMyChildInvoice", summary = "One invoice of the caller's child with its lines and instalments (no discount reason). 404 fee.invoice_not_found for anybody who may not see it and for an unknown id alike")
	public GuardianInvoiceView invoice(@PathVariable UUID invoiceId) {
		return this.fees.invoice(CurrentUser.require(), invoiceId);
	}

}
