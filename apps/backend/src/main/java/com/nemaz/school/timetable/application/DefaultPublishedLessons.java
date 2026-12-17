package com.nemaz.school.timetable.application;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.timetable.PublishedLessons;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherRole;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherView;
import com.nemaz.school.timetable.application.TimetableModels.Lesson;
import com.nemaz.school.timetable.application.TimetableModels.LessonStatus;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link PublishedLessons} over {@link LessonQueries}, the one SQL from the timetable to dated lessons. */
@Component
@Transactional(readOnly = true)
class DefaultPublishedLessons implements PublishedLessons {

	private static final int MAX_DAYS = 42;

	private static final int CAP = 2000;

	private final LessonQueries lessons;

	private final TimetableAccess access;

	DefaultPublishedLessons(LessonQueries lessons, TimetableAccess access) {
		this.lessons = lessons;
		this.access = access;
	}

	@Override
	public boolean enabled(UUID schoolId) {
		return this.access.enabled(schoolId);
	}

	@Override
	public List<LedLesson> ledBy(UUID schoolId, UUID teacherId, LocalDate from, LocalDate to) {
		long days = ChronoUnit.DAYS.between(from, to);
		if (days < 0 || days >= MAX_DAYS) {
			throw new IllegalArgumentException("The window must be 1 to " + MAX_DAYS + " days");
		}
		if (!enabled(schoolId)) {
			return List.of();
		}
		return this.lessons.lessons(schoolId, from, to, LessonQueries.Frag.teaching(teacherId), CAP)
			.lessons()
			.stream()
			.filter((l) -> l.status() != LessonStatus.CANCELLED)
			.filter((l) -> l.teachers().stream().anyMatch((t) -> t.role() == EntryTeacherRole.LEAD && t.teacherId().equals(teacherId)))
			.map((l) -> new LedLesson(l.entryId(), l.date(), l.periodNo(), l.classId(), l.className(), l.subjectId(), l.subjectName()))
			.toList();
	}

	@Override
	public ClassDay classDay(UUID schoolId, UUID classId, LocalDate date) {
		if (!enabled(schoolId) || !this.lessons.classIsTimetabled(schoolId, classId, date)) {
			return new ClassDay(false, List.of());
		}
		List<DayLesson> day = this.lessons.lessons(schoolId, date, date, LessonQueries.Frag.byClass(classId), CAP)
			.lessons()
			.stream()
			.map(DefaultPublishedLessons::dayLesson)
			.toList();
		return new ClassDay(true, day);
	}

	@Override
	public List<DayLesson> taughtOn(UUID schoolId, UUID teacherId, LocalDate date) {
		if (!enabled(schoolId)) {
			return List.of();
		}
		return this.lessons.lessons(schoolId, date, date, LessonQueries.Frag.teaching(teacherId), CAP)
			.lessons()
			.stream()
			.map(DefaultPublishedLessons::dayLesson)
			.filter((l) -> l.state() != LessonState.CANCELLED && l.teacherIds().contains(teacherId))
			.toList();
	}

	private static DayLesson dayLesson(Lesson l) {
		LessonState state = switch (l.status()) {
			case SCHEDULED -> LessonState.SCHEDULED;
			case SUBSTITUTED -> LessonState.SUBSTITUTED;
			case ROOM_CHANGED -> LessonState.ROOM_CHANGED;
			case CANCELLED -> LessonState.CANCELLED;
		};
		List<UUID> teachers = (l.status() == LessonStatus.SUBSTITUTED && l.substituteTeacherId() != null)
				? List.of(l.substituteTeacherId()) : l.teachers().stream().map(EntryTeacherView::teacherId).toList();
		return new DayLesson(l.entryId(), l.date(), l.periodNo(), l.classId(), l.className(), l.subjectId(), l.subjectName(), l.startAt(),
				l.endAt(), l.timeZone(), state, teachers);
	}

}
