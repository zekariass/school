package com.nemaz.school.reportcards.api;

import com.nemaz.school.reportcards.application.DocumentModels.Verification;
import com.nemaz.school.reportcards.application.DocumentModels.VerificationRequest;
import com.nemaz.school.reportcards.application.VerificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The public check of a printed document (M41, and fee receipts of M31b). No sign-in; the token travels in the body, never in a URL of this API. */
@RestController
@Tag(name = "document-verification")
public class DocumentVerificationController {

	private final VerificationService verification;

	DocumentVerificationController(VerificationService verification) {
		this.verification = verification;
	}

	@PostMapping("/api/v1/documents/verify")
	@Operation(operationId = "verifyDocument", summary = """
			Checks the token of a printed report card, transcript or fee receipt. PUBLIC: no sign-in and the caller is never looked \
			at. The answer holds only the status (VALID, SUPERSEDED, REVOKED, VOIDED or UNKNOWN), the kind of document, the school's \
			name and the date of issue, and for a fee receipt its number and amount: nothing about the student. An unknown and a \
			malformed token both answer UNKNOWN. Limited per client address and per token start (429 \
			reportcards.verify_rate_limited)""")
	public ResponseEntity<Verification> verify(@RequestBody VerificationRequest request) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.header("Referrer-Policy", "no-referrer")
			.header("X-Robots-Tag", "noindex, nofollow")
			.body(this.verification.verify(request.token()));
	}

}
