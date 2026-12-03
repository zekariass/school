package com.nemaz.school.timetable;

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

	/** One lesson of one date; {@code entryId} is the lesson of the published version that applies that day. */
	record LedLesson(UUID entryId, LocalDate date, int periodNo, UUID classId, String className, UUID subjectId, String subjectName) {
	}

}
