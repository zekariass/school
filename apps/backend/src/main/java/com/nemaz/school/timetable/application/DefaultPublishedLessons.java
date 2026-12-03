package com.nemaz.school.timetable.application;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.timetable.PublishedLessons;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherRole;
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

}
