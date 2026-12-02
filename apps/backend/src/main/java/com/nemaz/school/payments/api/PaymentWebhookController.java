package com.nemaz.school.payments.api;

import com.nemaz.school.payments.application.PaymentWebhooks;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Provider webhooks: public by design ({@code SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS}, bearer headers ignored); the provider's
 * signature is the credential. Hidden from the OpenAPI document: no client of ours calls it. The body is read as bytes by the
 * intake (bounded), never bound or logged by the framework.
 */
@RestController
@Hidden
public class PaymentWebhookController {

	private final PaymentWebhooks webhooks;

	PaymentWebhookController(PaymentWebhooks webhooks) {
		this.webhooks = webhooks;
	}

	@PostMapping("/api/v1/payments/webhooks/{provider}")
	public ResponseEntity<Void> receive(@PathVariable String provider, HttpServletRequest request) {
		this.webhooks.receive(provider, request);
		return ResponseEntity.ok().build();
	}

}
