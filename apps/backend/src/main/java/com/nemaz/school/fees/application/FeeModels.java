package com.nemaz.school.fees.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The vocabulary and the request and view records of the fee API. Money is always integer minor units of {@code currencyCode}
 * (the school's country's currency). No view carries a discount's reason to anybody but staff who may read fees, and no guardian view
 * carries a run, a discount reason or another family's data.
 */
public final class FeeModels {

	private FeeModels() {
	}

	// --- vocabulary -----------------------------------------------------------------------------------

	public enum FeeCategory {

		TUITION, TRANSPORT, MEALS, REGISTRATION, UNIFORM, OTHER

	}

	public enum BillingCycle {

		ONCE, MONTHLY, TERMLY, YEARLY

	}

	public enum StructureStatus {

		DRAFT, ACTIVE, ARCHIVED

	}

	public enum ScheduleStatus {

		DRAFT, ACTIVE, PAUSED, ENDED

	}

	public enum RunStatus {

		QUEUED, RUNNING, DONE, FAILED, CANCELLED

	}

	public enum RunTrigger {

		SCHEDULE, MANUAL

	}

	public enum InvoiceStatus {

		DRAFT, ISSUED, PARTIALLY_PAID, PAID, OVERDUE, VOID, CANCELLED

	}

	public enum DiscountType {

		PERCENT, FIXED

	}

	/** Why a discount was given: a code only, never free text. */
	public enum DiscountReason {

		SIBLING, SCHOLARSHIP, STAFF_CHILD, HARDSHIP, OTHER

	}

	public enum CancelReason {

		ERROR, DUPLICATE, WITHDRAWN, OTHER

	}

	/** How a second-person rule was met: by another person, or by the exception a school switched on (flagged in the audit). */
	public enum ApprovalMode {

		SECOND_PERSON, SINGLE_PERSON, DISABLED

	}

	public enum AssignmentStatus {

		ACTIVE, ENDED

	}

	/** The two finance roles a school assigns. */
	public enum FeeRole {

		BURSAR("SCHOOL_BURSAR"), FINANCE_MANAGER("SCHOOL_FINANCE_MANAGER");

		private final String roleCode;

		FeeRole(String roleCode) {
			this.roleCode = roleCode;
		}

		public String roleCode() {
			return this.roleCode;
		}

	}

	// --- fee items ------------------------------------------------------------------------------------

	@Schema(description = "A thing a school charges for. amountMinor is in minor units of the school's currency; changing it affects invoices issued afterwards only")
	public record FeeItemRequest(@NotBlank @Size(max = 120) String name, @NotNull FeeCategory category,
			@NotNull Long amountMinor, UUID academicYearId, UUID academicPeriodId) {
	}

	@Schema(description = "Absent fields stay unchanged; active=false retires the item for new structures")
	public record FeeItemUpdate(@Size(max = 120) String name, Long amountMinor, Boolean active) {
	}

	public record FeeItemView(@NotNull UUID id, @NotNull String name, @NotNull FeeCategory category, @NotNull long amountMinor,
			@NotNull String currencyCode, UUID academicYearId, UUID academicPeriodId, @NotNull boolean active) {
	}

	// --- fee structures -------------------------------------------------------------------------------

	public record StructureItemRequest(@NotNull UUID feeItemId, @NotNull BillingCycle billingCycle, Boolean optional) {
	}

	@Schema(description = "A fee structure of one academic year, optionally for one grade and one campus. Starts as DRAFT; items can be edited only while DRAFT")
	public record FeeStructureRequest(@NotBlank @Size(max = 120) String name, @NotNull UUID academicYearId, UUID gradeLevelId,
			UUID campusId, @Size(max = 60) @Valid List<StructureItemRequest> items) {
	}

	@Schema(description = "Absent fields stay unchanged; items replaces the whole list (DRAFT structures only)")
	public record FeeStructureUpdate(@Size(max = 120) String name, @Size(max = 60) @Valid List<StructureItemRequest> items) {
	}

	public record StructureItemView(@NotNull UUID id, @NotNull UUID feeItemId, @NotNull String name,
			@NotNull FeeCategory category, @NotNull long amountMinor, @NotNull BillingCycle billingCycle,
			@NotNull boolean optional) {
	}

	public record FeeStructureView(@NotNull UUID id, @NotNull String name, @NotNull UUID academicYearId, UUID gradeLevelId,
			UUID campusId, @NotNull String currencyCode, @NotNull StructureStatus status, @NotNull List<StructureItemView> items) {
	}

	// --- payment plans --------------------------------------------------------------------------------

	@Schema(description = "One instalment of a plan: its share of the invoice in basis points (10,000 = all) and when it falls due, in days after the issue date")
	public record InstallmentShare(@NotNull int shareBps, @NotNull int dueOffsetDays) {
	}

	@Schema(description = "A plan splits an invoice into 1 to 12 instalments; the shares add up to 10,000 basis points and the due offsets do not go back")
	public record PaymentPlanRequest(@NotBlank @Size(max = 120) String name, @NotNull @Size(min = 1, max = 12) @Valid List<InstallmentShare> installments) {
	}

	public record PaymentPlanUpdate(@Size(max = 120) String name, Boolean active) {
	}

	public record PaymentPlanView(@NotNull UUID id, @NotNull String name, @NotNull List<InstallmentShare> installments,
			@NotNull boolean active) {
	}

	// --- assignments ----------------------------------------------------------------------------------

	@Schema(name = "FeeAssignmentRequest", description = "Assigns an ACTIVE fee structure to an ACTIVE student of the school for the structure's academic year. optionalItemIds are the optional structure items the student takes (transport, meals)")
	public record AssignmentRequest(@NotNull UUID studentId, @NotNull UUID feeStructureId, UUID paymentPlanId, LocalDate effectiveOn,
			@Size(max = 60) List<UUID> optionalItemIds) {
	}

	@Schema(description = "Assigns the structure to every ACTIVE student of a grade (those in an ACTIVE class of the structure's year, of the structure's campus when it has one) or of one class that has no ACTIVE assignment for the year yet. Exactly one of gradeLevelId and classId")
	public record BulkAssignmentRequest(@NotNull UUID feeStructureId, UUID gradeLevelId, UUID classId, UUID paymentPlanId,
			LocalDate effectiveOn) {
	}

	public record BulkAssignmentResult(@NotNull int considered, @NotNull int assigned, @NotNull int alreadyAssigned) {
	}

	public record OptionalItemsRequest(@NotNull @Size(max = 60) List<UUID> optionalItemIds) {
	}

	@Schema(name = "FeeAssignmentView")
	public record AssignmentView(@NotNull UUID id, @NotNull UUID studentId, @NotNull String studentName,
			@NotNull UUID academicYearId, @NotNull UUID feeStructureId, UUID paymentPlanId, @NotNull AssignmentStatus status,
			@NotNull LocalDate effectiveOn, LocalDate endedOn, @NotNull List<UUID> optionalItemIds) {
	}

	// --- discounts ------------------------------------------------------------------------------------

	@Schema(description = "A discount for one student: PERCENT (valueBps, 1 to 10,000) or FIXED (amountMinor), on one fee item or on every line. The reason is a code only; the approver is the person who creates it")
	public record DiscountRequest(@NotNull UUID studentId, UUID feeItemId, @NotNull DiscountType type, Integer valueBps,
			Long amountMinor, @NotNull DiscountReason reasonCode, @NotNull LocalDate validFrom, LocalDate validTo) {
	}

	public record DiscountView(@NotNull UUID id, @NotNull UUID studentId, @NotNull String studentName, UUID feeItemId,
			@NotNull DiscountType type, Integer valueBps, Long amountMinor, @NotNull DiscountReason reasonCode,
			@NotNull LocalDate validFrom, LocalDate validTo, @NotNull UUID approvedBy, @NotNull String status) {
	}

	// --- schedules ------------------------------------------------------------------------------------

	@Schema(description = "A periodic payment set-up: it bills the structure's items of the same cycle. dayOfMonth (1 to 28) is the issue day of a MONTHLY schedule; dueAfterDays defaults to 14. Created as DRAFT")
	public record ScheduleRequest(@NotNull UUID feeStructureId, @NotNull BillingCycle cycle, Integer dayOfMonth,
			Integer dueAfterDays, @NotNull LocalDate startsOn, LocalDate endsOn) {
	}

	@Schema(description = "Edits a DRAFT schedule; absent fields stay unchanged")
	public record ScheduleUpdate(Integer dayOfMonth, Integer dueAfterDays, LocalDate startsOn, LocalDate endsOn) {
	}

	public record ScheduleView(@NotNull UUID id, @NotNull UUID feeStructureId, @NotNull BillingCycle cycle,
			@NotNull int dayOfMonth, @NotNull int dueAfterDays, @NotNull LocalDate startsOn, LocalDate endsOn, LocalDate nextRunOn,
			@NotNull ScheduleStatus status, @NotNull UUID createdBy, UUID approvedBy, Instant approvedAt,
			ApprovalMode activationMode) {
	}

	// --- runs -----------------------------------------------------------------------------------------

	@Schema(description = "A manual invoice run for the period that contains periodDate (a month, a term, the year, or once). A dry run counts what would happen and writes nothing. A real run needs dryRunId (a dry run of the same period, at most 24 hours old) and, unless the school switched the exception on, a second person's approval")
	public record ManualRunRequest(@NotNull UUID feeStructureId, @NotNull BillingCycle billingCycle, @NotNull LocalDate periodDate,
			Integer dueAfterDays, @NotNull Boolean dryRun, UUID dryRunId) {
	}

	public record RunView(@NotNull UUID id, UUID scheduleId, @NotNull UUID feeStructureId, @NotNull BillingCycle billingCycle,
			@NotNull String billingKey, @NotNull LocalDate issueDate, @NotNull RunTrigger trigger, @NotNull boolean dryRun,
			@NotNull RunStatus status, @NotNull int studentsConsidered, @NotNull int invoicesCreated,
			@NotNull int invoicesSkipped, @NotNull int exceptionsCount, UUID requestedBy, UUID approvedBy,
			ApprovalMode approvalMode, @NotNull boolean awaitingApproval, Instant startedAt, Instant finishedAt) {
	}

	@Schema(description = "A student a run could not bill; NO_ASSIGNMENT means an ACTIVE student of the structure's grade without an assignment")
	public record RunExceptionView(@NotNull UUID studentId, @NotNull String studentName, @NotNull String reasonCode) {
	}

	// --- invoices -------------------------------------------------------------------------------------

	public record InvoiceLineView(@NotNull UUID id, UUID feeItemId, @NotNull String description, @NotNull int quantity,
			@NotNull long unitAmountMinor, @NotNull long discountMinor, @NotNull long totalMinor) {
	}

	public record InstallmentView(@NotNull UUID id, @NotNull int number, @NotNull LocalDate dueDate, @NotNull long amountMinor,
			@NotNull long paidMinor) {
	}

	@Schema(description = "An invoice as the school's finance staff see it (a discount shows as an amount, never its reason)")
	public record InvoiceView(@NotNull UUID id, @NotNull String number, @NotNull UUID studentId, @NotNull String studentName,
			@NotNull String currencyCode, @NotNull LocalDate issueDate, @NotNull LocalDate dueDate, @NotNull long subtotalMinor,
			@NotNull long discountMinor, @NotNull long totalMinor, @NotNull long paidMinor, @NotNull long balanceMinor,
			@NotNull InvoiceStatus status, UUID runId, @NotNull List<InvoiceLineView> lines,
			@NotNull List<InstallmentView> installments,
			@Schema(description = "What is open less the manual payments and credit uses that wait for a second person: the most a new use of credit may ask") @NotNull long openAfterPendingMinor) {
	}

	public record InvoiceSummary(@NotNull UUID id, @NotNull String number, @NotNull UUID studentId, @NotNull String studentName,
			@NotNull String currencyCode, @NotNull LocalDate issueDate, @NotNull LocalDate dueDate, @NotNull long totalMinor,
			@NotNull long paidMinor, @NotNull long balanceMinor, @NotNull InvoiceStatus status) {
	}

	@Schema(description = "Cancels an invoice that nothing was paid on; the reason is a code")
	public record CancelInvoiceRequest(@NotNull CancelReason reasonCode) {
	}

	public record StatementTotals(@NotNull long totalMinor, @NotNull long paidMinor, @NotNull long balanceMinor,
			@NotNull long overdueMinor) {
	}

	@Schema(description = "Every invoice of one student at the school (newest first) with the totals of the open ones")
	public record StatementView(@NotNull UUID studentId, @NotNull String studentName, String currencyCode,
			@NotNull StatementTotals totals, @NotNull List<InvoiceSummary> invoices) {
	}

	// --- what guardians see ---------------------------------------------------------------------------

	@Schema(description = "An invoice of the guardian's child (no run, no discount reason). canPay: the guardian's can_pay_fees flag, the school can take an online payment now, and no confirmed in-app payment of the invoice is still being settled")
	public record GuardianInvoiceView(@NotNull UUID id, @NotNull String number, @NotNull UUID schoolId, @NotNull String schoolName,
			@NotNull UUID studentId, @NotNull String studentName, @NotNull String currencyCode, @NotNull LocalDate issueDate,
			@NotNull LocalDate dueDate, @NotNull long subtotalMinor, @NotNull long discountMinor, @NotNull long totalMinor,
			@NotNull long paidMinor, @NotNull long balanceMinor, @NotNull InvoiceStatus status, @NotNull boolean canPay,
			@NotNull List<InvoiceLineView> lines, @NotNull List<InstallmentView> installments) {
	}

	public record GuardianInvoiceSummary(@NotNull UUID id, @NotNull String number, @NotNull UUID schoolId,
			@NotNull String schoolName, @NotNull UUID studentId, @NotNull String studentName, @NotNull String currencyCode,
			@NotNull LocalDate issueDate, @NotNull LocalDate dueDate, @NotNull long totalMinor, @NotNull long paidMinor,
			@NotNull long balanceMinor, @NotNull InvoiceStatus status) {
	}

	@Schema(description = "What a child owes: the open invoices of one school. canPay: the guardian's can_pay_fees flag, the school can take an online payment now, and no confirmed in-app payment of these invoices is still being settled")
	public record ChildBalanceView(@NotNull UUID studentId, @NotNull String studentName, @NotNull UUID schoolId,
			@NotNull String schoolName, @NotNull String currencyCode, @NotNull long outstandingMinor,
			@NotNull long overdueMinor, LocalDate nextDueDate, @NotNull int openInvoices, @NotNull boolean canPay) {
	}

	// --- finance roles --------------------------------------------------------------------------------

	@Schema(description = "Gives an ACTIVE staff member of the school the BURSAR or the FINANCE_MANAGER role")
	public record FeeRoleRequest(@NotNull UUID userId, @NotNull FeeRole role) {
	}

	public record FeeRoleView(@NotNull UUID userId, @NotNull String displayName, @NotNull FeeRole role,
			@NotNull Instant grantedAt) {
	}

}
