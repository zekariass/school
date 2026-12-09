package com.nemaz.school.fees.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnMethod;
import com.nemaz.school.fees.application.FeeModels.FeeCategory;
import com.nemaz.school.fees.application.FeeModels.InvoiceStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptStatus;
import com.nemaz.school.fees.application.FeePaymentModels.VoidReason;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionStatus;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * What the fee reports say (M31d). Money is integer minor units of the row's own {@code currencyCode}; every total is per
 * currency and two currencies are never added. A voided item is shown as voided and is never part of a "collected" figure;
 * nothing that still waits for a second person appears at all. Records that name a child or a staff member redact
 * {@code toString}.
 */
public final class FeeReportModels {

	private FeeReportModels() {
	}

	/** Whether a report covers the whole school or only the students of the caller's campuses. */
	public enum ReportScope {

		SCHOOL, CAMPUS

	}

	@Schema(name = "FeeReportCampus")
	public record Campus(@NotNull UUID id, @NotNull String name) {
	}

	@Schema(name = "FeeReportAccessView", description = "What the caller's fee reports cover")
	public record AccessView(@NotNull ReportScope scope,
			@Schema(description = "The campuses the reports are limited to; empty for the whole school") @NotNull List<Campus> campuses,
			@Schema(description = "The school's own today") @NotNull LocalDate today, @NotNull String timeZone) {
	}

	// --- arrears and ageing ---------------------------------------------------------------------------

	/** How long after the invoice's due date, by the school's own date. */
	public enum AgeBucket {

		NOT_DUE, DAYS_1_30, DAYS_31_60, DAYS_61_90, DAYS_OVER_90;

		static AgeBucket of(int daysOverdue) {
			if (daysOverdue <= 0) {
				return NOT_DUE;
			}
			if (daysOverdue <= 30) {
				return DAYS_1_30;
			}
			if (daysOverdue <= 60) {
				return DAYS_31_60;
			}
			return (daysOverdue <= 90) ? DAYS_61_90 : DAYS_OVER_90;
		}

	}

	@Schema(name = "FeeArrearsTotals", description = "Everything still open in one currency, by age")
	public record ArrearsTotals(@NotNull String currencyCode, @NotNull long outstandingMinor, @NotNull long notDueMinor,
			@NotNull long days1To30Minor, @NotNull long days31To60Minor, @NotNull long days61To90Minor,
			@NotNull long daysOver90Minor, @NotNull long invoices, @NotNull long students) {
	}

	@Schema(name = "FeeArrearsRow", description = "An invoice with money still open")
	public record ArrearsRow(@NotNull UUID invoiceId, @NotNull String invoiceNumber, @NotNull UUID studentId,
			@NotNull String studentName, @NotNull LocalDate issueDate, @NotNull LocalDate dueDate, @NotNull String currencyCode,
			@NotNull long totalMinor, @Schema(description = "The sum of the invoice's allocations") @NotNull long paidMinor,
			@NotNull long openMinor, @NotNull int daysOverdue, @NotNull AgeBucket bucket) {

		@Override
		public String toString() {
			return "FeeArrearsRow[invoiceId=" + this.invoiceId + "]";
		}

	}

	@Schema(name = "FeeArrearsReport")
	public record ArrearsReport(@NotNull LocalDate asOf, @NotNull ReportScope scope, @NotNull List<ArrearsTotals> totals,
			@Schema(description = "Open invoices, oldest due date first") @NotNull List<ArrearsRow> items, String nextCursor) {
	}

	// --- collection summary ---------------------------------------------------------------------------

	@Schema(name = "FeeCollectionRow", description = "Money received on one day, by method and by what it paid")
	public record CollectionRow(@NotNull LocalDate date, @NotNull ReceiptMethod method,
			@Schema(description = "The fee types billed by the invoice that was paid: one, or several together (the money is never split between them). Empty for money kept as credit") @NotNull List<FeeCategory> feeCategories,
			@NotNull boolean keptAsCredit, @NotNull String currencyCode,
			@Schema(description = "Receipts still valid") @NotNull long collectedMinor,
			@Schema(description = "Receipted and voided since: not part of what was collected") @NotNull long voidedMinor) {
	}

	@Schema(name = "FeeCollectionReturnRow", description = "Credit given back to families on one day, by method")
	public record CollectionReturnRow(@NotNull LocalDate date, @NotNull CreditReturnMethod method, @NotNull String currencyCode,
			@NotNull long returnedMinor, @Schema(description = "Recorded as returned and voided since") @NotNull long voidedMinor) {
	}

	@Schema(name = "FeeCollectionTotals")
	public record CollectionTotals(@NotNull String currencyCode, @NotNull long collectedMinor,
			@Schema(description = "The part of what was collected that was kept as credit") @NotNull long keptAsCreditMinor,
			@NotNull long voidedMinor, @NotNull long returnedMinor) {
	}

	@Schema(name = "FeeCollectionReport")
	public record CollectionReport(@NotNull LocalDate from, @NotNull LocalDate to, @NotNull ReportScope scope,
			@NotNull List<CollectionTotals> totals, @NotNull List<CollectionRow> rows,
			@NotNull List<CollectionReturnRow> returns) {
	}

	// --- cash book ------------------------------------------------------------------------------------

	public enum CashEntryKind {

		/** Cash received (a verified manual payment). */
		RECEIVED,
		/** Cash given back to a family out of a student's credit. */
		RETURNED

	}

	public enum CashEntryStatus {

		VERIFIED, VOIDED

	}

	@Schema(name = "FeeCashBookDay", description = "One recorder's cash on one day, in one currency")
	public record CashDay(@NotNull LocalDate date, @NotNull UUID recorderId, @NotNull String recorderName,
			@NotNull String currencyCode, @Schema(description = "Verified cash received") @NotNull long receivedMinor,
			@NotNull int receivedCount, @NotNull long voidedMinor, @NotNull int voidedCount,
			@Schema(description = "Verified cash given back to families") @NotNull long returnedMinor, @NotNull int returnedCount,
			@Schema(description = "Entries decided by their own recorder (single-person mode)") @NotNull int singlePersonCount) {

		@Override
		public String toString() {
			return "FeeCashBookDay[date=" + this.date + ", recorderId=" + this.recorderId + "]";
		}

	}

	@Schema(name = "FeeCashBookTotals")
	public record CashTotals(@NotNull String currencyCode, @NotNull long receivedMinor, @NotNull long voidedMinor,
			@NotNull long returnedMinor) {
	}

	@Schema(name = "FeeCashBookSession", description = "The cashier session the cash of an entry belongs to, as it stands now")
	public record CashEntrySession(@NotNull UUID id, @NotNull Instant openedAt, @NotNull CashSessionStatus status,
			@Schema(description = "A closing of the session was decided in single-person mode") @NotNull boolean singlePerson,
			@Schema(description = "Counted less expected of the latest count, for the whole session (all its students). "
					+ "Only in a school-wide report, and only while that count waits or is signed off") Long differenceMinor) {

		@Override
		public String toString() {
			return "FeeCashBookSession[id=" + this.id + "]";
		}

	}

	@Schema(name = "FeeCashBookEntry")
	public record CashEntry(@NotNull UUID id, @NotNull LocalDate date, @NotNull CashEntryKind kind,
			@NotNull CashEntryStatus status, @NotNull UUID recorderId, @NotNull String recorderName, @NotNull UUID studentId,
			@NotNull String studentName, @Schema(description = "Of cash received") String receiptNumber,
			@NotNull String currencyCode, @NotNull long amountMinor, @NotNull boolean singlePerson,
			@Schema(description = "Set for cash recorded in a cashier session") CashEntrySession session) {

		@Override
		public String toString() {
			return "FeeCashBookEntry[id=" + this.id + "]";
		}

	}

	@Schema(name = "FeeCashBook")
	public record CashBook(@NotNull LocalDate from, @NotNull LocalDate to, @NotNull ReportScope scope,
			@NotNull List<CashTotals> totals, @NotNull List<CashDay> days,
			@Schema(description = "The entries, oldest day first") @NotNull List<CashEntry> items, String nextCursor) {
	}

	// --- receipts register ----------------------------------------------------------------------------

	@Schema(name = "FeeRegisterTotals")
	public record RegisterTotals(@NotNull String currencyCode, @NotNull long issuedMinor, @NotNull long voidedMinor) {
	}

	@Schema(name = "FeeRegisterRow")
	public record RegisterRow(@NotNull UUID receiptId, @NotNull long sequence, @NotNull String number,
			@NotNull Instant issuedAt, @NotNull UUID studentId, @NotNull String studentName, @NotNull ReceiptMethod method,
			@NotNull String currencyCode, @NotNull long amountMinor, @NotNull ReceiptStatus status, Instant voidedAt,
			VoidReason voidReasonCode) {

		@Override
		public String toString() {
			return "FeeRegisterRow[receiptId=" + this.receiptId + "]";
		}

	}

	@Schema(name = "FeeReceiptRegister", description = "Every receipt number of a year, voided ones included")
	public record ReceiptRegister(@NotNull int year, @Schema(description = "Years that have receipts, newest first") @NotNull List<Integer> years,
			@NotNull ReportScope scope, @NotNull long receipts, @NotNull long voidedReceipts, String firstNumber, String lastNumber,
			@Schema(description = "Numbers the counter used that have no receipt (0 in a sound register); absent for a campus, whose list is not the whole sequence") Long missingNumbers,
			@NotNull List<RegisterTotals> totals, @Schema(description = "In number order") @NotNull List<RegisterRow> items,
			String nextCursor) {
	}

	// --- student statement ----------------------------------------------------------------------------

	@Schema(name = "FeeStatementReportInvoice")
	public record StatementInvoice(@NotNull UUID invoiceId, @NotNull String number, @NotNull LocalDate issueDate,
			@NotNull LocalDate dueDate, @NotNull InvoiceStatus status, @NotNull String currencyCode, @NotNull long totalMinor,
			@NotNull long paidMinor, @NotNull long openMinor) {
	}

	public enum MovementKind {

		/** Money received, with its receipt. */
		PAYMENT,
		/** Credit used to pay an invoice: no new money. */
		CREDIT_USED,
		/** Credit given back to the family. */
		CREDIT_RETURNED

	}

	@Schema(name = "FeeStatementReportMovement")
	public record StatementMovement(@NotNull LocalDate date, @NotNull MovementKind kind,
			@Schema(description = "The receipt number of a payment, the invoice number of a use of credit") String number,
			ReceiptMethod method, CreditReturnMethod returnMethod, @NotNull String currencyCode, @NotNull long amountMinor,
			@NotNull boolean voided) {
	}

	@Schema(name = "FeeStatementReportTotals")
	public record StatementReportTotals(@NotNull String currencyCode,
			@Schema(description = "Invoices that stand (not cancelled or void)") @NotNull long invoicedMinor,
			@Schema(description = "Allocated to those invoices (payments and uses of credit)") @NotNull long paidMinor,
			@NotNull long outstandingMinor, @NotNull long overdueMinor,
			@Schema(description = "Money received on valid receipts") @NotNull long receivedMinor,
			@Schema(description = "The credit held now") @NotNull long creditMinor) {
	}

	@Schema(name = "FeeStudentStatementReport")
	public record StudentStatement(@NotNull UUID studentId, @NotNull String studentName, @NotNull LocalDate asOf,
			@NotNull ReportScope scope, @NotNull List<StatementReportTotals> totals, @NotNull List<StatementInvoice> invoices,
			@Schema(description = "Oldest first") @NotNull List<StatementMovement> movements) {

		@Override
		public String toString() {
			return "FeeStudentStatementReport[studentId=" + this.studentId + "]";
		}

	}

}
