package com.nemaz.school.timetable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What other modules may ask the timetable (M39 lesson planning): the dated lessons of the <b>published</b> timetable that a
 * teacher leads. The port adds no access rule: the caller has authorized the request and names the teacher it is about.
 */
public interface PublishedLessons {

	/** Whether the school has the timetable switched on. */
	boolean enabled(UUID schoolId);

	/**
	 * The published lessons between two dates (inclusive, at most 42 days) in which the teacher is the LEAD teacher, in date and
	 * period order. A lesson cancelled for its date is left out; a substituted or moved one stays (it is still the lead's
	 * lesson). Drafts and archived classes never appear. Empty when the timetable is off.
	 */
	List<LedLesson> ledBy(UUID schoolId, UUID teacherId, LocalDate from, LocalDate to);

	/**
	 * What the published timetable says about the class on one date: whether the class is in a published timetable that applies that
	 * day, and its lessons of that day in period order, with the day's override applied (a cancelled lesson stays in the list with
	 * the state {@link LessonState#CANCELLED}; a substituted one names the substitute alone as its teacher). {@code timetabled} is
	 * false (and the list empty) when the timetable is off, no published version applies to the date, or the class has no lesson at
	 * all in the version that applies; a class that is timetabled but has no lesson that weekday answers {@code true} with an empty
	 * list. Drafts and archived classes never appear.
	 */
	ClassDay classDay(UUID schoolId, UUID classId, LocalDate date);

	/**
	 * The lessons of one date that the teacher teaches that day (as one of the lesson's teachers, or as the substitute who takes it
	 * over; a lesson handed to a substitute is no longer its original teachers'), in period order. Cancelled lessons are left out.
	 * Empty when the timetable is off.
	 */
	List<DayLesson> taughtOn(UUID schoolId, UUID teacherId, LocalDate date);

	/** The state of a lesson on its date. */
	enum LessonState {
		SCHEDULED, SUBSTITUTED, ROOM_CHANGED, CANCELLED
	}

	/** One class's day, see {@link #classDay}. */
	record ClassDay(boolean timetabled, List<DayLesson> lessons) {
	}

	/**
	 * One lesson of one date after the date's override. {@code teacherIds} are the people who teach it that day (the lesson's
	 * teachers, or the substitute alone); the times are instants in {@code timeZone}, the zone of the version's campus or school.
	 */
	record DayLesson(UUID entryId, LocalDate date, int periodNo, UUID classId, String className, UUID subjectId, String subjectName,
			Instant startAt, Instant endAt, String timeZone, LessonState state, List<UUID> teacherIds) {
	}

	/** One lesson of one date; {@code entryId} is the lesson of the published version that applies that day. */
	record LedLesson(UUID entryId, LocalDate date, int periodNo, UUID classId, String className, UUID subjectId, String subjectName) {
	}

}
