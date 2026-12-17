package com.nemaz.school.sms.api;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.sms.application.SmsReceiptService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Delivery receipts of an SMS provider: public by design ({@code SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS}, bearer headers ignored);
 * the provider's signature is the credential. Hidden from the OpenAPI document: no client of ours calls it. The body is read as
 * bytes, bounded, never bound or logged by the framework.
 */
@RestController
@Hidden
public class SmsReceiptController {

	private static final Pattern PROVIDER_ID = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");

	private final SmsReceiptService receipts;

	SmsReceiptController(SmsReceiptService receipts) {
		this.receipts = receipts;
	}

	@PostMapping("/api/v1/sms/receipts/{providerId}")
	public ResponseEntity<Void> receive(@PathVariable String providerId, HttpServletRequest request) throws IOException {
		Map<String, String> headers = new HashMap<>();
		for (var names = request.getHeaderNames(); names.hasMoreElements();) {
			String name = names.nextElement();
			headers.put(name.toLowerCase(Locale.ROOT), request.getHeader(name));
		}
		// at most one byte more than the limit is read: an oversized body is refused without being held
		byte[] body = request.getInputStream().readNBytes(SmsReceiptService.MAX_BODY_BYTES + 1);
		if (!PROVIDER_ID.matcher(providerId).matches()) {
			// the same answer as any unknown provider (the service also rate limits per address first)
			this.receipts.handle("-", headers, body, request.getContentType());
			throw ApiException.notFound("sms.receipt_unknown");
		}
		this.receipts.handle(providerId, headers, body, request.getContentType());
		return ResponseEntity.noContent().build();
	}

}
