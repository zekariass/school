package com.nemaz.school.tutors.application;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import com.nemaz.school.subscriptions.TutorSubscription;

/**
 * The dates of a paid period, in one place. Months are calendar months in the tutor's country zone (the same wall-clock time a month
 * or a year later), never a fixed number of days.
 * <ul>
 * <li>While the run is in force (a trial, a paid period, or the grace after one: {@code now < graceEndsAt}) the next period starts
 * where the run's period ended, so the tutor loses no paid time by renewing early and pays for the grace days they used; otherwise it
 * starts at the moment the payment takes effect.</li>
 * <li>The listing is shown until {@code graceEnds} = period end plus the grace days.</li>
 * </ul>
 */
final class ListingPeriods {

	private ListingPeriods() {
	}

	record Period(Instant start, Instant end, Instant graceEnds) {
	}

	/** Whether the run still shows the listing at {@code now} (its status may lag behind the clock until the job runs). */
	static boolean inForce(TutorSubscription run, Instant now) {
		return run != null && run.live() && run.graceEndsAt() != null && now.isBefore(run.graceEndsAt());
	}

	/** The period a payment made at {@code now} buys. */
	static Period next(TutorSubscription current, Instant now, ZoneId zone, int months, int graceDays) {
		Instant start = inForce(current, now) && current.periodEnd() != null ? current.periodEnd() : now;
		Instant end = plusMonths(start, zone, months);
		if (!end.isAfter(now)) {
			// never buy a period that is already over (a very long grace on a short period)
			start = now;
			end = plusMonths(now, zone, months);
		}
		return new Period(start, end, end.plus(java.time.Duration.ofDays(graceDays)));
	}

	static Instant plusMonths(Instant at, ZoneId zone, int months) {
		return ZonedDateTime.ofInstant(at, zone).plusMonths(months).toInstant();
	}

	static Instant minusMonths(Instant at, ZoneId zone, int months) {
		return ZonedDateTime.ofInstant(at, zone).minusMonths(months).toInstant();
	}

}
