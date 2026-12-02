package com.nemaz.school.payments.domain;

import com.nemaz.school.payments.domain.PaymentMatch.Decision;
import com.nemaz.school.payments.domain.PaymentMatch.Expected;
import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The success rule of D30, case by case: only an exact match of a provider-reported success succeeds. */
class PaymentMatchTest {

	private static final Expected PAYMENT = new Expected("pOurReference000000001", "sim_abc", 150_00, "ETB");

	private static ProviderStatus answer(ProviderPaymentStatus status, String ref, String providerRef, Long amount, String currency) {
		return new ProviderStatus(status, ref, providerRef, "tx1", amount, currency);
	}

	@Test
	void anExactSuccessSucceeds() {
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_abc", 150_00L, "ETB")))
			.isEqualTo(Decision.SUCCEEDED);
		// a provider that does not echo its own reference, or answers the currency in lower case
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", null, 150_00L, "etb")))
			.isEqualTo(Decision.SUCCEEDED);
	}

	@Test
	void anythingElseIsNeverASuccess() {
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_abc", 149_99L, "ETB")))
			.isEqualTo(Decision.AMOUNT_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_abc", 150_01L, "ETB")))
			.isEqualTo(Decision.AMOUNT_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_abc", null, "ETB")))
			.isEqualTo(Decision.AMOUNT_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_abc", 150_00L, "USD")))
			.isEqualTo(Decision.CURRENCY_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_abc", 150_00L, null)))
			.isEqualTo(Decision.CURRENCY_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pAnotherPayment0000002", "sim_abc", 150_00L, "ETB")))
			.isEqualTo(Decision.REFERENCE_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, null, "sim_abc", 150_00L, "ETB")))
			.isEqualTo(Decision.REFERENCE_MISMATCH);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.SUCCEEDED, "pOurReference000000001", "sim_other", 150_00L, "ETB")))
			.isEqualTo(Decision.REFERENCE_MISMATCH);
	}

	@Test
	void pendingUnknownFailedAndCancelledAreReadAsSuch() {
		assertThat(PaymentMatch.decide(PAYMENT, ProviderStatus.notFound())).isEqualTo(Decision.PENDING);
		assertThat(PaymentMatch.decide(PAYMENT, null)).isEqualTo(Decision.PENDING);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.PENDING, null, null, null, null))).isEqualTo(Decision.PENDING);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.FAILED, "pOurReference000000001", null, null, null)))
			.isEqualTo(Decision.FAILED);
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.CANCELLED, null, null, null, null))).isEqualTo(Decision.CANCELLED);
		// a failure reported for another payment is not this payment's failure
		assertThat(PaymentMatch.decide(PAYMENT, answer(ProviderPaymentStatus.FAILED, "pAnotherPayment0000002", null, null, null)))
			.isEqualTo(Decision.REFERENCE_MISMATCH);
	}

}
