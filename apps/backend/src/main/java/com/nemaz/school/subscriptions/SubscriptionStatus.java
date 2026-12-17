package com.nemaz.school.subscriptions;

/**
 * Lifecycle of a subscription. Only TRIALING and ACTIVE subscriptions entitle features. SUSPENDED (M49) is a tutor listing run that
 * platform operations suspended: hidden, frozen (no lapse, no new run beside it) until they reinstate it.
 */
public enum SubscriptionStatus {

	TRIALING, ACTIVE, PAST_DUE, CANCELLED, EXPIRED, SUSPENDED;

	public boolean entitles() {
		return this == TRIALING || this == ACTIVE;
	}

}
