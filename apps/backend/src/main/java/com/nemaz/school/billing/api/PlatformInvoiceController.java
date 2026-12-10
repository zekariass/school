package com.nemaz.school.billing.api;

import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.billing.application.PlatformInvoiceAdmin;
import com.nemaz.school.billing.application.PlatformInvoiceAdmin.VoidRequest;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The platform's invoices as platform administrators see them: a list, one invoice, and voiding or reversing one. */
@RestController
@RequestMapping("/api/v1/platform/billing/invoices")
@Tag(name = "platform-billing")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_BILLING_MANAGE + "')")
public class PlatformInvoiceController {

	private final PlatformInvoiceAdmin invoices;

	PlatformInvoiceController(PlatformInvoiceAdmin invoices) {
		this.invoices = invoices;
	}

	@GetMapping
	@Operation(operationId = "listPlatformInvoices", summary = """
			The platform's invoices, newest first (keyset), optionally of one status (ISSUED, PAID, OVERDUE, VOID), subscriber type (TUTOR), country or subscriber (the tutor's id). \
			Ids, amounts, dates and codes only: no name. 400 invalid_cursor. platform.billing.manage""")
	public CursorPage<PlatformInvoice> list(@RequestParam(required = false) String status, @RequestParam(required = false) String subscriberType,
			@RequestParam(required = false) String countryCode, @RequestParam(required = false) UUID subscriberId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.invoices.list(status, subscriberType, countryCode, subscriberId, cursor, limit);
	}

	@GetMapping("/{invoiceId}")
	@Operation(operationId = "getPlatformInvoice", summary = "One invoice. 404 billing.invoice_not_found. platform.billing.manage")
	public PlatformInvoice get(@PathVariable UUID invoiceId) {
		return this.invoices.get(invoiceId);
	}

	@PostMapping("/{invoiceId}/void")
	@Operation(operationId = "voidPlatformInvoice", summary = """
			Voids an open invoice, or reverses a paid one: the money is returned outside the system and the subscriber takes back the period \
			the invoice bought (a tutor's listing is shortened or ended). The payment row stays as the provider confirmed it. 404 \
			billing.invoice_not_found, 409 billing.invoice_void. Audited. platform.billing.manage""")
	public PlatformInvoice voidInvoice(@PathVariable UUID invoiceId, @Valid @RequestBody VoidRequest request) {
		return this.invoices.voidInvoice(CurrentUser.require(), invoiceId, request);
	}

}
