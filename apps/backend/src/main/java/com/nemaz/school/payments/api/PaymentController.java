package com.nemaz.school.payments.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.payments.application.PaymentModels.InitiatePaymentRequest;
import com.nemaz.school.payments.application.PaymentModels.PaymentView;
import com.nemaz.school.payments.application.PaymentService;
import com.nemaz.school.payments.application.PaymentService.Initiated;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** A payer's payments (M22a): start or resume one, read it, and ask the server to check it with the provider. */
@RestController
@Tag(name = "payments")
public class PaymentController {

	private final PaymentService payments;

	PaymentController(PaymentService payments) {
		this.payments = payments;
	}

	@PostMapping("/api/v1/payments")
	@Idempotent
	@Operation(operationId = "initiatePayment", summary = """
			Starts paying one payable (201), or resumes the payer's own open attempt for it (200): the answer carries the provider's \
			checkout link while it is open. The amount and currency come from the module that owns the payable, never from the \
			request. 404 payment.payable_not_found when the payable does not exist, the caller may not pay it or payments are off \
			for its school; 422 payment.no_provider when its country enables no provider for its currency; 409 payment.in_progress \
			while somebody else's attempt is open, payment.already_paid; 503 payment.provider_unavailable (retry with the same \
			Idempotency-Key); rate limited per payer (429 payment.rate_limited, 503 rate_limit.unavailable)""")
	public ResponseEntity<PaymentView> initiate(@Valid @RequestBody InitiatePaymentRequest request,
			@RequestHeader(name = Idempotent.HEADER, required = false) String idempotencyKey) {
		Initiated result = this.payments.initiate(CurrentUser.require(), request, idempotencyKey);
		return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.cacheControl(CacheControl.noStore())
			.body(result.payment());
	}

	@GetMapping("/api/v1/payments/{paymentId}")
	@Operation(operationId = "getPayment", summary = """
			The caller's own payment as it is stored (no provider call). Anybody else: 404 payment.not_found""")
	public ResponseEntity<PaymentView> get(@PathVariable UUID paymentId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.payments.get(CurrentUser.require(), paymentId));
	}

	@PostMapping("/api/v1/payments/{paymentId}/confirm")
	@Operation(operationId = "confirmPayment", summary = """
			Call when the payer is back from the provider's checkout: the server asks the provider for the payment's status and \
			records the outcome (a payment succeeds only when the provider confirms the amount, currency and reference); the \
			parameters of the provider's redirect are never used. The payer only (404 payment.not_found); 503 \
			payment.provider_unavailable (the server keeps asking in the background); rate limited per payer""")
	public ResponseEntity<PaymentView> confirm(@PathVariable UUID paymentId) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(this.payments.confirm(CurrentUser.require(), paymentId));
	}

}
