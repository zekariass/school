package com.nemaz.school.fees.api;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeReportModels.AccessView;
import com.nemaz.school.fees.application.FeeReportModels.ArrearsReport;
import com.nemaz.school.fees.application.FeeReportModels.CashBook;
import com.nemaz.school.fees.application.FeeReportModels.CollectionReport;
import com.nemaz.school.fees.application.FeeReportModels.ReceiptRegister;
import com.nemaz.school.fees.application.FeeReportModels.StudentStatement;
import com.nemaz.school.fees.application.FeeReports;
import com.nemaz.school.fees.application.FeeReports.ExportFile;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The fee reports of a school (M31d), for {@code school.fees.report}: the whole school, or for a campus administrator the
 * students of their campus only. Teachers, students and guardians have no way in. A school the caller cannot see is 404, a
 * member without the permission 403, a school without the feature 403 {@code fee.feature_disabled}. Every CSV is audited,
 * rate limited and downloaded by the caller; nothing is e-mailed.
 */
@RestController
@Tag(name = "fee-reports")
public class FeeReportController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees/reports";

	private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private static final String CSV_RULES = " UTF-8 with a byte order mark, CRLF, headers in the caller's language, spreadsheet formulas neutralized. Audited (fees.report.export), rate limited with the other fee report exports (10 per 10 minutes, 429 fee.rate_limited), at most 50000 rows (422 fee.report_too_large)";

	private final FeeReports reports;

	FeeReportController(FeeReports reports) {
		this.reports = reports;
	}

	@GetMapping(BASE)
	@Operation(operationId = "getFeeReportAccess", summary = "What the caller's fee reports cover: the whole school or their campuses (school.fees.report)")
	public AccessView access(@PathVariable UUID schoolId) {
		return this.reports.access(CurrentUser.require(), schoolId);
	}

	@GetMapping(BASE + "/arrears")
	@Operation(operationId = "getFeeArrearsReport", summary = "Arrears and ageing as of the school's today: what is open on each invoice (total less its allocations; money still waiting for a second person does not count), aged by the invoice's due date, totals per currency, oldest due date first")
	public ArrearsReport arrears(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.reports.arrears(CurrentUser.require(), schoolId, cursor, limit);
	}

	@GetMapping(BASE + "/arrears.csv")
	@RequiresStepUp
	@Operation(operationId = "exportFeeArrearsReport", summary = "Arrears and ageing as a CSV download." + CSV_RULES,
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> exportArrears(@PathVariable UUID schoolId) {
		return csv(this.reports.exportArrears(CurrentUser.require(), schoolId));
	}

	@GetMapping(BASE + "/collections")
	@Operation(operationId = "getFeeCollectionReport", summary = "Money received by day, method and fee types over from..to (school-local, inclusive, default the last 30 days, at most 400), from valid receipts; voided receipts and credit given back are shown apart. 400 fee.report_range_invalid")
	public CollectionReport collections(@PathVariable UUID schoolId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return this.reports.collections(CurrentUser.require(), schoolId, from, to);
	}

	@GetMapping(BASE + "/collections.csv")
	@RequiresStepUp
	@Operation(operationId = "exportFeeCollectionReport", summary = "The collection summary as a CSV download." + CSV_RULES,
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> exportCollections(@PathVariable UUID schoolId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return csv(this.reports.exportCollections(CurrentUser.require(), schoolId, from, to));
	}

	@GetMapping(BASE + "/cash-book")
	@Operation(operationId = "getFeeCashBook", summary = "The cash book per recorder and day over from..to: verified cash received, cash since voided (not counted) and cash given back out of credit, with the entries. It does not group by cash session. 400 fee.report_range_invalid")
	public CashBook cashBook(@PathVariable UUID schoolId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID recorderId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.reports.cashBook(CurrentUser.require(), schoolId, from, to, recorderId, cursor, limit);
	}

	@GetMapping(BASE + "/cash-book.csv")
	@RequiresStepUp
	@Operation(operationId = "exportFeeCashBook", summary = "The cash book's entries as a CSV download." + CSV_RULES,
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> exportCashBook(@PathVariable UUID schoolId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID recorderId) {
		return csv(this.reports.exportCashBook(CurrentUser.require(), schoolId, from, to, recorderId));
	}

	@GetMapping(BASE + "/receipt-register")
	@Operation(operationId = "getFeeReceiptRegister", summary = "Every receipt number of a year in order, voided ones included (default: the newest year with receipts). A campus sees only its own students' numbers")
	public ReceiptRegister register(@PathVariable UUID schoolId, @RequestParam(required = false) Integer year,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.reports.register(CurrentUser.require(), schoolId, year, cursor, limit);
	}

	@GetMapping(BASE + "/receipt-register.csv")
	@RequiresStepUp
	@Operation(operationId = "exportFeeReceiptRegister", summary = "The receipts register of a year as a CSV download." + CSV_RULES,
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> exportRegister(@PathVariable UUID schoolId, @RequestParam(required = false) Integer year) {
		return csv(this.reports.exportRegister(CurrentUser.require(), schoolId, year));
	}

	@GetMapping(BASE + "/students/{studentId}/statement")
	@Operation(operationId = "getFeeStudentStatementReport", summary = "One student's invoices, money received, uses and returns of credit, with totals per currency. Pending items are not part of it. 404 fee.student_not_found (also a student outside the caller's campus)")
	public StudentStatement statement(@PathVariable UUID schoolId, @PathVariable UUID studentId) {
		return this.reports.statement(CurrentUser.require(), schoolId, studentId);
	}

	@GetMapping(BASE + "/students/{studentId}/statement.csv")
	@RequiresStepUp
	@Operation(operationId = "exportFeeStudentStatement", summary = "The student's statement as a CSV download." + CSV_RULES,
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> exportStatement(@PathVariable UUID schoolId, @PathVariable UUID studentId) {
		return csv(this.reports.exportStatement(CurrentUser.require(), schoolId, studentId));
	}

	private static ResponseEntity<byte[]> csv(ExportFile file) {
		return ResponseEntity.ok()
			.contentType(CSV)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.body(file.content());
	}

}
