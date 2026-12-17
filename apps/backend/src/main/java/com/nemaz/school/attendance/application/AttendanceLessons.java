package com.nemaz.school.attendance.application;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.timetable.PublishedLessons;
import com.nemaz.school.timetable.PublishedLessons.DayLesson;
import com.nemaz.school.timetable.PublishedLessons.LessonState;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "My lessons" of a day (M7d, linked to the timetable of M37): the lessons the caller teaches on a school-local date, each with
 * the slot of its period roll, whether the roll was taken and whether the caller may take it. It reads the timetable only through
 * {@link PublishedLessons#taughtOn} and answers only about the caller themself, so it needs no permission beyond seeing the
 * school; a person who teaches nothing, or a school without a published timetable, gets an empty list.
 * <p>
 * It adds no right to take a roll: {@code canTake} is the rule of {@link AttendanceAccess#takeableClass}. A substitute who is
 * not a teacher of the class sees the lesson they cover, with {@code canTake} false (the class's access rules are the class's).
 */
@Service
@Transactional(readOnly = true)
public class AttendanceLessons {

	private final AttendanceAccess access;

	private final SchoolTime time;

	private final PublishedLessons timetable;

	private final JdbcClient jdbc;

	AttendanceLessons(AttendanceAccess access, SchoolTime time, PublishedLessons timetable, JdbcClient jdbc) {
		this.access = access;
		this.time = time;
		this.timetable = timetable;
		this.jdbc = jdbc;
	}

	@Schema(description = "One lesson the caller teaches on the date, as the period roll it leads to")
	public record MyLesson(@NotNull UUID classId, @NotNull String className, @NotNull String slot, int periodNo, @NotNull UUID subjectId,
			String subjectName, @NotNull Instant startsAt, @NotNull Instant endsAt,
			@Schema(description = "SCHEDULED, SUBSTITUTED (the caller covers it) or ROOM_CHANGED") @NotNull String state,
			@Schema(description = "A roll already exists for this class, date and slot") boolean taken,
			@Schema(description = "Students marked on that roll (0 while there is none)") int marked,
			@Schema(description = "The caller may take this class's roll (the usual rule: its teachers, class managers, attendance managers)") boolean canTake) {
	}

	@Schema(description = "The lessons the caller teaches on a school-local date, in period order, for taking attendance. Empty when the school has no published timetable that day, the timetable is off or the caller teaches nothing. Periods beyond the eighth have no roll slot and are not listed; cancelled lessons are not listed")
	public record MyLessons(@NotNull LocalDate date, @NotNull String timeZone, @NotNull List<MyLesson> lessons) {
	}

	public MyLessons mine(CurrentUser user, UUID schoolId, LocalDate date) {
		if (!this.access.gate().canSee(user, schoolId)) {
			throw ApiException.notFound("school.not_found");
		}
		this.access.requireFeature(schoolId);
		ZoneId zone = this.time.zoneOfSchool(schoolId);
		LocalDate day = (date != null) ? date : this.time.today(zone);
		if (day.isAfter(this.time.dateOf(this.time.now().plus(RollService.FUTURE_TOLERANCE), zone))) {
			throw ApiException.conflict("attendance.date_in_future");
		}
		if (day.isBefore(this.time.today(zone).minusDays(RollService.MAX_DAYS_BACK))) {
			throw ApiException.badRequest("attendance.date_too_old");
		}
		List<DayLesson> taught = this.timetable.taughtOn(schoolId, user.userId(), day)
			.stream()
			.filter((l) -> l.state() != LessonState.CANCELLED && AttendanceSlots.slotOf(l.periodNo()) != null)
			.toList();
		Map<String, int[]> rolls = rolls(taught, day);
		Map<UUID, Boolean> mayTake = new HashMap<>();
		List<MyLesson> lessons = new ArrayList<>();
		for (DayLesson l : taught) {
			String slot = AttendanceSlots.slotOf(l.periodNo());
			int[] roll = rolls.get(l.classId() + "/" + slot);
			boolean canTake = mayTake.computeIfAbsent(l.classId(), (classId) -> this.access.classes()
				.find(classId)
				.filter((ref) -> ref.schoolId().equals(schoolId))
				.map((ref) -> this.access.mayTake(user, schoolId, ref))
				.orElse(false));
			lessons.add(new MyLesson(l.classId(), l.className(), slot, l.periodNo(), l.subjectId(), l.subjectName(), l.startAt(), l.endAt(),
					l.state().name(), roll != null, (roll != null) ? roll[0] : 0, canTake));
		}
		return new MyLessons(day, zone.getId(), List.copyOf(lessons));
	}

	/** {@code classId/slot} to {marked} for the rolls that exist on the date. */
	private Map<String, int[]> rolls(List<DayLesson> taught, LocalDate day) {
		Map<String, int[]> out = new HashMap<>();
		List<UUID> classIds = taught.stream().map(DayLesson::classId).distinct().toList();
		if (classIds.isEmpty()) {
			return out;
		}
		this.jdbc.sql("""
				select s.class_id, s.slot, count(r.id) as marked from attendance_sessions s
				left join attendance_records r on r.attendance_session_id = s.id
				where s.class_id in (:classes) and s.attendance_date = :day group by s.class_id, s.slot""")
			.param("classes", classIds)
			.param("day", Date.valueOf(day))
			.query((rs) -> {
				out.put(rs.getString("class_id") + "/" + rs.getString("slot"), new int[] { rs.getInt("marked") });
			});
		return out;
	}

}
