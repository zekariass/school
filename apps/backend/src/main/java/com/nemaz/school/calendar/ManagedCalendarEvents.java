package com.nemaz.school.calendar;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * The port through which another module makes <b>all-day school events</b> out of data it owns (the annual academic plan, M37b),
 * keeping its own data as the source. The calendar module stays the only writer of {@code events}: it applies its own rules (the
 * event's zone is the campus's or the school's, all-day events are dates in that zone, plain text, the school's calendar must be
 * on) and nothing else writes there.
 *
 * <p>
 * An event made here is <b>managed</b>: the owner is named in {@code events.managed_by}, the calendar API shows it like any
 * other event (visibility is the ordinary school, campus or grade-level rule) but refuses to change, cancel or delete it
 * (409 {@code event.managed_elsewhere}): it is changed through its owner, which calls {@link #update} or {@link #remove}. No
 * notification is sent from here: the owner decides whether anybody is told ({@link #audience}). Every call is idempotent: the same
 * spec twice leaves one event and the same state; removing a removed event does nothing.
 */
public interface ManagedCalendarEvents {

	/** The owner of the events of an academic plan. */
	String ACADEMIC_PLAN = "ACADEMIC_PLAN";

	/** The kind of event shown in the calendar (school-wide types only). */
	enum Kind {
		SCHOOL_EVENT, EXAM, OTHER
	}

	/**
	 * What the event is: {@code campusId} makes it a campus event, {@code gradeLevelId} a grade-level event (the two are not
	 * combined), neither a school-wide one. {@code startDate} to {@code endDate} are inclusive dates in the zone of the campus (else
	 * the school); at most 366 days.
	 */
	record Spec(UUID schoolId, UUID campusId, UUID gradeLevelId, Kind kind, String title, String description, LocalDate startDate,
			LocalDate endDate) {
	}

	/**
	 * Creates the event and returns its id. 403 {@code calendar.feature_disabled} when the school's calendar is switched off,
	 * 400 {@code event.scope_invalid} / {@code event.time_invalid} for a spec the calendar refuses.
	 */
	UUID create(String owner, UUID actorId, Spec spec);

	/** What {@link #update} found. */
	enum Outcome {
		/** There is no such live event of this owner in the school: the owner creates a new one. */
		MISSING,
		/** The event already equals the spec: nothing was written. */
		UNCHANGED,
		/** The event was changed to equal the spec. */
		CHANGED
	}

	/** Makes the owner's event equal to the spec (title, text, dates, kind, scope); writes nothing when it already does. */
	Outcome update(String owner, UUID eventId, Spec spec);

	/** Removes the owner's event from the calendar (it is gone for everybody, nobody is told). False when there was none. */
	boolean remove(String owner, UUID schoolId, UUID eventId);

	/** True when the owner's event exists and is not removed. */
	boolean exists(String owner, UUID schoolId, UUID eventId);

	/**
	 * The people an event of this reach would be announced to, resolved now: the guardians of the school's (campus's) ACTIVE
	 * students who allow notifications (ACTIVE link, not custody-restricted) and its ACTIVE staff; never students.
	 */
	Set<UUID> audience(UUID schoolId, UUID campusId);

}
