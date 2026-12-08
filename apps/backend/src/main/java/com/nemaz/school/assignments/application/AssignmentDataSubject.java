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
		// group work (M17c): the person's own membership, their own result and contributions, and their own extended deadlines; never the
		// work of the group (it holds teammates' words), the names of teammates or the reason of anybody else's extension
		List<Map<String, Object>> groups = this.jdbc.sql("""
				select gm.assignment_id, gm.group_id, g.name, gm.added_at,
				       coalesce(adj.score, m.score) as score, adj.score is not null as adjusted
				from assignment_group_members gm join assignment_groups g on g.id = gm.group_id
				left join assignment_group_marks m on m.group_id = gm.group_id
				left join assignment_group_mark_adjustments adj on adj.group_id = gm.group_id and adj.student_id = gm.student_id
				where gm.student_id = :id order by gm.added_at, gm.group_id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("assignmentId", Rows.uuid(rs, "assignment_id").toString());
				row.put("groupId", Rows.uuid(rs, "group_id").toString());
				row.put("label", rs.getString("name"));
				row.put("joinedAt", instant(rs.getTimestamp("added_at")));
				if (rs.getBigDecimal("score") != null) {
					row.put("result", rs.getBigDecimal("score").toPlainString());
					row.put("resultAdjusted", rs.getBoolean("adjusted"));
				}
				return row;
			})
			.list();
		List<Map<String, Object>> contributions = this.jdbc.sql("""
				select s.assignment_id, c.submission_id, c.action, c.version, c.on_behalf, c.at
				from submission_contributions c join assignment_submissions s on s.id = c.submission_id
				where c.student_id = :id order by c.at, c.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("assignmentId", Rows.uuid(rs, "assignment_id").toString());
				row.put("submissionId", Rows.uuid(rs, "submission_id").toString());
				row.put("action", rs.getString("action"));
				row.put("version", rs.getInt("version"));
				row.put("byAdult", rs.getBoolean("on_behalf"));
				row.put("at", instant(rs.getTimestamp("at")));
				return row;
			})
			.list();
		List<Map<String, Object>> extensions = this.jdbc.sql("""
				select h.assignment_id, h.action, h.old_due_at, h.new_due_at, h.old_late_until, h.new_late_until, h.at,
				       case when h.student_id = :id then h.reason_code end as reason_code
				from assignment_extension_history h
				where h.student_id = :id
				   or h.group_id in (select group_id from assignment_group_members where student_id = :id)
				order by h.at, h.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("assignmentId", Rows.uuid(rs, "assignment_id").toString());
				row.put("action", rs.getString("action"));
				put(row, "oldDueAt", instant(rs.getTimestamp("old_due_at")));
				put(row, "newDueAt", instant(rs.getTimestamp("new_due_at")));
				put(row, "oldLateUntil", instant(rs.getTimestamp("old_late_until")));
				put(row, "newLateUntil", instant(rs.getTimestamp("new_late_until")));
				put(row, "reason", rs.getString("reason_code"));
				row.put("at", instant(rs.getTimestamp("at")));
				return row;
			})
			.list();
		Map<String, Object> data = new LinkedHashMap<>();
		if (!groups.isEmpty()) {
			data.put("groups", groups);
		}
		if (!contributions.isEmpty()) {
			data.put("groupContributions", contributions);
		}
		if (!extensions.isEmpty()) {
			data.put("extendedDeadlines", extensions);
		}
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
		// group work (M17c): the person's membership, contributions, adjusted mark and extended deadlines go; the group's shared work
		// stays with the other members (it holds their words too), and a group left with nobody takes its work with it
		List<UUID> groups = this.jdbc.sql("select group_id from assignment_group_members where student_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.query(UUID.class)
			.list();
		for (String table : List.of("submission_contributions", "assignment_extension_history", "assignment_extensions", "assignment_group_history")) {
			any |= this.jdbc.sql("delete from " + table + " where student_id = :id and not (school_id = any(:held))")
				.param("id", id)
				.param("held", held)
				.update() > 0;
		}
		any |= this.jdbc.sql("delete from assignment_group_members where student_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update() > 0;
		for (UUID group : groups) {
			boolean empty = !this.jdbc.sql("select exists (select 1 from assignment_group_members where group_id = :g)")
				.param("g", group)
				.query(Boolean.class)
				.single();
			if (empty) {
				List<UUID> work = this.jdbc.sql("select id from assignment_submissions where group_id = :g").param("g", group).query(UUID.class).list();
				for (UUID submission : work) {
					this.files.discardAll(Owner.SUBMISSION, submission);
				}
				this.jdbc.sql("delete from assignment_submissions where group_id = :g").param("g", group).update();
				this.jdbc.sql("delete from assignment_groups where id = :g").param("g", group).update();
			}
		}
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean heldRows = this.jdbc.sql("""
				select exists (select 1 from assignment_submissions where school_id = any(:held)
				  and (student_id = :id or created_by = :id or submitted_by = :id or returned_by = :id))
				  or exists (select 1 from assignment_targets where student_id = :id and school_id = any(:held))
				  or exists (select 1 from assignment_group_members where student_id = :id and school_id = any(:held))
				  or exists (select 1 from submission_contributions where student_id = :id and school_id = any(:held))
				  or exists (select 1 from assignment_extensions where student_id = :id and school_id = any(:held))""")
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
