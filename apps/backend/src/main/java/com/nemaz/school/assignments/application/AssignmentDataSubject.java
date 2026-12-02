package com.nemaz.school.assignments.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The assignments module's data-subject hook (M21a checklist; spec section 131).
 * <p>
 * <b>Export</b>, the person's own data only: the attempts the person made as a student (the text, the teacher's feedback to them,
 * the state, who handed it in as a role, the ids of the files) and the assignments they authored as a teacher. Never another
 * child's attempt, never the names of classmates or of the students an assignment was addressed to, and never the work a guardian
 * handed in for a <em>child</em> (that is the child's, not the guardian's).
 * <p>
 * <b>Erasure</b> (idempotent; rows of a school under a legal hold are left alone and reported as LEGAL_HOLD):
 * <ul>
 * <li>the person's attempts as a student are deleted with their files (the media module discards the files; media under a legal
 * hold stays) and the person is removed from the lists of students an assignment addresses;</li>
 * <li>the person's id is cleared from the attempts of children they started, handed in or returned (a guardian's help, a
 * teacher's review);</li>
 * <li>the assignments a teacher set stay: they are the school's class content and hold no personal data but the author's id,
 * which refers to the account row that governance anonymizes.</li>
 * </ul>
 */
@Component
class AssignmentDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final AssignmentFiles files;

	AssignmentDataSubject(JdbcClient jdbc, AssignmentFiles files) {
		this.jdbc = jdbc;
		this.files = files;
	}

	@Override
	public String module() {
		return "assignments";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> attempts = this.jdbc.sql("""
				select s.id, s.assignment_id, s.school_id, s.attempt_number, s.status, s.is_late, s.text_content, s.feedback, s.submitted_at,
				       s.returned_at, s.created_at,
				       case when s.submitted_by is null then null when s.submitted_by = s.student_id then 'STUDENT' else 'GUARDIAN' end as by_role
				from assignment_submissions s where s.student_id = :id order by s.created_at, s.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				UUID submission = Rows.uuid(rs, "id");
				row.put("id", submission.toString());
				row.put("assignmentId", Rows.uuid(rs, "assignment_id").toString());
				row.put("schoolId", Rows.uuid(rs, "school_id").toString());
				row.put("attempt", rs.getInt("attempt_number"));
				row.put("status", rs.getString("status"));
				row.put("late", rs.getBoolean("is_late"));
				put(row, "text", rs.getString("text_content"));
				put(row, "feedback", rs.getString("feedback"));
				put(row, "handedInBy", rs.getString("by_role"));
				put(row, "submittedAt", instant(rs.getTimestamp("submitted_at")));
				put(row, "returnedAt", instant(rs.getTimestamp("returned_at")));
				row.put("startedAt", instant(rs.getTimestamp("created_at")));
				return row;
			})
			.list();
		for (Map<String, Object> row : attempts) {
			List<String> media = this.files.idsOf(Owner.SUBMISSION, UUID.fromString((String) row.get("id"))).stream().map(UUID::toString).toList();
			row.put("fileIds", media);
		}
		List<Map<String, Object>> authored = this.jdbc.sql("""
				select id, school_id, class_id, assignment_type, title, instructions, status, due_at, published_at, created_at
				from assignments where created_by = :id order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", Rows.uuid(rs, "id").toString());
				row.put("schoolId", Rows.uuid(rs, "school_id").toString());
				row.put("classId", Rows.uuid(rs, "class_id").toString());
				row.put("type", rs.getString("assignment_type"));
				row.put("title", rs.getString("title"));
				put(row, "instructions", rs.getString("instructions"));
				row.put("status", rs.getString("status"));
				put(row, "dueAt", instant(rs.getTimestamp("due_at")));
				put(row, "publishedAt", instant(rs.getTimestamp("published_at")));
				row.put("createdAt", instant(rs.getTimestamp("created_at")));
				return row;
			})
			.list();
		Map<String, Object> data = new LinkedHashMap<>();
		if (!attempts.isEmpty()) {
			data.put("submissions", attempts);
		}
		if (!authored.isEmpty()) {
			data.put("assignmentsAuthored", authored);
		}
		return data.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		boolean any = false;
		// the person's own attempts: the files first, then the rows (the attachment rows cascade)
		List<UUID> attempts = this.jdbc.sql("select id from assignment_submissions where student_id = :id and not (school_id = any(:held)) order by id")
			.param("id", id)
			.param("held", held)
			.query(UUID.class)
			.list();
		for (UUID attempt : attempts) {
			this.files.discardAll(Owner.SUBMISSION, attempt);
		}
		if (!attempts.isEmpty()) {
			this.jdbc.sql("delete from assignment_submissions where id = any(:ids)").param("ids", attempts.toArray(UUID[]::new)).update();
			any = true;
		}
		// the lists of addressed students
		any |= this.jdbc.sql("delete from assignment_targets where student_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update() > 0;
		// what the person did for children: started, handed in, returned (marked_by stays: a MISSING mark needs it, and the id refers to an anonymized account)
		any |= this.jdbc.sql("""
				update assignment_submissions set created_by = case when created_by = :id then null else created_by end,
				  submitted_by = case when submitted_by = :id then null else submitted_by end,
				  returned_by = case when returned_by = :id then null else returned_by end
				where (created_by = :id or submitted_by = :id or returned_by = :id) and not (school_id = any(:held))""")
			.param("id", id)
			.param("held", held)
			.update() > 0;
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean heldRows = this.jdbc.sql("""
				select exists (select 1 from assignment_submissions where school_id = any(:held)
				  and (student_id = :id or created_by = :id or submitted_by = :id or returned_by = :id))
				  or exists (select 1 from assignment_targets where student_id = :id and school_id = any(:held))""")
			.param("id", id)
			.param("held", held)
			.query(Boolean.class)
			.single();
		if (heldRows) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		return ErasureResult.of(any, kept);
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

	private static String instant(java.sql.Timestamp t) {
		return (t == null) ? null : t.toInstant().toString();
	}

}
