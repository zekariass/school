package com.nemaz.school.payments.application;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Request and answer shapes of the payment endpoints. */
public final class PaymentModels {

	private PaymentModels() {
	}

	/**
	 * Start (or resume) paying one payable. The amount and currency are never part of the request: they come from the module
	 * that owns the payable.
	 */
	@Schema(description = "Start or resume paying one payable; the amount comes from the payable's owner, never from the client")
	public record InitiatePaymentRequest(
			@Schema(description = "The payable type, an upper-case code (for example SCHOOL_INVOICE)") @NotNull String payableType,
			@NotNull UUID payableId,
			@Schema(description = "A provider code offered for the payable's country; omitted: the country's first") String providerCode) {
	}

	/** A payment as its payer sees it. */
	@Schema(description = "A payment as its payer sees it")
	public record PaymentView(@NotNull UUID id, @NotNull String payableType, @NotNull UUID payableId, @NotNull String providerCode,
			@Schema(description = "INITIATED, PENDING, SUCCEEDED, FAILED, CANCELLED or REVERSED") @NotNull String status,
			@Schema(description = "The provider's answer did not match the payment: a person checks it; nothing is charged twice") boolean needsReview,
			long amountMinor, @NotNull String currencyCode,
			@Schema(description = "Where to complete the payment, while it is open (never stored by clients)") String checkoutUrl,
			@NotNull Instant initiatedAt, @NotNull Instant expiresAt, Instant completedAt) {

		@Override
		public String toString() {
			return "PaymentView[" + this.id + " " + this.status + "]";
		}

	}

}
