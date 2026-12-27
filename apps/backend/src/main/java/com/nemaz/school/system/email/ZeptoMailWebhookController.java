package com.nemaz.school.system.email;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * ZeptoMail's bounce and complaint notices: public by design ({@code SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS}, bearer headers
 * ignored); the provider's HMAC signature is the credential. Hidden from the OpenAPI document: no client of ours calls it.
 */
@RestController
@Hidden
public class ZeptoMailWebhookController {

	/** Also named in {@code SecurityConfig.EMAIL_WEBHOOK_PATH}. */
	public static final String PATH = "/api/v1/email/webhooks/zeptomail";

	private final ZeptoMailWebhooks webhooks;

	ZeptoMailWebhookController(ZeptoMailWebhooks webhooks) {
		this.webhooks = webhooks;
	}

	@PostMapping(PATH)
	public ResponseEntity<Void> receive(HttpServletRequest request) {
		this.webhooks.receive(request);
		return ResponseEntity.ok().build();
	}

}
