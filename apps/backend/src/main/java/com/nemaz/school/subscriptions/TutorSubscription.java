package com.nemaz.school.subscriptions;

import java.time.Instant;
import java.util.UUID;

/**
 * One run of a tutor's listing subscription ({@code subscriptions} with {@code subscriber_type = TUTOR}): a trial or a paid
 * period, then the grace after it, then it ends. A tutor who comes back later gets a new run.
 *
 * @param periodStart when the run began (a renewal moves the end, never the start)
 * @param periodEnd when the trial or the paid period ends
 * @param graceEndsAt until when the listing still shows (equal to {@code periodEnd} for a trial: a trial has no grace)
 */
public record TutorSubscription(UUID id, UUID tutorId, UUID planId, SubscriptionStatus status, Instant periodStart, Instant periodEnd,
		Instant trialEndsAt, Instant graceEndsAt, Instant cancelledAt, Instant createdAt) {

	/** Whether the run is still one of the live statuses (a late job may not have moved it yet: compare the times too). */
	public boolean live() {
		return this.status == SubscriptionStatus.TRIALING || this.status == SubscriptionStatus.ACTIVE
				|| this.status == SubscriptionStatus.PAST_DUE;
	}

	public boolean trial() {
		return this.trialEndsAt != null;
	}

}
