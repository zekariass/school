package com.nemaz.school.payments.infrastructure;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.nemaz.school.payments.domain.PaymentProvider.CheckoutRequest;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutSession;
import com.nemaz.school.payments.domain.PaymentProvider.StatusQuery;
import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/** The local demo control of the simulated checkout: it plays the payer by the provider's own reference, and only locally. */
class LocalSimulatedCheckoutControllerTest {

	private final SimulatedPaymentProvider provider = new SimulatedPaymentProvider(
			new SimulatedPaymentProperties(true, "a-development-key-not-a-secret", Duration.ofMinutes(5)),
			Clock.fixed(Instant.parse("2026-12-09T08:00:00Z"), ZoneOffset.UTC), JsonMapper.builder().build());

	private final LocalSimulatedCheckoutController controller = new LocalSimulatedCheckoutController(this.provider);

	private String open(String merchantReference) {
		CheckoutSession session = this.provider.createCheckout(
				new CheckoutRequest(merchantReference, 12_000L, "ETB", "ET", "http://localhost/return", null));
		return session.checkoutUrl().substring(session.checkoutUrl().lastIndexOf('/') + 1);
	}

	private ProviderPaymentStatus status(String merchantReference) {
		return this.provider.queryStatus(new StatusQuery(merchantReference, null, "ETB")).status();
	}

	@Test
	void succeedFailAndCancelSettleTheCheckoutOfThatReference() {
		String a = open("m-a");
		String b = open("m-b");
		String c = open("m-c");
		assertThat(this.controller.play(a, "succeed").getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(this.controller.play(b, "fail").getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(this.controller.play(c, "cancel").getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(status("m-a")).isEqualTo(ProviderPaymentStatus.SUCCEEDED);
		assertThat(status("m-b")).isEqualTo(ProviderPaymentStatus.FAILED);
		assertThat(status("m-c")).isEqualTo(ProviderPaymentStatus.CANCELLED);
	}

	@Test
	void anUnknownReferenceOrOutcomeIsNotFoundAndChangesNothing() {
		String a = open("m-a");
		assertThat(this.controller.play("sim_unknown", "succeed").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(this.controller.play(a, "refund").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(status("m-a")).isEqualTo(ProviderPaymentStatus.PENDING);
	}

	@Test
	void onlyTheLocalProfileHasIt() {
		assertThat(LocalSimulatedCheckoutController.class.getAnnotation(Profile.class).value()).containsExactly("local");
	}

}
