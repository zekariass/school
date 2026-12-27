package com.nemaz.school.notifications.domain;

import java.util.List;
import java.util.Map;

/**
 * Where the provider's delivery receipts are read: for Expo, the receipt of each ticket ({@code /getReceipts}). Only
 * providers with a ticket and receipt step have one.
 */
public interface PushReceiptSource {

	/** The most ticket ids one {@link #fetch} call may carry. */
	int MAX_IDS = 1000;

	/**
	 * The receipts that exist for {@code ticketIds} (at most {@value #MAX_IDS}); tickets without a receipt are
	 * absent from the map. Throws {@link ReceiptUnavailableException} when the whole request failed.
	 */
	Map<String, Receipt> fetch(List<String> ticketIds);

	/** {@code ok} when the provider's push service (APNs, FCM) accepted it; otherwise {@code error} is its code. */
	record Receipt(boolean ok, String error) {
	}

	/** The receipt request as a whole failed (network, 5xx, rate limit); the tickets stay and are asked again later. */
	class ReceiptUnavailableException extends RuntimeException {

		private final boolean rateLimited;

		public ReceiptUnavailableException(String message, boolean rateLimited) {
			super(message);
			this.rateLimited = rateLimited;
		}

		public boolean rateLimited() {
			return this.rateLimited;
		}

	}

}
