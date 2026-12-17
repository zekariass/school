package com.nemaz.school.fees.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.reports.ReportRequest;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;

import org.springframework.stereotype.Component;

/**
 * The fee reports that can run in the background (U-34): the ones that can pass the 50,000 rows of the synchronous export, each the
 * same code as its CSV endpoint (the writer is the only difference), and each with the same access check ({@link FeeReportAccess}:
 * {@code school.fees.report} at the school, or at a campus for that campus's students, then the {@code fees} feature). The
 * collection summary and the student statement stay synchronous: their rows are per day and per invoice of one student and cannot
 * reach the cap.
 */
public final class FeeReportSources {

	static final String ARREARS = "FEE_ARREARS";

	static final String CASH_BOOK = "FEE_CASH_BOOK";

	static final String RECEIPT_REGISTER = "FEE_RECEIPT_REGISTER";

	private FeeReportSources() {
	}

	/** The report code of a synchronous report name (the one the 413 points to); null for a report that stays synchronous. */
	static String typeOf(String report) {
		return switch (report) {
			case "arrears" -> ARREARS;
			case "cash-book" -> CASH_BOOK;
			case "receipt-register" -> RECEIPT_REGISTER;
			default -> null;
		};
	}

	abstract static class Base implements ReportSource {

		final FeeReports reports;

		private final String type;

		private final String report;

		Base(FeeReports reports, String type, String report) {
			this.reports = reports;
			this.type = type;
			this.report = report;
		}

		@Override
		public String type() {
			return this.type;
		}

		@Override
		public ReportScope scope() {
			return ReportScope.SCHOOL;
		}

		@Override
		public void requireAccess(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
			this.reports.requireReach(user, schoolId);
		}

		@Override
		public void generate(ReportRequest request, ReportWriter writer) {
			this.reports.generate(this.report, request, writer);
		}

	}

	@Component
	static class Arrears extends Base {

		Arrears(FeeReports reports) {
			super(reports, ARREARS, "arrears");
		}

		@Override
		public String fileName(Map<String, String> parameters) {
			return "fee-arrears.csv";
		}

	}

	@Component
	static class CashBook extends Base {

		CashBook(FeeReports reports) {
			super(reports, CASH_BOOK, "cash-book");
		}

		@Override
		public List<Param> parameters() {
			return List.of(Param.optional("from", Param.Kind.DATE), Param.optional("to", Param.Kind.DATE), Param.optional("recorderId", Param.Kind.ID));
		}

		@Override
		public Map<String, String> normalize(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
			return this.reports.datedParameters(schoolId, parameters);
		}

		@Override
		public String fileName(Map<String, String> parameters) {
			return "fee-cash-book-" + parameters.get("from") + "-" + parameters.get("to") + ".csv";
		}

	}

	@Component
	static class ReceiptRegister extends Base {

		ReceiptRegister(FeeReports reports) {
			super(reports, RECEIPT_REGISTER, "receipt-register");
		}

		@Override
		public List<Param> parameters() {
			return List.of(Param.optional("year", Param.Kind.YEAR));
		}

		@Override
		public Map<String, String> normalize(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
			return this.reports.yearParameters(user, schoolId, parameters);
		}

		@Override
		public String fileName(Map<String, String> parameters) {
			return "fee-receipts-" + parameters.get("year") + ".csv";
		}

	}

}
