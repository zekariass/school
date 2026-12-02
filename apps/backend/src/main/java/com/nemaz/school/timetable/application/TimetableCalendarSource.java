package com.nemaz.school.timetable.application;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.calendar.CalendarItem;
import com.nemaz.school.calendar.CalendarQuery;
import com.nemaz.school.calendar.CalendarSource;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.timetable.application.LessonQueries.Found;
import com.nemaz.school.timetable.application.LessonQueries.Frag;
import com.nemaz.school.timetable.application.TimetableModels.Lesson;
import com.nemaz.school.timetable.application.TimetableModels.LessonStatus;

import org.springframework.stereotype.Component;

/**
 * The published timetable as a source of the union calendar (R-17, source {@code TIMETABLE}): one timed item per lesson per date,
 * built from the timetable's own tables on every request (no copies in {@code events}), placed in the school's (campus's) zone,
 * and cancelled lessons stay visible with status CANCELLED.
 *
 * <p>
 * <b>Whose lessons:</b> only the caller's own, decided in SQL ({@link Frag#mine}): the lessons they teach or take over, the
 * lessons of the classes they study in, and the lessons of their children's classes (guardians with an ACTIVE, unrestricted link
 * that allows academics; with a child filter, that child's only). An administrator who teaches nothing sees none here: the whole
 * school's lessons are read through the class, teacher and room views, not through a personal calendar. Only schools where the
 * timetable is switched on contribute.
 */
@Component
class TimetableCalendarSource implements CalendarSource {

	private final LessonQueries queries;

	private final TimetableAccess access;

	private final GuardianAccess guardians;

	TimetableCalendarSource(LessonQueries queries, TimetableAccess access, GuardianAccess guardians) {
		this.queries = queries;
		this.access = access;
		this.guardians = guardians;
	}

	@Override
	public String key() {
		return "TIMETABLE";
	}

	@Override
	public List<CalendarItem> items(CalendarQuery query) {
		List<UUID> schools = query.schoolIds().stream().filter(this.access::enabled).sorted().toList();
		if (schools.isEmpty()) {
			return List.of();
		}
		Frag where;
		if (query.studentId() != null) {
			// the calendar checked the link; the timetable is academic data, so the link must also allow academics
			if (!this.guardians.can(query.user().userId(), query.studentId(), GuardianPermission.VIEW_ACADEMICS)) {
				return List.of();
			}
			where = Frag.ofStudents(List.of(query.studentId()));
		}
		else {
			List<UUID> children = this.guardians.childrenOf(query.user().userId())
				.stream()
				.filter((g) -> g.allows(GuardianPermission.VIEW_ACADEMICS))
				.map(GuardianAccess.GuardianGrant::studentId)
				.toList();
			where = Frag.mine(query.user().userId(), children);
		}
		// the window is in instants, a lesson's day in its own zone: ask for a day more on each side and cut by instants below
		LocalDate from = query.from().atZone(ZoneOffset.UTC).toLocalDate().minusDays(1);
		LocalDate to = query.to().atZone(ZoneOffset.UTC).toLocalDate().plusDays(1);
		List<CalendarItem> out = new ArrayList<>();
		for (UUID school : schools) {
			Found found = this.queries.lessons(school, from, to, where, query.maxItems() + 1);
			for (Lesson lesson : found.lessons()) {
				if (lesson.startAt().isBefore(query.to()) && lesson.endAt().isAfter(query.from())) {
					out.add(item(school, lesson));
				}
			}
			if (out.size() > query.maxItems()) {
				return out.subList(0, query.maxItems() + 1);
			}
		}
		return out;
	}

	private static CalendarItem item(UUID school, Lesson l) {
		boolean changed = l.status() != LessonStatus.SCHEDULED;
		return new CalendarItem("TIMETABLE:" + l.id(), "TIMETABLE", "LESSON", l.subjectName(), l.className(), l.roomName(), school, "CLASS",
				null, null, l.classId(), false, l.startAt(), l.endAt(), null, null, l.timeZone(),
				(l.status() == LessonStatus.CANCELLED) ? "CANCELLED" : "SCHEDULED", null, null, false, changed, false, null, null, null);
	}

}
