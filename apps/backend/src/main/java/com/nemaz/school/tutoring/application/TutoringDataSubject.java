package com.nemaz.school.tutoring.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tutoring module's part of data governance (M21a rules, M44).
 * <ul>
 * <li><b>Export</b> (the person as a booking adult): the learners they hold (the kind, and for a child they added the first name, the
 * month and year of birth and the grade level id; for a linked child only the child's id, which the guardian already knows). Never
 * what the school records say about a linked child (that is the school's record and the child's own export), and never another
 * person's learner.</li>
 * <li><b>Erasure:</b> the learners the person holds are deleted; so are learners that <em>point at</em> the person as a linked child
 * (a child erased from the platform leaves no marketplace trace). Idempotent. Later milestones (bookings and their money records) add
 * what must be kept and say so in the result.</li>
 * </ul>
 */
@Component
class TutoringDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	TutoringDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "tutoring";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> learners = this.jdbc.sql("""
				select id, kind, student_id, first_name, birth_year, birth_month, grade_level_id, created_at from tutoring_learners
				 where owner_user_id = :id order by created_at, id""")
			.param("id", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("kind", rs.getString("kind"));
				put(row, "studentId", rs.getObject("student_id"));
				put(row, "firstName", rs.getString("first_name"));
				put(row, "birthYear", rs.getObject("birth_year"));
				put(row, "birthMonth", rs.getObject("birth_month"));
				put(row, "gradeLevelId", rs.getObject("grade_level_id"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		return learners.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), Map.of("learners", learners));
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		int removed = this.jdbc.sql("delete from tutoring_learners where owner_user_id = :id or student_id = :id").param("id", id).update();
		return ErasureResult.of(removed > 0, java.util.Set.of());
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, (value instanceof UUID) ? value.toString() : value);
		}
	}

}
