package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.MarklistModels.ComponentType;
import com.nemaz.school.grading.application.MarklistModels.MarklistStatus;
import com.nemaz.school.grading.application.MarklistModels.PlanStatus;
import com.nemaz.school.grading.application.MarklistModels.ReopenReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Plain reads of plans, components and marklists that the other grading services need to ask ("is this assessment in a plan, and what
 * is the state of its marklist"). No rules and no access checks live here; it depends on nothing but the database, so the gradebook
 * services can use it without depending on the plan and marklist services.
 */
@Component
class PlanQueries {

	record PlanRow(UUID id, UUID schoolId, UUID classId, UUID subjectId, UUID periodId, UUID schemeId, PlanStatus status, Instant lockedAt,
			int version) {

		boolean counts() {
			return this.status != PlanStatus.DRAFT;
		}

	}

	record ComponentRow(UUID id, String name, ComponentType type, BigDecimal weightPct, BigDecimal maxScore, int dropLowestN, int sortOrder) {
	}

	/** The plan and marklist an assessment belongs to through its component (the marklist is null until one is opened). */
	record Link(UUID componentId, UUID planId, PlanStatus planStatus, UUID marklistId, MarklistStatus marklistStatus) {

		/** The marks of the assessment are finished or published: they can only change by an amendment, or after a reopening. */
		boolean marksLocked() {
			return this.marklistStatus == MarklistStatus.SUBMITTED || this.marklistStatus == MarklistStatus.APPROVED
					|| this.marklistStatus == MarklistStatus.PUBLISHED;
		}

	}

	record MarklistRow(UUID id, UUID schoolId, UUID classId, UUID subjectId, UUID periodId, UUID planId, MarklistStatus status, UUID submittedBy,
			Instant submittedAt, UUID approvedBy, Instant approvedAt, Instant publishedAt, ReopenReason reopenReason, int version) {
	}

	static final String PLAN_COLUMNS = "id, school_id, class_id, subject_id, academic_period_id, grading_scheme_id, status, locked_at, version";

	static final String MARKLIST_COLUMNS = """
			id, school_id, class_id, subject_id, academic_period_id, assessment_plan_id, status, submitted_by, submitted_at, approved_by, approved_at,
			published_at, reopen_reason_code, version""";

	private final JdbcClient jdbc;

	PlanQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	static PlanRow planRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new PlanRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "grading_scheme_id"), PlanStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "locked_at"), rs.getInt("version"));
	}

	static MarklistRow marklistRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		String reopen = rs.getString("reopen_reason_code");
		return new MarklistRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "assessment_plan_id"), MarklistStatus.valueOf(rs.getString("status")),
				Rows.uuid(rs, "submitted_by"), Rows.instant(rs, "submitted_at"), Rows.uuid(rs, "approved_by"), Rows.instant(rs, "approved_at"),
				Rows.instant(rs, "published_at"), (reopen != null) ? ReopenReason.valueOf(reopen) : null, rs.getInt("version"));
	}

	Optional<PlanRow> planOfGroup(UUID classId, UUID subjectId, UUID periodId, boolean lock) {
		return this.jdbc.sql("select " + PLAN_COLUMNS + " from assessment_plans where class_id = :class and subject_id = :subject and academic_period_id = :period"
				+ (lock ? " for update" : ""))
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(PlanQueries::planRow)
			.optional();
	}

	/** The plan that computes the group's period grades: ACTIVE or LOCKED (a draft counts for nothing). */
	Optional<PlanRow> countingPlan(UUID classId, UUID subjectId, UUID periodId) {
		return planOfGroup(classId, subjectId, periodId, false).filter(PlanRow::counts);
	}

	Optional<PlanRow> plan(UUID classId, UUID planId, boolean lock) {
		return this.jdbc.sql("select " + PLAN_COLUMNS + " from assessment_plans where id = :id and class_id = :class" + (lock ? " for update" : ""))
			.param("id", planId)
			.param("class", classId)
			.query(PlanQueries::planRow)
			.optional();
	}

	List<ComponentRow> components(UUID planId) {
		return this.jdbc.sql("""
				select id, name, component_type, weight_pct, max_score, drop_lowest_n, sort_order from assessment_plan_components
				where plan_id = :plan order by sort_order, id""")
			.param("plan", planId)
			.query((rs, i) -> new ComponentRow(Rows.uuid(rs, "id"), rs.getString("name"), ComponentType.valueOf(rs.getString("component_type")),
					rs.getBigDecimal("weight_pct"), rs.getBigDecimal("max_score"), rs.getInt("drop_lowest_n"), rs.getInt("sort_order")))
			.list();
	}

	Optional<Link> linkOf(UUID assessmentId) {
		return this.jdbc.sql("""
				select c.id as component_id, p.id as plan_id, p.status as plan_status, m.id as marklist_id, m.status as marklist_status
				from assessments a
				join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				join assessment_plans p on p.id = c.plan_id and p.school_id = c.school_id
				left join subject_marklists m on m.assessment_plan_id = p.id
				where a.id = :id""")
			.param("id", assessmentId)
			.query((rs, i) -> new Link(Rows.uuid(rs, "component_id"), Rows.uuid(rs, "plan_id"), PlanStatus.valueOf(rs.getString("plan_status")),
					Rows.uuid(rs, "marklist_id"), (rs.getString("marklist_status") != null) ? MarklistStatus.valueOf(rs.getString("marklist_status")) : null))
			.optional();
	}

	Optional<MarklistRow> marklistOfGroup(UUID classId, UUID subjectId, UUID periodId) {
		return this.jdbc.sql("select " + MARKLIST_COLUMNS + " from subject_marklists where class_id = :class and subject_id = :subject and academic_period_id = :period")
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(PlanQueries::marklistRow)
			.optional();
	}

	Optional<MarklistRow> marklist(UUID classId, UUID marklistId, boolean lock) {
		return this.jdbc.sql("select " + MARKLIST_COLUMNS + " from subject_marklists where id = :id and class_id = :class" + (lock ? " for update" : ""))
			.param("id", marklistId)
			.param("class", classId)
			.query(PlanQueries::marklistRow)
			.optional();
	}

}
