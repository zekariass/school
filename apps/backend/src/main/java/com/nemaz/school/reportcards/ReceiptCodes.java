package com.nemaz.school.reportcards;

import java.util.UUID;

/**
 * The verification link of a printed fee receipt (M31b), made with the keys and the address of printed documents
 * ({@code school.documents.*}) so that one public page and one public check serve every printed paper.
 * <p>
 * The token of a receipt is not random but <b>derived</b> from a server key and the receipt's id, so that the same receipt can be
 * printed again and again without the token ever being stored: only its keyed hash is. Without a key nobody can compute it.
 */
public interface ReceiptCodes {

	/**
	 * The link of a receipt and the hash to store for it. With {@code storedHash} null the active key is used; otherwise the one
	 * configured key that made the stored hash (so a receipt keeps its link when the active key changes).
	 *
	 * @throws com.nemaz.school.common.error.ApiException 503 {@code fee.receipt_print_unavailable} while no key or address is
	 * configured, or when no configured key made the stored hash
	 */
	Link link(UUID receiptId, String storedHash, String language);

	/** The link printed in the QR code and the value stored in {@code receipts.verification_hash}. Never logged. */
	record Link(String url, String hash) {

		@Override
		public String toString() {
			return "Link[redacted]";
		}

	}

}
