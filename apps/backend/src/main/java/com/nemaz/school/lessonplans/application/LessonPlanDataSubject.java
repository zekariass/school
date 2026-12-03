package com.nemaz.school.lessonplans.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The data-subject hook of lesson planning (M21a). Plans are written by staff about a class and a topic; the model has no
 * student reference, so only staff have data here.
 * <p>
 * <b>Export</b>, the person's own writing only: their plans (title, content, dates, status) with what they submitted, the
 * reviews <em>they</em> wrote, and their reviewer appointments. Never what a colleague wrote about their plans, and nobody
 * else's name.
 * <p>
 * <b>Erasure:</b> the person's plans go with their history, links and tags, and their reviewer appointments go. A review the
 * person wrote on a colleague's plan stays with that plan (append-only history of the colleague's record; the account is
 * anonymized): {@code LEGAL_RECORD}. Nothing of a school under a legal hold is touched ({@code LEGAL_HOLD}).
 */
@Component
class LessonPlanDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final LessonPlanRows rows;

	private final LessonPlanRetention retention;

	LessonPlanDataSubject(JdbcClient jdbc, LessonPlanRows rows, LessonPlanRetention retention) {
		this.jdbc = jdbc;
		this.rows = rows;
		this.retention = retention;
	}

	@Override
	public String module() {
		return "lessonplans";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> plans = this.jdbc.sql("""
				select id, school_id, plan_level, title, content::text as content, status, week_start, plan_date, created_at
				from lesson_plans where owner_id = :id order by id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("level", rs.getString("plan_level"));
				row.put("title", rs.getString("title"));
				row.put("content", this.rows.read(rs.getString("content")));
				row.put("status", rs.getString("status"));
				put(row, "weekStart", rs.getString("week_start"));
				put(row, "date", rs.getString("plan_date"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> submitted = this.jdbc.sql("""
				select lesson_plan_id, revision, title, content::text as content, created_at from lesson_plan_revisions
				where created_by = :id order by lesson_plan_id, revision""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("planId", rs.getObject("lesson_plan_id").toString());
				row.put("revision", rs.getInt("revision"));
				row.put("title", rs.getString("title"));
				row.put("content", this.rows.read(rs.getString("content")));
				row.put("submittedAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> reviews = this.jdbc.sql("""
				select lesson_plan_id, revision, decision, comment, decided_at from lesson_plan_reviews where reviewer_id = :id
				order by decided_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("planId", rs.getObject("lesson_plan_id").toString());
				row.put("revision", rs.getInt("revision"));
				row.put("decision", rs.getString("decision"));
				put(row, "comment", rs.getString("comment"));
				row.put("decidedAt", rs.getTimestamp("decided_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> appointments = this.jdbc
			.sql("select school_id, subject_id from lesson_plan_reviewers where user_id = :id order by id")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("schoolId", rs.getObject("school_id").toString());
				put(row, "subjectId", (rs.getObject("subject_id") != null) ? rs.getObject("subject_id").toString() : null);
				return row;
			})
			.list();
		if (plans.isEmpty() && reviews.isEmpty() && appointments.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("plans", plans);
		data.put("submissions", submitted);
		data.put("reviewsWritten", reviews);
		data.put("reviewerAppointments", appointments);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		List<UUID> plans = this.jdbc.sql("select id from lesson_plans where owner_id = :id and not (school_id = any(:held)) for update")
			.param("id", id)
			.param("held", held)
			.query(UUID.class)
			.list();
		plans.forEach(this.retention::remove);
		int appointments = this.jdbc.sql("delete from lesson_plan_reviewers where user_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update();
		if (this.jdbc.sql("""
				select exists (select 1 from lesson_plans where owner_id = :id)
				    or exists (select 1 from lesson_plan_reviewers where user_id = :id)""").param("id", id).query(Boolean.class).single()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (this.jdbc.sql("select exists (select 1 from lesson_plan_reviews where reviewer_id = :id)")
			.param("id", id)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		boolean erased = !plans.isEmpty() || appointments > 0;
		return (!erased && !kept.isEmpty()) ? ErasureResult.retained(kept) : ErasureResult.of(erased, kept);
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

}
