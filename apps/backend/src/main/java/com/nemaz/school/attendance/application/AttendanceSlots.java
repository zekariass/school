package com.nemaz.school.attendance.application;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.timetable.PublishedLessons;
import com.nemaz.school.timetable.PublishedLessons.ClassDay;
import com.nemaz.school.timetable.PublishedLessons.DayLesson;
import com.nemaz.school.timetable.PublishedLessons.LessonState;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The slots a class may take a roll for on a school-local date: the one place that links per-period rolls (M7d) to the
 * published timetable (M37). Attendance depends on the timetable only through the top-level port {@link PublishedLessons}.
 * <ul>
 * <li><b>No published timetable for the class on that date</b> (the feature is off, no version applies, or the class is in none):
 * exactly the school's {@code attendance.slots}, as before.</li>
 * <li><b>Timetabled class:</b> the school's slots that are not periods (DAY, AM, PM) stay, in their order; the period slots
 * {@code P1..P8} are replaced by the periods of the lessons of that day ({@code Pn} for period number n; a cancelled lesson is not
 * offered, a substituted or moved one is). A period beyond 8 has no slot code and is not offered. A slot that already has a roll
 * for the class and date stays offered, so a roll taken before the timetable (or for a lesson cancelled afterwards) can still be
 * read and corrected. When nothing is left (a school that takes attendance only per period, on a day without lessons) the
 * configured slots are offered, so there is always a slot to take a make-up roll for.</li>
 * </ul>
 * Who may take a roll is not decided here and does not depend on the lesson: the timetable only says which periods exist and
 * which subject each one is.
 */
@Component
@Transactional(readOnly = true)
class AttendanceSlots {

	private final AttendanceSettings settings;

	private final PublishedLessons timetable;

	private final JdbcClient jdbc;

	AttendanceSlots(AttendanceSettings settings, PublishedLessons timetable, JdbcClient jdbc) {
		this.settings = settings;
		this.timetable = timetable;
		this.jdbc = jdbc;
	}

	/** A lesson of the day as a period of the roll; {@code taken}: a roll already exists for the slot. */
	record Period(String slot, int periodNo, UUID subjectId, String subjectName, Instant startAt, Instant endAt, LessonState state,
			List<UUID> teacherIds, boolean taken) {
	}

	/** The slots offered, and the lesson behind each period slot (empty when the class has no published timetable that day). */
	record DaySlots(List<String> slots, Map<String, Period> periods, boolean timetabled) {

		Period period(String slot) {
			return this.periods.get(slot);
		}

	}

	/** {@code Pn} for the period number n of a lesson, null when the period has no slot code (only P1..P8 exist). */
	static String slotOf(int periodNo) {
		return (periodNo >= 1 && periodNo <= 8) ? "P" + periodNo : null;
	}

	static boolean isPeriod(String slot) {
		return slot.matches("P[1-8]");
	}

	DaySlots of(UUID schoolId, UUID classId, LocalDate date) {
		List<String> configured = this.settings.slots(schoolId);
		ClassDay day = this.timetable.classDay(schoolId, classId, date);
		if (!day.timetabled()) {
			return new DaySlots(configured, Map.of(), false);
		}
		Set<String> rolled = new LinkedHashSet<>(this.jdbc
			.sql("select slot from attendance_sessions where class_id = :class and attendance_date = :date")
			.param("class", classId)
			.param("date", Date.valueOf(date))
			.query(String.class)
			.list());
		Map<String, Period> periods = new LinkedHashMap<>();
		day.lessons()
			.stream()
			.filter((l) -> l.state() != LessonState.CANCELLED && slotOf(l.periodNo()) != null)
			.sorted(Comparator.comparingInt(DayLesson::periodNo))
			.forEach((l) -> periods.put(slotOf(l.periodNo()), new Period(slotOf(l.periodNo()), l.periodNo(), l.subjectId(),
					l.subjectName(), l.startAt(), l.endAt(), l.state(), l.teacherIds(), rolled.contains(slotOf(l.periodNo())))));
		Set<String> wholeDay = new LinkedHashSet<>();
		configured.stream().filter((s) -> !isPeriod(s)).forEach(wholeDay::add);
		rolled.stream().filter((s) -> !isPeriod(s)).forEach(wholeDay::add);
		Set<String> periodSlots = new LinkedHashSet<>(periods.keySet());
		rolled.stream().filter(AttendanceSlots::isPeriod).forEach(periodSlots::add);
		List<String> slots = new ArrayList<>(wholeDay);
		periodSlots.stream().sorted().forEach(slots::add);
		if (slots.isEmpty()) {
			slots = configured;
		}
		return new DaySlots(List.copyOf(slots), Collections.unmodifiableMap(periods), true);
	}

}
