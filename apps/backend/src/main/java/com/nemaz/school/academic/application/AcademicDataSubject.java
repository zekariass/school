package com.nemaz.school.academic.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * The academic module's data-subject hook (M21b). The module holds the school's structure (years, grades, subjects, classes: no
 * personal data) and, per person, the roster rows: which classes a student is or was in, which classes a teacher teaches or taught,
 * the saved groups a teacher made of a class, and the classes and groups a person created.
 * <ul>
 * <li><b>Export</b>, the person's own rows only: the classes they are or were in as a student (class name, status, dates, why they
 * left), the classes they teach or taught (role, status, dates), the saved groups they belong to (ids only: the name of a group
 * is the teacher's label for it and may say something about a child that the child never saw), and the classes and groups they
 * created (names). Never another member of a class or group.</li>
 * <li><b>Erasure:</b> a student's saved-group memberships are deleted; the open class memberships (student and teacher) are
 * ended, as when the person leaves the school ({@code LEFT_SCHOOL}); the history rows stay as the school's enrolment record: they
 * hold only ids and dates, and the account they point at is anonymized by the identity hook. Rows of a school under a legal hold
 * are not touched ({@link RetainedReason#LEGAL_HOLD}). The groups and classes a person created stay (school records without
 * personal values). Idempotent. Runs late ({@link #order()}) so that the other hooks can still use the rosters.</li>
 * </ul>
 */
@Component
class AcademicDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final Clock clock;

	AcademicDataSubject(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "academic";
	}

	@Override
	public int order() {
		return 900;
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "classesAsStudent", ExportRows.list(this.jdbc, """
				select cs.class_id, c.school_id, c.name as class_name, cs.status, cs.joined_at, cs.left_at, cs.left_reason
				from class_students cs join classes c on c.id = cs.class_id and c.school_id = cs.school_id
				where cs.student_id = :u order by cs.joined_at, cs.id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "classesAsTeacher", ExportRows.list(this.jdbc, """
				select ct.class_id, c.school_id, c.name as class_name, ct.role, ct.status, ct.joined_at, ct.left_at
				from class_teachers ct join classes c on c.id = ct.class_id and c.school_id = ct.school_id
				where ct.teacher_id = :u order by ct.joined_at, ct.id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "groupMemberships", ExportRows.list(this.jdbc, """
				select m.group_id, g.class_id from student_group_members m join student_groups g on g.id = m.group_id
				where m.student_id = :u order by g.created_at, g.id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "classesCreated", ExportRows.list(this.jdbc, """
				select id, school_id, name, status, created_at from classes where created_by = :u order by created_at, id""",
				"u", subject.userId()));
		ExportRows.putIfAny(data, "groupsCreated", ExportRows.list(this.jdbc, """
				select id, class_id, school_id, name, created_at from student_groups where created_by = :u order by created_at, id""",
				"u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		boolean any = false;
		boolean held = false;
		Timestamp now = Timestamp.from(this.clock.instant());
		List<UUID> heldSchools = List.copyOf(context.heldSchools());
		// the group memberships of the child (a teacher's own labels)
		int groups = this.jdbc.sql("""
				delete from student_group_members m using student_groups g
				where g.id = m.group_id and m.student_id = :u and not (g.school_id = any(:held))""")
			.param("u", id)
			.param("held", heldSchools.toArray(UUID[]::new))
			.update();
		any |= groups > 0;
		// the open memberships end like a departure; the history stays (ids and dates only)
		int students = this.jdbc.sql("""
				update class_students set status = 'FORMER', left_at = :now, left_reason = 'LEFT_SCHOOL', updated_at = :now, version = version + 1
				where student_id = :u and status in ('PENDING', 'ACTIVE') and not (school_id = any(:held))""")
			.param("u", id)
			.param("now", now)
			.param("held", heldSchools.toArray(UUID[]::new))
			.update();
		int teachers = this.jdbc.sql("""
				update class_teachers set status = 'FORMER', left_at = :now, updated_at = :now, version = version + 1
				where teacher_id = :u and status in ('PENDING', 'ACTIVE') and not (school_id = any(:held))""")
			.param("u", id)
			.param("now", now)
			.param("held", heldSchools.toArray(UUID[]::new))
			.update();
		any |= students > 0 || teachers > 0;
		if (!heldSchools.isEmpty()) {
			held = this.jdbc.sql("""
					select exists (select 1 from class_students where student_id = :u and school_id = any(:held)
					                  and status in ('PENDING', 'ACTIVE'))
					    or exists (select 1 from class_teachers where teacher_id = :u and school_id = any(:held)
					                  and status in ('PENDING', 'ACTIVE'))
					    or exists (select 1 from student_group_members m join student_groups g on g.id = m.group_id
					                  where m.student_id = :u and g.school_id = any(:held))""")
				.param("u", id)
				.param("held", heldSchools.toArray(UUID[]::new))
				.query(Boolean.class)
				.single();
		}
		return held ? (any ? ErasureResult.partlyRetained(java.util.Set.of(RetainedReason.LEGAL_HOLD))
				: ErasureResult.retained(java.util.Set.of(RetainedReason.LEGAL_HOLD))) : (any ? ErasureResult.erased() : ErasureResult.nothingHeld());
	}

}
