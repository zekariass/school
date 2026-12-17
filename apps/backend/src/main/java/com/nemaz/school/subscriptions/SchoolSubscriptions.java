package com.nemaz.school.subscriptions;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The school's side of the {@code subscriptions} table for school billing (M31): the rows and their transitions, and nothing about
 * when they happen (the {@code schoolbilling} module decides that and holds the school's billing lock around every call). A school has
 * at most one live run (TRIALING, ACTIVE or PAST_DUE; a partial unique index); a run that billing manages ({@code billing_managed})
 * keeps its plan from {@code currentPeriodStart} to {@code graceEndsAt} (the grace after a missed payment), then it ends and the school
 * falls back to the free plan (no data is touched). Every change publishes {@link SubscriptionAssigned}, so the cached configuration
 * of the school is evicted at once.
 */
public interface SchoolSubscriptions {

	/** The school's live run (billing's or a plan assigned by hand), else its latest run, else empty. */
	Optional<SchoolRun> current(UUID schoolId);

	/** Whether the school ever had a subscription row (a trial is only for a school that never had a plan). */
	boolean everSubscribed(UUID schoolId);

	/** Starts a trial of the plan: TRIALING from {@code start} to {@code end} (no grace: the plan ends with the trial). */
	SchoolRun startTrial(UUID schoolId, UUID planId, Instant start, Instant end);

	/** Starts a paid run: ACTIVE for [{@code start}, {@code end}), the plan kept until {@code graceEnds}. */
	SchoolRun startPaid(UUID schoolId, UUID planId, Instant start, Instant end, Instant graceEnds);

	/**
	 * Renews a live run of billing with a paid year: it becomes ACTIVE on {@code planId} and now ends at {@code newEnd} (its start stays:
	 * it is what a reversal measures against).
	 */
	SchoolRun renew(UUID runId, UUID planId, Instant newEnd, Instant graceEnds);

	/** Sets the run's end, grace and status (a reversal shortens or ends it). */
	SchoolRun restore(UUID runId, SubscriptionStatus status, Instant periodEnd, Instant graceEnds, Instant now);

	/** Ends a live run now (CANCELLED): a plan assigned by hand that a payment replaces. */
	void cancel(UUID runId, Instant now);

	/** Billing runs that have to move on: a paid year ended (ACTIVE becomes PAST_DUE), a trial or a grace ended (EXPIRED). Oldest first. */
	List<SchoolRun> lapsing(Instant now, int limit);

	/** What happened to one run: from which status to which. */
	record Lapse(SchoolRun run, SubscriptionStatus from, SubscriptionStatus to) {
	}

	/** Moves one run on if it is due (re-read under the caller's lock); empty when nothing is due any more. */
	Optional<Lapse> lapse(UUID runId, Instant now);

	/** Live billing runs after {@code afterId} in id order, for the reminder pass. */
	List<SchoolRun> live(UUID afterId, int limit);

	/**
	 * One run of a school.
	 *
	 * @param billingManaged a trial or paid run of school billing (false: a plan a platform administrator assigned by hand)
	 * @param graceEndsAt until when the plan is kept (a trial: its end; a paid run: the end plus the grace days; null for a run by hand)
	 */
	record SchoolRun(UUID id, UUID schoolId, UUID planId, String planCode, SubscriptionStatus status, Instant periodStart, Instant periodEnd,
			Instant trialEndsAt, Instant graceEndsAt, boolean billingManaged) {

		/** TRIALING, ACTIVE or PAST_DUE (its status; the clock may be past its grace until the job runs). */
		public boolean live() {
			return this.status == SubscriptionStatus.TRIALING || this.status == SubscriptionStatus.ACTIVE || this.status == SubscriptionStatus.PAST_DUE;
		}

		/** Whether it gives the school its plan at {@code now}. */
		public boolean inForce(Instant now) {
			if (!live() || (this.periodStart != null && this.periodStart.isAfter(now))) {
				return false;
			}
			Instant until = (this.graceEndsAt != null) ? this.graceEndsAt : this.periodEnd;
			return until == null || now.isBefore(until);
		}

		public boolean trial() {
			return this.status == SubscriptionStatus.TRIALING;
		}

	}

}
