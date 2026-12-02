package com.nemaz.school.payments.domain;

/** {@code payments.status}. SUCCEEDED needs verification_status VERIFIED (a database CHECK). REVERSED is set by finance (M29). */
public enum PaymentStatus {

	INITIATED, PENDING, SUCCEEDED, FAILED, CANCELLED, REVERSED;

	/** Still waiting for the payer or the provider. */
	public boolean live() {
		return this == INITIATED || this == PENDING;
	}

	/** Money was confirmed; nothing automatic changes it any more. */
	public boolean settled() {
		return this == SUCCEEDED || this == REVERSED;
	}

}
