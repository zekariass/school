package com.nemaz.school.timetable.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The timetable module's data-subject hook (M21b; M37a/M37b). The module holds the school's bell schedules, rooms and timetable
 * versions with their lessons (class, subject, room, weekday, period) and, for a teacher, which lessons they teach
 * ({@code timetable_entry_teachers}), the weekly period target a teacher was given for a class and subject, the one-day changes
 * that name them as the substitute, the academic plan's creator and publisher, and the periods a teacher cannot teach
 * ({@code teacher_unavailability}, M38; the generator's jobs hold only the id of the manager who asked, a school record).
 * <b>No child's data</b>: a lesson belongs to a class, never to a student.
 * <ul>
 * <li><b>Export</b> (staff only; a student or guardian has nothing here): the lessons they teach in the school's timetable
 * versions (version status, weekday, period, class, subject, role), the period targets assigned to them, the one-day substitutions
 * and changes that name them (date, kind, reason code), the timetable versions and plans they published, and the periods they
 * cannot teach (weekday, period).</li>
 * <li><b>Erasure:</b> nothing is changed. The timetable is the school's operating schedule: removing a teacher from a lesson
 * would leave a published lesson without a teacher and change what students and parents see, which is the school's decision,
 * not an erasure's (the school approves the erasure, and the head of timetable reassigns). The rows hold ids, weekdays and
 * periods against an id whose account is anonymized and whose staff record is stripped, so they name nobody
 * ({@link RetainedReason#LEGAL_RECORD}). The periods a teacher cannot teach are their own constraint, not the schedule: they are
 * deleted (a generator run then simply no longer avoids them), and a manager's id on another teacher's period is cleared.
 * Idempotent.</li>
 * </ul>
 */
@Component
class TimetableDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	TimetableDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "timetable";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "lessonsYouTeach", ExportRows.list(this.jdbc, """
				select t.school_id, v.status as version_status, t.weekday, t.period_id, e.class_id, e.subject_id, t.role
				from timetable_entry_teachers t join timetable_entries e on e.id = t.entry_id and e.school_id = t.school_id
				join timetable_versions v on v.id = t.timetable_version_id and v.school_id = t.school_id
				where t.teacher_id = :u order by v.status, t.weekday, t.period_id""", "u", u));
		ExportRows.putIfAny(data, "periodTargets", ExportRows.list(this.jdbc, """
				select school_id, class_id, subject_id, periods_per_week, max_per_day from subject_period_requirements
				where teacher_id = :u order by class_id, subject_id""", "u", u));
		ExportRows.putIfAny(data, "oneDayChanges", ExportRows.list(this.jdbc, """
				select school_id, on_date, override_type, reason_code from timetable_overrides
				where substitute_teacher_id = :u order by on_date, id""", "u", u));
		ExportRows.putIfAny(data, "publishedVersions", ExportRows.list(this.jdbc, """
				select id, school_id, status, effective_from, published_at from timetable_versions where published_by = :u
				order by published_at, id""", "u", u));
		ExportRows.putIfAny(data, "academicPlans", ExportRows.list(this.jdbc, """
				select id, school_id, status, published_at from academic_plans where created_by = :u or published_by = :u order by id""",
				"u", u));
		ExportRows.putIfAny(data, "unavailablePeriods", ExportRows.list(this.jdbc, """
				select school_id, weekday, period_no from teacher_unavailability where teacher_id = :u
				order by school_id, weekday, period_no nulls first""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		// the teacher's own "cannot teach" periods go; a manager's id on someone else's period is cleared (the column is nullable)
		int removed = this.jdbc.sql("delete from teacher_unavailability where teacher_id = :u").param("u", u).update();
		int cleared = this.jdbc.sql("update teacher_unavailability set created_by = null where created_by = :u").param("u", u).update();
		boolean kept = this.jdbc.sql("""
				select exists (select 1 from timetable_entry_teachers where teacher_id = :u)
				    or exists (select 1 from subject_period_requirements where teacher_id = :u)
				    or exists (select 1 from timetable_overrides where substitute_teacher_id = :u or created_by = :u)
				    or exists (select 1 from timetable_versions where published_by = :u)
				    or exists (select 1 from academic_plans where created_by = :u or published_by = :u)""")
			.param("u", u)
			.query(Boolean.class)
			.single();
		if (kept) {
			return (removed + cleared) > 0 ? ErasureResult.partlyRetained(Set.of(RetainedReason.LEGAL_RECORD))
					: ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD));
		}
		return (removed + cleared) > 0 ? ErasureResult.erased() : ErasureResult.nothingHeld();
	}

}
