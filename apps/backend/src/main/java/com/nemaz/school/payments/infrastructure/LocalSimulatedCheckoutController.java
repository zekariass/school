package com.nemaz.school.payments.infrastructure;

import io.swagger.v3.oas.annotations.Hidden;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * <b>Local development only.</b> The simulated provider's checkout page ({@code checkout.simulated.invalid}) does not exist, so
 * nobody can "pay" on it: this endpoint plays the payer's side so that a demo or a walk-through can finish a simulated online
 * payment ({@code succeed}, {@code fail} or {@code cancel}; the payment is then settled by the normal confirm call or the status
 * poller). The bean exists only in the {@code local} profile and only while the simulated provider is on; every deployed profile
 * refuses the simulated provider ({@code DeploymentConfigValidator}) and has no {@code local} profile. It needs a signed-in
 * caller (the default for every path), is not part of the published API ({@link Hidden}) and takes the provider reference that
 * the payment's checkout link ends with.
 */
@RestController
@Profile("local")
@ConditionalOnBooleanProperty("school.payments.simulated.enabled")
@Hidden
class LocalSimulatedCheckoutController {

	private final SimulatedPaymentProvider provider;

	LocalSimulatedCheckoutController(SimulatedPaymentProvider provider) {
		this.provider = provider;
	}

	@PostMapping("/api/v1/dev/simulated-payments/{providerReference}/{outcome}")
	ResponseEntity<Void> play(@PathVariable String providerReference, @PathVariable String outcome) {
		boolean done = switch (outcome) {
			case "succeed" -> this.provider.succeedByProviderReference(providerReference);
			case "fail" -> this.provider.failByProviderReference(providerReference);
			case "cancel" -> this.provider.cancelByProviderReference(providerReference);
			default -> false;
		};
		return ResponseEntity.status(done ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
	}

}
