package com.nemaz.school.subscriptions.domain;

public enum BillingPeriod {

	MONTHLY(1), TERMLY(4), HALF_YEARLY(6), YEARLY(12);

	private final int months;

	BillingPeriod(int months) {
		this.months = months;
	}

	/** Calendar months one period covers (a tutor listing is billed MONTHLY, HALF_YEARLY or YEARLY; TERMLY is a school's). */
	public int months() {
		return this.months;
	}

}
