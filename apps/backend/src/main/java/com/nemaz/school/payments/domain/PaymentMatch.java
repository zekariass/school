package com.nemaz.school.payments.domain;

import java.util.Locale;

import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;

/**
 * The success rule of D30 as one pure function: what the core may conclude from the provider's own status answer about a
 * payment. Success needs <em>all</em> of: the provider reports SUCCEEDED, for our merchant reference (and for our provider
 * reference when both sides have one), with exactly the payment's amount and currency. A provider answer with a missing field
 * is never success. Anything that names the wrong payment, amount or currency is a mismatch for a person to look at, never an
 * automatic success or failure.
 */
public final class PaymentMatch {

	private PaymentMatch() {
	}

	/** What the core expects the provider to confirm: the payment row's own values. */
	public record Expected(String merchantReference, String providerReference, long amountMinor, String currencyCode) {

		@Override
		public String toString() {
			return "Expected[redacted]";
		}

	}

	/** The conclusion. */
	public enum Decision {

		/** Verified: SUCCEEDED. */
		SUCCEEDED,
		/** The provider says it succeeded, for another amount. */
		AMOUNT_MISMATCH,
		/** The provider says it succeeded, in another currency. */
		CURRENCY_MISMATCH,
		/** The provider's answer names another payment (merchant or provider reference). */
		REFERENCE_MISMATCH,
		/** The provider says the payment failed. */
		FAILED,
		/** The provider says the payment was cancelled. */
		CANCELLED,
		/** Nothing to conclude yet (pending, or unknown to the provider). */
		PENDING;

		/** A success claim that does not match: the payment needs a person. */
		public boolean mismatch() {
			return this == AMOUNT_MISMATCH || this == CURRENCY_MISMATCH || this == REFERENCE_MISMATCH;
		}

	}

	public static Decision decide(Expected expected, ProviderStatus answer) {
		if (answer == null || answer.status() == null || answer.status() == ProviderPaymentStatus.NOT_FOUND
				|| answer.status() == ProviderPaymentStatus.PENDING) {
			return Decision.PENDING;
		}
		boolean succeeded = answer.status() == ProviderPaymentStatus.SUCCEEDED;
		if (answer.merchantReference() != null && !answer.merchantReference().equals(expected.merchantReference())) {
			return Decision.REFERENCE_MISMATCH;
		}
		if (expected.providerReference() != null && answer.providerReference() != null
				&& !answer.providerReference().equals(expected.providerReference())) {
			return Decision.REFERENCE_MISMATCH;
		}
		if (!succeeded) {
			return (answer.status() == ProviderPaymentStatus.FAILED) ? Decision.FAILED : Decision.CANCELLED;
		}
		if (answer.merchantReference() == null) {
			return Decision.REFERENCE_MISMATCH;
		}
		if (answer.amountMinor() == null || answer.amountMinor() != expected.amountMinor()) {
			return Decision.AMOUNT_MISMATCH;
		}
		if (answer.currencyCode() == null
				|| !answer.currencyCode().trim().toUpperCase(Locale.ROOT).equals(expected.currencyCode())) {
			return Decision.CURRENCY_MISMATCH;
		}
		return Decision.SUCCEEDED;
	}

}
