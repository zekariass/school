package com.nemaz.school.lessonplans.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanSummary;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Status;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reading rows of {@code lesson_plans}. No access rule of its own: callers pass the condition. */
@Component
class LessonPlanRows {

	private static final TypeReference<LinkedHashMap<String, Object>> CONTENT = new TypeReference<>() {
	};

	private static final String SELECT = """
			select p.id, p.school_id, p.plan_level, p.template_id, p.owner_id, ou.display_name as owner_name, p.class_id, c.name as class_name,
			       p.subject_id, sub.name as subject_name, p.academic_year_id, p.academic_period_id, p.parent_plan_id, p.week_start, p.plan_date,
			       p.timetable_entry_id, p.title, p.content::text as content, p.status, p.current_revision, p.first_submitted_at, p.submitted_at,
			       p.approved_at, p.updated_at, p.version
			from lesson_plans p
			join users ou on ou.id = p.owner_id
			join classes c on c.id = p.class_id
			join subjects sub on sub.id = p.subject_id""";

	/** A plan as the rules need it; its {@code toString} never carries the title or the content. */
	record PlanRow(UUID schoolId, UUID templateId, Map<String, Object> content, Instant firstSubmittedAt, int version, PlanSummary summary) {

		UUID id() {
			return this.summary.id();
		}

		UUID ownerId() {
			return this.summary.ownerId();
		}

		Status status() {
			return this.summary.status();
		}

		Level level() {
			return this.summary.planLevel();
		}

		@Override
		public String toString() {
			return "PlanRow[id=" + id() + "]";
		}

	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	LessonPlanRows(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** The plan, whoever may read it (callers authorize). */
	Optional<PlanRow> raw(UUID planId) {
		return this.jdbc.sql(SELECT + " where p.id = :id").param("id", planId).query((rs, i) -> row(rs)).optional();
	}

	/** The plan when it satisfies the condition (written over the alias {@code p}). */
	Optional<PlanRow> one(UUID planId, SqlFragment condition) {
		return this.jdbc.sql(SELECT + " where p.id = :id and (" + condition.sql() + ")")
			.param("id", planId)
			.params(condition.params())
			.query((rs, i) -> row(rs))
			.optional();
	}

	/** Holds the plan's row until the end of the transaction. */
	void lock(UUID planId) {
		this.jdbc.sql("select id from lesson_plans where id = :id for update").param("id", planId).query(UUID.class).optional();
	}

	/** Plans matching the conditions, newest first. */
	List<PlanRow> list(String where, Map<String, Object> params, int limit) {
		return this.jdbc.sql(SELECT + " where " + where + " order by p.id desc limit :limit")
			.params(params)
			.param("limit", limit)
			.query((rs, i) -> row(rs))
			.list();
	}

	String write(Map<String, Object> content) {
		return this.json.writeValueAsString(content);
	}

	Map<String, Object> read(String content) {
		return this.json.readValue(content, CONTENT);
	}

	private PlanRow row(ResultSet rs) throws SQLException {
		PlanSummary summary = new PlanSummary(Rows.uuid(rs, "id"), Level.valueOf(rs.getString("plan_level")), rs.getString("title"),
				Status.valueOf(rs.getString("status")), Rows.uuid(rs, "owner_id"), rs.getString("owner_name"), Rows.uuid(rs, "class_id"),
				rs.getString("class_name"), Rows.uuid(rs, "subject_id"), rs.getString("subject_name"), Rows.uuid(rs, "academic_year_id"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "parent_plan_id"), date(rs, "week_start"), date(rs, "plan_date"),
				Rows.uuid(rs, "timetable_entry_id"), rs.getInt("current_revision"), Rows.instant(rs, "submitted_at"),
				Rows.instant(rs, "approved_at"), Rows.instant(rs, "updated_at"));
		return new PlanRow(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "template_id"), read(rs.getString("content")),
				Rows.instant(rs, "first_submitted_at"), rs.getInt("version"), summary);
	}

	private static LocalDate date(ResultSet rs, String column) throws SQLException {
		return Rows.date(rs, column);
	}

}
