package com.nemaz.school.reportcards;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

/**
 * Implemented by the module that owns receipts, for the public check of printed documents: what the check may say about the
 * receipt whose stored verification hash is one of {@code hashes}. It never looks at who asks and answers nothing about the
 * student, the payer, the staff or what was paid for.
 */
public interface VerifiableReceipts {

	Optional<Receipt> find(Set<String> hashes);

	/** Everything the public learns about a receipt, besides the hash it was found by. */
	record Receipt(String hash, boolean voided, String schoolName, String number, LocalDate issuedOn, long amountMinor,
			String currencyCode) {

		@Override
		public String toString() {
			return "Receipt[redacted]";
		}

	}

}
