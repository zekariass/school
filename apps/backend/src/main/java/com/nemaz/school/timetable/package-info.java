/**
 * The school timetable (Implementation Plan M37, Database_Design §4.30, spec §134.1, Spec_Review D29 and D40, R-17). Built by hand, or filled
 * by the optional generator of M38 (a DRAFT only), versioned, clash-free by database constraint, and shipped switched off (feature {@code timetable}).
 * <ul>
 * <li><b>Setup:</b> bell schedules and periods, rooms, and the weekly periods each class needs per subject
 * ({@code subject_period_requirements}).</li>
 * <li><b>Versions and lessons:</b> a DRAFT is edited lesson by lesson; a class, a teacher and a room are each in one place per
 * weekday and period (three unique indexes; the service checks the same rules first, to say why). A coverage check compares the
 * placed periods with the requirements. A version is copied to start the next one.</li>
 * <li><b>Publishing:</b> DRAFT to PUBLISHED with an effective date; the version it replaces becomes SUPERSEDED and ends the day
 * before. A version that is not a DRAFT is immutable (database triggers): a change is a new version, or an <b>override</b> for one
 * date (substitute, cancelled lesson, room change).</li>
 * <li><b>Reading:</b> through {@code academic.ClassAccess} (students, teachers, and guardians of a child in the class: never a
 * teacher's other classes) and for the people who teach the lessons; {@code school.timetable.manage} builds and sees drafts. The
 * published timetable is also a {@link com.nemaz.school.calendar.CalendarSource} ({@code TIMETABLE}, R-17: no copies in events).</li>
 * <li><b>Notifications</b> carry the school's name only: {@code TIMETABLE_PUBLISHED} to the teachers of the version and
 * {@code TIMETABLE_LESSON_CHANGED} to the substitute and the class's guardians; they say that a lesson changed, never why.</li>
 * <li><b>The annual academic plan (M37b):</b> dated items (term dates, exam windows, holidays, activities, deadlines, meetings) that become
 * all-day calendar events when the plan is published, through the calendar's port {@link com.nemaz.school.calendar.ManagedCalendarEvents};
 * the plan stays the source (edits and unpublishing update or remove the events) and notifies the school only when it asks to.</li>
 * </ul>
 * Other modules use the events of this package ({@link com.nemaz.school.timetable.TimetablePublished},
 * {@link com.nemaz.school.timetable.TimetableLessonChanged}, {@link com.nemaz.school.timetable.AcademicPlanPublished}), which carry ids only.
 */
@ApplicationModule(displayName = "Timetable")
package com.nemaz.school.timetable;

import org.springframework.modulith.ApplicationModule;
