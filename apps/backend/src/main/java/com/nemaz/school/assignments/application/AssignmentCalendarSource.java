package com.nemaz.school.assignments.application;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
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
 * The due dates of assignments as a source of the union calendar (R-17, source {@code ASSIGNMENT}): one item per PUBLISHED or CLOSED
 * assignment with a due date, built from the assignment's own table on every request (no copies in {@code events}), placed in the
 * class's campus zone (else the school's). The item is a <b>due moment</b>: {@code startAt} equals {@code endAt}.
 *
 * <p>
 * <b>Whose items:</b> decided in SQL by {@link AssignmentAudience#readable}, the same predicate as the assignment list: a student's
 * own addressed assignments, those of the caller's children (guardians with an ACTIVE, unrestricted link that allows academics; with a
 * child filter, that child's only), and the assignments of the classes the caller teaches. Only schools where assignments are switched on
 * contribute. A classmate who is not addressed sees nothing.
 */
@Component
@Transactional(readOnly = true)
class AssignmentCalendarSource implements CalendarSource {

	private final JdbcClient jdbc;

	private final AssignmentAudience audience;

	private final AssignmentAccess access;

	private final GuardianAccess guardians;

	AssignmentCalendarSource(JdbcClient jdbc, AssignmentAudience audience, AssignmentAccess access, GuardianAccess guardians) {
		this.jdbc = jdbc;
		this.audience = audience;
		this.access = access;
		this.guardians = guardians;
	}

	@Override
	public String key() {
		return "ASSIGNMENT";
	}

	@Override
	public List<CalendarItem> items(CalendarQuery query) {
		List<UUID> schools = query.schoolIds().stream().filter(this.access::enabled).sorted().toList();
		if (schools.isEmpty()) {
			return List.of();
		}
		SqlFragment readable = this.audience.readable(query.user(), "a");
		Map<String, Object> params = new HashMap<>(readable.params());
		String child = "";
		if (query.studentId() != null) {
			// the calendar checked the link; assignments are academic data, so the link must also allow academics
			if (!this.guardians.can(query.user().userId(), query.studentId(), GuardianPermission.VIEW_ACADEMICS)) {
				return List.of();
			}
			child = " and exists (select 1 from class_students cc where cc.class_id = a.class_id and cc.student_id = :cal_child and cc.status = 'ACTIVE')"
					+ " and (a.assigned_to_all or exists (select 1 from assignment_targets ct where ct.assignment_id = a.id and ct.student_id = :cal_child))";
			params.put("cal_child", query.studentId());
		}
		// The date a person sees is THEIR deadline (M17c): a child's own (or their group's extended) one, through the one effective-deadline
		// definition; a teacher sees the assignment's own, and a classmate never sees anybody's extension. A caller who acts for several
		// children of the assignment sees the earliest of their deadlines.
		String dueSql = (query.studentId() != null) ? "assignment_effective_due(a.id, :cal_child)"
				: "coalesce(case when (" + this.audience.reviewers(query.user(), "a").sql() + ") then a.due_at else (select min(assignment_effective_due(a.id, au_x.student_id))"
						+ " from (" + this.audience.actors("a") + ") au_x) end, a.due_at)";
		List<CalendarItem> out = new ArrayList<>();
		this.jdbc.sql("""
				select a.id, a.school_id, a.class_id, a.assignment_type, a.title, x.due as due_at, c.name as class_name,
				  coalesce(cam.timezone, s.timezone) as timezone
				from assignments a join classes c on c.id = a.class_id join schools s on s.id = a.school_id
				left join campuses cam on cam.id = c.campus_id
				cross join lateral (select""" + " " + dueSql + " " + """
				as due) x
				where a.school_id in (:schools) and a.status in ('PUBLISHED', 'CLOSED') and x.due >= :from and x.due < :to and ("""
				+ readable.sql() + ")" + child + " order by x.due, a.id limit :max")
			.param("schools", schools)
			.param("from", Timestamp.from(query.from()))
			.param("to", Timestamp.from(query.to()))
			.param("max", query.maxItems() + 1)
			.params(params)
			.query((rs) -> {
				java.time.Instant due = Rows.instant(rs, "due_at");
				out.add(new CalendarItem("ASSIGNMENT:" + Rows.uuid(rs, "id"), "ASSIGNMENT", rs.getString("assignment_type"), rs.getString("title"),
						rs.getString("class_name"), null, Rows.uuid(rs, "school_id"), "CLASS", null, null, Rows.uuid(rs, "class_id"), false, due,
						due, null, null, rs.getString("timezone"), "SCHEDULED", null, null, false, false, false, null, null, null));
			});
		return out;
	}

}
