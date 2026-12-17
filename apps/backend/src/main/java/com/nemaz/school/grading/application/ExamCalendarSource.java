package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.calendar.CalendarItem;
import com.nemaz.school.calendar.CalendarQuery;
import com.nemaz.school.calendar.CalendarSource;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Online exams as a source of the union calendar (R-17, source {@code EXAM_SITTING}, M42 follow-up): one timed item per scheduled
 * sitting, from the window's opening to its closing time, built from {@code exam_sittings} on every request (no copy in {@code events}),
 * placed in the class's campus zone (else the school's). The item carries the exam's title and the class name, never a code, a network, a
 * question, a duration or a mark. An exam closed early still shows with its planned window.
 *
 * <p>
 * <b>Whose items</b> (decided in SQL, only for schools where {@code grading} and {@code exams} are on, only sittings whose quiz is
 * given): the students ACTIVE in the class; the adults who act for such a student (an ACTIVE, unrestricted guardian link allowing
 * academics, with a child filter that child's only); the people who manage the sitting (the quiz's creator, the class's LEAD teacher,
 * holders of {@code school.exams.manage}); and, <b>once the exam is open</b>, the class's other teachers (CO_TEACHER; a
 * SUBJECT_TEACHER only for their own subject). Until then the paper is confidential to those who manage it ({@link ExamAccess}), and so
 * is the fact of the exam. With a child filter nothing but that child's exams comes back.
 */
@Component
@Transactional(readOnly = true)
class ExamCalendarSource implements CalendarSource {

	static final String KEY = "EXAM_SITTING";

	private final JdbcClient jdbc;

	private final ExamAccess exams;

	private final GuardianAccess guardians;

	private final Clock clock;

	ExamCalendarSource(JdbcClient jdbc, ExamAccess exams, GuardianAccess guardians, Clock clock) {
		this.jdbc = jdbc;
		this.exams = exams;
		this.guardians = guardians;
		this.clock = clock;
	}

	@Override
	public String key() {
		return KEY;
	}

	@Override
	public List<CalendarItem> items(CalendarQuery query) {
		List<UUID> schools = query.schoolIds().stream().filter(this.exams::enabled).sorted().toList();
		if (schools.isEmpty()) {
			return List.of();
		}
		UUID me = query.user().userId();
		List<String> audience = new ArrayList<>();
		List<UUID> children;
		List<UUID> managed = List.of();
		if (query.studentId() != null) {
			// the calendar checked the link; exams are academic data, so the link must also allow academics
			if (!this.guardians.can(me, query.studentId(), GuardianPermission.VIEW_ACADEMICS)) {
				return List.of();
			}
			children = List.of(query.studentId());
		}
		else {
			children = this.guardians.childrenOf(me)
				.stream()
				.filter((g) -> g.allows(GuardianPermission.VIEW_ACADEMICS))
				.map(GuardianAccess.GuardianGrant::studentId)
				.toList();
			managed = schools.stream().filter((s) -> this.exams.canManageExams(query.user(), s)).toList();
			audience.add("""
					exists (select 1 from class_students cs join school_students ss on ss.student_id = cs.student_id and ss.school_id = es.school_id and ss.status = 'ACTIVE'
					        where cs.class_id = es.class_id and cs.student_id = :me and cs.status = 'ACTIVE')""");
			audience.add("q.created_by = :me");
			audience.add("exists (select 1 from class_teachers ct where ct.class_id = es.class_id and ct.teacher_id = :me and ct.status = 'ACTIVE' and ct.role = 'LEAD')");
			if (!managed.isEmpty()) {
				audience.add("es.school_id in (:managed)");
			}
			// the class's other teachers only once the exam is open: until then the paper (and the exam) is for those who manage it
			audience.add("""
					(es.opens_at <= :now and exists (select 1 from class_teachers ct where ct.class_id = es.class_id and ct.teacher_id = :me and ct.status = 'ACTIVE'
					        and (ct.role = 'CO_TEACHER' or (ct.role = 'SUBJECT_TEACHER' and ct.subject_id = a.subject_id))))""");
		}
		if (!children.isEmpty()) {
			audience.add("""
					exists (select 1 from class_students gc join school_students gs on gs.student_id = gc.student_id and gs.school_id = es.school_id and gs.status = 'ACTIVE'
					        where gc.class_id = es.class_id and gc.student_id in (:children) and gc.status = 'ACTIVE')""");
		}
		if (audience.isEmpty()) {
			return List.of();
		}
		List<CalendarItem> out = new ArrayList<>();
		JdbcClient.StatementSpec spec = this.jdbc.sql("""
				select es.id, es.school_id, es.class_id, es.opens_at, es.closes_at, q.title, cl.name as class_name, coalesce(c.timezone, sc.timezone) as timezone
				from exam_sittings es join quizzes q on q.id = es.quiz_id join assessments a on a.id = es.assessment_id
				join classes cl on cl.id = es.class_id join schools sc on sc.id = es.school_id
				left join campuses c on c.id = cl.campus_id and c.school_id = es.school_id
				where es.school_id in (:schools) and es.status = 'SCHEDULED' and q.status = 'PUBLISHED'
				  and es.opens_at < :to and es.closes_at > :from and (""" + String.join(" or ", audience) + """
				)
				order by es.opens_at, es.id limit :max""")
			.param("schools", schools)
			.param("from", Timestamp.from(query.from()))
			.param("to", Timestamp.from(query.to()))
			.param("max", query.maxItems() + 1);
		if (query.studentId() == null) {
			spec = spec.param("me", me).param("now", Timestamp.from(this.clock.instant()));
			if (!managed.isEmpty()) {
				spec = spec.param("managed", managed);
			}
		}
		if (!children.isEmpty()) {
			spec = spec.param("children", children);
		}
		spec.query((rs) -> {
			Instant opens = Rows.instant(rs, "opens_at");
			out.add(new CalendarItem("EXAM_SITTING:" + Rows.uuid(rs, "id"), KEY, "EXAM", rs.getString("title"), rs.getString("class_name"), null,
					Rows.uuid(rs, "school_id"), "CLASS", null, null, Rows.uuid(rs, "class_id"), false, opens, Rows.instant(rs, "closes_at"), null, null,
					rs.getString("timezone"), "SCHEDULED", null, null, false, false, false, null, null, null));
		});
		return out;
	}

}
