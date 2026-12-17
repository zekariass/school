package com.nemaz.school.fees.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeInvoiceService;
import com.nemaz.school.fees.application.FeeModels.CancelInvoiceRequest;
import com.nemaz.school.fees.application.FeeModels.FeeRole;
import com.nemaz.school.fees.application.FeeModels.FeeRoleRequest;
import com.nemaz.school.fees.application.FeeModels.FeeRoleView;
import com.nemaz.school.fees.application.FeeModels.InvoiceStatus;
import com.nemaz.school.fees.application.FeeModels.InvoiceSummary;
import com.nemaz.school.fees.application.FeeModels.InvoiceView;
import com.nemaz.school.fees.application.FeeModels.StatementView;
import com.nemaz.school.fees.application.FeeRoleService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Invoices and statements for the school's finance staff ({@code school.fees.read}), the cancellation of an unpaid invoice
 * ({@code school.fees.manage}) and the assignment of the two finance roles to the school's own staff ({@code school.staff.manage}).
 * Teachers and students have no endpoint here and see no balance anywhere.
 */
@RestController
@Tag(name = "fees")
public class FeeInvoiceController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees";

	private final FeeInvoiceService invoices;

	private final FeeRoleService roles;

	FeeInvoiceController(FeeInvoiceService invoices, FeeRoleService roles) {
		this.invoices = invoices;
		this.roles = roles;
	}

	@GetMapping(BASE + "/invoices")
	@Operation(operationId = "listFeeInvoices", summary = "The school's invoices, newest first, by student, status, run or due date (school.fees.read). Drafts are not listed")
	public CursorPage<InvoiceSummary> list(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) InvoiceStatus status, @RequestParam(required = false) UUID runId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueFrom,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueTo,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.invoices.list(CurrentUser.require(), schoolId, studentId, status, runId, dueFrom, dueTo, cursor, limit);
	}

	@GetMapping(BASE + "/invoices/{invoiceId}")
	@Operation(operationId = "getFeeInvoice", summary = "One invoice with its lines and instalments (school.fees.read). A discount shows as an amount, never its reason. 404 fee.invoice_not_found")
	public InvoiceView get(@PathVariable UUID schoolId, @PathVariable UUID invoiceId) {
		return this.invoices.get(CurrentUser.require(), schoolId, invoiceId);
	}

	@PostMapping(BASE + "/invoices/{invoiceId}/cancel")
	@Operation(operationId = "cancelFeeInvoice", summary = "Cancels an ISSUED or OVERDUE invoice that nothing was paid on, with a reason code (school.fees.manage). Its billing period stays used: a rerun does not bill it again. 409 fee.invoice_not_cancellable")
	public InvoiceView cancel(@PathVariable UUID schoolId, @PathVariable UUID invoiceId, @Valid @RequestBody CancelInvoiceRequest request) {
		return this.invoices.cancel(CurrentUser.require(), schoolId, invoiceId, request);
	}

	@GetMapping(BASE + "/students/{studentId}/statement")
	@Operation(operationId = "getFeeStatement", summary = "Every invoice of one student of the school with the totals of the open ones (school.fees.read). 404 fee.student_not_found")
	public StatementView statement(@PathVariable UUID schoolId, @PathVariable UUID studentId) {
		return this.invoices.statement(CurrentUser.require(), schoolId, studentId);
	}

	// --- the finance roles ----------------------------------------------------------------------------

	@GetMapping(BASE + "/roles")
	@Operation(operationId = "listFeeRoles", summary = "The school's bursars and finance managers (school.staff.manage)")
	public List<FeeRoleView> listRoles(@PathVariable UUID schoolId) {
		return this.roles.list(CurrentUser.require(), schoolId);
	}

	@PostMapping(BASE + "/roles")
	@RequiresStepUp
	@Operation(operationId = "assignFeeRole", summary = "Gives an ACTIVE staff member of the school the BURSAR or FINANCE_MANAGER role (school.staff.manage); idempotent. 400 fee.role_staff_required")
	public List<FeeRoleView> assignRole(@PathVariable UUID schoolId, @Valid @RequestBody FeeRoleRequest request) {
		return this.roles.assign(CurrentUser.require(), schoolId, request);
	}

	@DeleteMapping(BASE + "/roles/{userId}/{role}")
	@RequiresStepUp
	@Operation(operationId = "removeFeeRole", summary = "Takes a finance role away from a person (school.staff.manage); idempotent")
	public List<FeeRoleView> removeRole(@PathVariable UUID schoolId, @PathVariable UUID userId, @PathVariable FeeRole role) {
		return this.roles.remove(CurrentUser.require(), schoolId, userId, role);
	}

}
