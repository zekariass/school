package com.nemaz.school.payments.api;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.payments.application.PaymentReconciliationReport;
import com.nemaz.school.payments.application.PaymentReconciliationReport.ExportFile;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The manual payment reconciliation report for platform administrators (M22a; automated reconciliation is M29). */
@RestController
@Tag(name = "platform-payments")
public class PaymentReconciliationController {

	static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private final PaymentReconciliationReport report;

	PaymentReconciliationController(PaymentReconciliationReport report) {
		this.report = report;
	}

	@GetMapping("/api/v1/platform/payments/reconciliation.csv")
	@RequiresStepUp
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_PAYMENTS_READ + "')")
	@Operation(operationId = "exportPaymentReconciliation", summary = """
			Every payment opened from..to (UTC calendar days, inclusive, at most 93) as a CSV file to compare with a provider's \
			settlement report by hand: references, status, verification, amount, currency, payable and school ids; no payer, \
			name or checkout link. providerCode narrows it. platform.payments.read; audited; rate limited (10 per 10 minutes, 429 \
			payment.export_rate_limited, 503 rate_limit.unavailable); at most 50000 rows (422 payment.export_too_large); 400 \
			payment.reconciliation_range_invalid, payment.reconciliation_range_too_long""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> export(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String providerCode) {
		ExportFile file = this.report.export(CurrentUser.require(), from, to, providerCode);
		return ResponseEntity.ok()
			.contentType(CSV)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.body(file.content());
	}

}
