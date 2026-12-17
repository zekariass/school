package com.nemaz.school.classroom.api;

import com.nemaz.school.classroom.application.ClassroomWebhooks;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The video provider's webhook: public by design ({@code SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS}, bearer headers ignored); the
 * provider's RSA signature over the raw body is the credential. Hidden from the OpenAPI document: no client of ours calls it. The
 * body is read as bytes, bounded, never bound or logged by the framework. The only classroom endpoint in production until the owner
 * modules (M46, M47) add their join endpoints.
 */
@RestController
@Hidden
public class ClassroomWebhookController {

	private final ClassroomWebhooks webhooks;

	ClassroomWebhookController(ClassroomWebhooks webhooks) {
		this.webhooks = webhooks;
	}

	@PostMapping("/api/v1/classroom/webhooks/realtimekit")
	public ResponseEntity<Void> receive(HttpServletRequest request) {
		this.webhooks.receive(request);
		return ResponseEntity.ok().build();
	}

}
