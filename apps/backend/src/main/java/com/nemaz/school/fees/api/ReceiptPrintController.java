package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.ReceiptPrintService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The PDF of a receipt, for exactly those who may read the receipt itself (M31b). Made on demand, never cached. */
@RestController
@Tag(name = "fees")
public class ReceiptPrintController {

	private final ReceiptPrintService printing;

	ReceiptPrintController(ReceiptPrintService printing) {
		this.printing = printing;
	}

	@GetMapping("/api/v1/schools/{schoolId}/fees/receipts/{receiptId}/pdf")
	@Operation(operationId = "printFeeReceipt", summary = """
			The receipt as a PDF to print or save (school.fees.read), a voided one clearly marked. language is optional (else the \
			request's). 422 fee.receipt_unprintable; 503 fee.receipt_print_unavailable while no verification key is configured""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))))
	public ResponseEntity<byte[]> staff(@PathVariable UUID schoolId, @PathVariable UUID receiptId,
			@RequestParam(required = false) String language) {
		return pdf(this.printing.forStaff(CurrentUser.require(), schoolId, receiptId, language));
	}

	@GetMapping("/api/v1/me/fees/receipts/{receiptId}/pdf")
	@Operation(operationId = "printMyChildReceipt", summary = """
			The receipt of the caller's child as a PDF, for exactly those who may read the receipt (404 fee.receipt_not_found for \
			anybody else). A voided one is clearly marked, without a reason""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))))
	public ResponseEntity<byte[]> guardian(@PathVariable UUID receiptId, @RequestParam(required = false) String language) {
		return pdf(this.printing.forGuardian(CurrentUser.require(), receiptId, language));
	}

	private static ResponseEntity<byte[]> pdf(ReceiptPrintService.Printed printed) {
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_PDF)
			.cacheControl(CacheControl.noStore())
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(printed.fileName()).build().toString())
			.body(printed.bytes());
	}

}
