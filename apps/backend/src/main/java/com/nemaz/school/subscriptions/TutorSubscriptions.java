package com.nemaz.school.subscriptions;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The tutor's side of the {@code subscriptions} table: the rows and their transitions, and nothing about when they happen (the
 * {@code tutors} module decides that, and holds the tutor's profile lock around every call, so one tutor changes one thing at a time).
 * A tutor has at most one live run (a partial unique index); a lapsed run is a finished row, a new purchase is a new row.
 */
public interface TutorSubscriptions {

	/** The tutor's live run if there is one, else the latest run, else empty. */
	Optional<TutorSubscription> current(UUID tutorId);

	/** Whether the tutor ever had a trial (a trial is once per tutor, whatever happened to it). */
	boolean trialUsed(UUID tutorId);

	/** Starts a trial: TRIALING from {@code start} to {@code end}; no grace. */
	TutorSubscription startTrial(UUID tutorId, UUID planId, Instant start, Instant end);

	/** Starts a paid run: ACTIVE for [{@code start}, {@code end}), shown until {@code graceEnds}. */
	TutorSubscription startPaid(UUID tutorId, UUID planId, Instant start, Instant end, Instant graceEnds);

	/**
	 * Renews a live run with a paid period: TRIALING, ACTIVE or PAST_DUE become ACTIVE and the run now ends at {@code newEnd} (the run's
	 * start, the moment it began, stays: it is what a reversal measures against).
	 */
	TutorSubscription renew(UUID subscriptionId, Instant newEnd, Instant graceEnds);

	/** Sets the run's period and status (a reversal shortens or ends it). */
	TutorSubscription restore(UUID subscriptionId, SubscriptionStatus status, Instant periodStart, Instant periodEnd, Instant graceEnds,
			Instant now);

	/** Ends every live run of the tutor now (CANCELLED), e.g. when the profile is erased; how many. */
	int cancelLive(UUID tutorId, Instant now);

	/** Runs that have to move on: a period ended (ACTIVE becomes PAST_DUE), a trial ended or the grace ended (EXPIRED). Oldest first. */
	List<TutorSubscription> lapsing(Instant now, int limit);

	/** What happened to one run: from which status to which. */
	record Lapse(TutorSubscription run, SubscriptionStatus from, SubscriptionStatus to) {
	}

	/** Moves one run on if it is due (re-read under the caller's lock); empty when nothing is due any more. */
	Optional<Lapse> lapse(UUID subscriptionId, Instant now);

	/** Live runs after {@code afterId} in id order, for the reminder pass. */
	List<TutorSubscription> live(UUID afterId, int limit);

}
