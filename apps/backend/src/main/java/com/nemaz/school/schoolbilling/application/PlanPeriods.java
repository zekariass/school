package com.nemaz.school.schoolbilling.application;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import com.nemaz.school.subscriptions.SchoolSubscriptions.SchoolRun;

/**
 * The dates of a school's paid year, in one place. Months are calendar months in the school's own zone (the same wall-clock time a
 * year later), never a number of days.
 * <ul>
 * <li>While a billing run gives the school its plan (a trial, a paid year, or the grace after one: {@code now < graceEndsAt}) the next
 * year starts where the run's period ends: a school loses no paid or trial time by paying early, and pays for the grace days it used.</li>
 * <li>Otherwise (no run, a run that ended, a plan assigned by hand) it starts when the payment takes effect.</li>
 * <li>The plan is kept until {@code graceEnds} = the end plus the grace days.</li>
 * </ul>
 */
final class PlanPeriods {

	private PlanPeriods() {
	}

	record Period(Instant start, Instant end, Instant graceEnds) {
	}

	/** Whether a billing run gives the school its plan at {@code now} (its status may lag behind the clock until the job runs). */
	static boolean inForce(SchoolRun run, Instant now) {
		return run != null && run.billingManaged() && run.inForce(now);
	}

	/** The period a payment made at {@code now} buys. */
	static Period next(SchoolRun current, Instant now, ZoneId zone, int months, int graceDays) {
		Instant start = (inForce(current, now) && current.periodEnd() != null) ? current.periodEnd() : now;
		Instant end = plusMonths(start, zone, months);
		if (!end.isAfter(now)) {
			start = now;
			end = plusMonths(now, zone, months);
		}
		return new Period(start, end, end.plus(Duration.ofDays(graceDays)));
	}

	static Instant plusMonths(Instant at, ZoneId zone, int months) {
		return ZonedDateTime.ofInstant(at, zone).plusMonths(months).toInstant();
	}

	static Instant minusMonths(Instant at, ZoneId zone, int months) {
		return ZonedDateTime.ofInstant(at, zone).minusMonths(months).toInstant();
	}

}
