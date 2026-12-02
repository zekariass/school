package com.nemaz.school.payments.domain;

/**
 * A provider's own answer about one payment, mapped by its adapter. Nothing of the provider's body beyond these fields reaches
 * the core.
 *
 * @param status what the provider says happened
 * @param merchantReference the reference the provider reports (must equal ours)
 * @param providerReference the provider's checkout or payment id, when it reports one
 * @param providerTransactionRef the provider's transaction id of the money movement, when it reports one
 * @param amountMinor the amount the provider collected, in minor units ({@code null} when it reports none)
 * @param currencyCode the currency the provider collected in ({@code null} when it reports none)
 */
public record ProviderStatus(ProviderPaymentStatus status, String merchantReference, String providerReference,
		String providerTransactionRef, Long amountMinor, String currencyCode) {

	/** The provider does not know the payment (yet). */
	public static ProviderStatus notFound() {
		return new ProviderStatus(ProviderPaymentStatus.NOT_FOUND, null, null, null, null, null);
	}

	@Override
	public String toString() {
		return "ProviderStatus[" + this.status + "]";
	}

	/** A provider's status of a payment. */
	public enum ProviderPaymentStatus {

		PENDING, SUCCEEDED, FAILED, CANCELLED, NOT_FOUND

	}

}
