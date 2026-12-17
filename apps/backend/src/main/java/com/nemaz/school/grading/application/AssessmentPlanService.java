package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.AssessmentView;
import com.nemaz.school.grading.application.MarklistModels.ComponentLinkRequest;
import com.nemaz.school.grading.application.MarklistModels.ComponentRequest;
import com.nemaz.school.grading.application.MarklistModels.ComponentView;
import com.nemaz.school.grading.application.MarklistModels.MarklistStatus;
import com.nemaz.school.grading.application.MarklistModels.PlanChangeReason;
import com.nemaz.school.grading.application.MarklistModels.PlanRequest;
import com.nemaz.school.grading.application.MarklistModels.PlanStatus;
import com.nemaz.school.grading.application.MarklistModels.PlanUpdateRequest;
import com.nemaz.school.grading.application.MarklistModels.PlanView;
import com.nemaz.school.grading.application.PlanQueries.ComponentRow;
import com.nemaz.school.grading.application.PlanQueries.PlanRow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Assessment plans (Database_Design §4.32, M40): per class, subject and academic period a set of weighted components. Staff only (a
 * student or a guardian never reads a plan; they have no access to the class's marks at all).
 * <ul>
 * <li><b>Who:</b> the people who may write the plan's subject ({@link GradingAccess}); somebody who may only read sees it.</li>
 * <li><b>Weights:</b> a plan is ACTIVE only when its component weights add up to exactly 100; an ACTIVE or LOCKED plan can never be
 * saved with other weights. A DRAFT is free.</li>
 * <li><b>Lock:</b> the first result entered for an assessment of the plan locks it ({@code ResultService}); from then on every change
 * (components or membership of an assessment) needs a reason code and the period grades are recomputed from the marks. A plan whose
 * marklist is submitted, approved or published cannot change: reopen it first (a published one only by amendments).</li>
 * <li>Audit entries carry ids, counts and codes, never a name or a mark.</li>
 * </ul>
 */
@Service
@Transactional
public class AssessmentPlanService {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final PlanQueries queries;

	private final PeriodGradeService periods;

	AssessmentPlanService(JdbcClient jdbc, AuditLog audit, GradingAccess access, AssessmentService assessments, PlanQueries queries, PeriodGradeService periods) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.assessments = assessments;
		this.queries = queries;
		this.periods = periods;
	}

	// --- reads -------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<PlanView> list(CurrentUser user, UUID schoolId, UUID classId, UUID subjectId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (subjectId != null && !rights.canRead(subjectId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
		List<PlanRow> rows = this.jdbc.sql("""
				select %s from assessment_plans where class_id = :class and school_id = :school
				  and (cast(:subject as uuid) is null or subject_id = :subject) and (cast(:period as uuid) is null or academic_period_id = :period)
				order by created_at, id""".formatted(PlanQueries.PLAN_COLUMNS))
			.param("class", classId)
			.param("school", schoolId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(PlanQueries::planRow)
			.list();
		List<PlanView> out = new ArrayList<>();
		for (PlanRow row : rows) {
			if (rights.canRead(row.subjectId())) {
				out.add(view(row));
			}
		}
		return out;
	}

	@Transactional(readOnly = true)
	public PlanView get(CurrentUser user, UUID schoolId, UUID classId, UUID planId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		return view(readable(rights, planId, false));
	}

	// --- writes ------------------------------------------------------------------------------------------

	public PlanView create(CurrentUser user, UUID schoolId, UUID classId, PlanRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		GradingAccess.requireWrite(rights, r.subjectId());
		GradingAccess.requireOpen(rights);
		if (!this.assessments.classHasSubject(classId, r.subjectId())) {
			throw ApiException.badRequest("grading.subject_invalid");
		}
		if (!this.assessments.periodOfClass(schoolId, classId, r.academicPeriodId())) {
			throw ApiException.badRequest("grading.period_invalid");
		}
		requireOwnScheme(schoolId, r.gradingSchemeId());
		List<ComponentRequest> components = checked(r.components());
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into assessment_plans (id, school_id, class_id, subject_id, academic_period_id, grading_scheme_id, created_by)
					values (:id, :school, :class, :subject, :period, :scheme, :by)""")
				.param("id", id)
				.param("school", schoolId)
				.param("class", classId)
				.param("subject", r.subjectId())
				.param("period", r.academicPeriodId())
				.param("scheme", r.gradingSchemeId())
				.param("by", user.userId())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_assessment_plan_group")) {
				throw ApiException.conflict("grading.plan_exists");
			}
			throw ex;
		}
		int order = 0;
		for (ComponentRequest c : components) {
			insertComponent(schoolId, id, c, order++);
		}
		this.audit.record(AuditEntry.of("grading.plan.create", AuditOutcome.SUCCESS)
			.target("assessment_plan", id)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("components", components.size()));
		return view(this.queries.plan(classId, id, false).orElseThrow());
	}

	/** Replaces the scheme and the components. A LOCKED plan needs a reason and is recomputed afterwards. */
	public PlanView update(CurrentUser user, UUID schoolId, UUID classId, UUID planId, PlanUpdateRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanRow plan = writable(rights, planId);
		if (r.expectedVersion() != null && r.expectedVersion() != plan.version()) {
			throw ApiException.conflict("grading.plan_changed");
		}
		requireMarklistOpen(classId, plan);
		requireReason(plan, r.reasonCode());
		requireOwnScheme(schoolId, r.gradingSchemeId());
		List<ComponentRequest> components = checked(r.components());
		if (plan.status() != PlanStatus.DRAFT && !weightsTotal100(components)) {
			throw ApiException.conflict("grading.weights_must_total_100");
		}
		Map<UUID, Integer> inUse = assessmentCounts(planId);
		Set<UUID> existing = new HashSet<>();
		for (ComponentRow c : this.queries.components(planId)) {
			existing.add(c.id());
		}
		Set<UUID> kept = new HashSet<>();
		for (ComponentRequest c : components) {
			if (c.id() != null) {
				if (!existing.contains(c.id()) || !kept.add(c.id())) {
					throw ApiException.badRequest("grading.component_invalid");
				}
			}
		}
		for (UUID gone : existing) {
			if (!kept.contains(gone) && inUse.getOrDefault(gone, 0) > 0) {
				throw ApiException.conflict("grading.component_in_use");
			}
		}
		for (UUID gone : existing) {
			if (!kept.contains(gone)) {
				this.jdbc.sql("delete from assessment_plan_components where id = :id").param("id", gone).update();
			}
		}
		int order = 0;
		for (ComponentRequest c : components) {
			if (c.id() == null) {
				insertComponent(schoolId, planId, c, order);
			}
			else {
				this.jdbc.sql("""
						update assessment_plan_components set name = :name, component_type = :type, weight_pct = :weight, max_score = :max,
						       drop_lowest_n = :drop, sort_order = :order, updated_at = now(), version = version + 1 where id = :id""")
					.param("name", PlainText.clean(c.name()))
					.param("type", c.componentType().name())
					.param("weight", c.weightPct())
					.param("max", c.maxScore())
					.param("drop", (c.dropLowestN() != null) ? c.dropLowestN() : 0)
					.param("order", order)
					.param("id", c.id())
					.update();
			}
			order++;
		}
		this.jdbc.sql("update assessment_plans set grading_scheme_id = :scheme, updated_at = now(), version = version + 1 where id = :id")
			.param("scheme", r.gradingSchemeId())
			.param("id", planId)
			.update();
		if (plan.status() == PlanStatus.LOCKED) {
			this.periods.recomputePlan(schoolId, classId, this.queries.plan(classId, planId, false).orElseThrow(), null);
		}
		this.audit.record(AuditEntry.of("grading.plan.update", AuditOutcome.SUCCESS)
			.target("assessment_plan", planId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("components", components.size())
			.metadata("status", plan.status().name())
			.metadata("reason", (r.reasonCode() != null) ? r.reasonCode().name() : null));
		return view(this.queries.plan(classId, planId, false).orElseThrow());
	}

	public PlanView activate(CurrentUser user, UUID schoolId, UUID classId, UUID planId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanRow plan = writable(rights, planId);
		if (plan.status() != PlanStatus.DRAFT) {
			throw ApiException.conflict("grading.plan_already_active");
		}
		BigDecimal total = this.queries.components(planId).stream().map(ComponentRow::weightPct).reduce(BigDecimal.ZERO, BigDecimal::add);
		if (total.compareTo(HUNDRED) != 0) {
			throw ApiException.conflict("grading.weights_must_total_100");
		}
		requireNoReleasedGrades(classId, plan);
		this.jdbc.sql("update assessment_plans set status = 'ACTIVE', updated_at = now(), version = version + 1 where id = :id").param("id", planId).update();
		this.audit.record(AuditEntry.of("grading.plan.activate", AuditOutcome.SUCCESS)
			.target("assessment_plan", planId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
		return view(this.queries.plan(classId, planId, false).orElseThrow());
	}

	public void delete(CurrentUser user, UUID schoolId, UUID classId, UUID planId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanRow plan = writable(rights, planId);
		if (plan.status() == PlanStatus.LOCKED) {
			throw ApiException.conflict("grading.plan_locked");
		}
		if (assessmentCounts(planId).values().stream().anyMatch((n) -> n > 0) || this.queries.marklistOfGroup(classId, plan.subjectId(), plan.periodId()).isPresent()) {
			throw ApiException.conflict("grading.plan_in_use");
		}
		this.jdbc.sql("delete from assessment_plans where id = :id").param("id", planId).update();
		this.audit.record(AuditEntry.of("grading.plan.delete", AuditOutcome.SUCCESS)
			.target("assessment_plan", planId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
	}

	/** Puts an assessment into a component of its subject's plan, or takes it out (no componentId). */
	public AssessmentView link(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId, ComponentLinkRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = this.assessments.loadWritable(rights, assessmentId, true);
		if (row.status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (row.subjectId() == null || row.periodId() == null) {
			throw ApiException.badRequest("grading.assessment_not_plannable");
		}
		AdvisoryLocks.acquire(this.jdbc, "grading.plan:" + classId + ":" + row.subjectId() + ":" + row.periodId());
		PlanRow plan = this.queries.planOfGroup(classId, row.subjectId(), row.periodId(), true).filter(PlanRow::counts)
			.orElseThrow(() -> ApiException.conflict("grading.plan_not_active"));
		this.assessments.requireMarksOpen(assessmentId);
		UUID target = r.componentId();
		if (target != null && this.queries.components(plan.id()).stream().noneMatch((c) -> c.id().equals(target))) {
			throw ApiException.badRequest("grading.component_invalid");
		}
		if (java.util.Objects.equals(target, row.componentId())) {
			return this.assessments.view(row);
		}
		if (target == null && row.componentId() == null) {
			return this.assessments.view(row);
		}
		PlanRow before = plan;
		if (row.componentId() != null) {
			// moving or removing an assessment that already is in this plan changes the plan
			requireReason(before, r.reasonCode());
		}
		else if (before.status() == PlanStatus.LOCKED) {
			requireReason(before, r.reasonCode());
		}
		this.jdbc.sql("update assessments set assessment_plan_component_id = :component, updated_at = now(), version = version + 1 where id = :id")
			.param("component", target)
			.param("id", assessmentId)
			.update();
		boolean marked = this.jdbc.sql("""
				select exists (select 1 from assessment_results where assessment_id = :id and (score is not null or is_absent or is_excused))""")
			.param("id", assessmentId)
			.query(Boolean.class)
			.single();
		if (target != null && marked && before.status() == PlanStatus.ACTIVE) {
			this.jdbc.sql("update assessment_plans set status = 'LOCKED', locked_at = now(), updated_at = now(), version = version + 1 where id = :id")
				.param("id", plan.id())
				.update();
		}
		if (before.status() == PlanStatus.LOCKED || marked) {
			this.periods.recomputePlan(schoolId, classId, this.queries.plan(classId, plan.id(), false).orElseThrow(), null);
		}
		this.audit.record(AuditEntry.of("grading.plan.link", AuditOutcome.SUCCESS)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("planId", plan.id().toString())
			.metadata("linked", target != null)
			.metadata("reason", (r.reasonCode() != null) ? r.reasonCode().name() : null));
		return this.assessments.view(this.assessments.load(schoolId, classId, assessmentId, false));
	}

	// --- internals -----------------------------------------------------------------------------------------

	/** The plan for a reader: what the caller may not read is 404, as if it did not exist. */
	private PlanRow readable(ClassRights rights, UUID planId, boolean lock) {
		PlanRow plan = this.queries.plan(rights.ref().id(), planId, lock).orElseThrow(() -> ApiException.notFound("grading.plan_not_found"));
		if (!rights.canRead(plan.subjectId())) {
			throw ApiException.notFound("grading.plan_not_found");
		}
		return plan;
	}

	/** The plan for a writer, locked: unreadable is 404, readable but not writable 403, an archived class 409. */
	private PlanRow writable(ClassRights rights, UUID planId) {
		PlanRow plan = readable(rights, planId, true);
		GradingAccess.requireWrite(rights, plan.subjectId());
		GradingAccess.requireOpen(rights);
		return plan;
	}

	/**
	 * A plan takes over the period grades of its subject. While grades published without a plan are with the families it cannot
	 * start: a manager takes them back first. Checked under the lock a publication takes, so neither slips past the other.
	 */
	private void requireNoReleasedGrades(UUID classId, PlanRow plan) {
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + plan.subjectId() + ":" + plan.periodId());
		boolean released = this.jdbc.sql("""
				select exists (select 1 from period_grades where class_id = :class and subject_id = :subject and academic_period_id = :period
				  and status = 'PUBLISHED')""")
			.param("class", classId)
			.param("subject", plan.subjectId())
			.param("period", plan.periodId())
			.query(Boolean.class)
			.single();
		if (released) {
			throw ApiException.conflict("grading.plan_period_published");
		}
	}

	/** A plan whose marklist is submitted, approved or published cannot change. */
	private void requireMarklistOpen(UUID classId, PlanRow plan) {
		this.queries.marklistOfGroup(classId, plan.subjectId(), plan.periodId()).map(PlanQueries.MarklistRow::status).ifPresent((s) -> {
			if (s == MarklistStatus.SUBMITTED || s == MarklistStatus.APPROVED || s == MarklistStatus.PUBLISHED) {
				throw ApiException.conflict("grading.marklist_locked");
			}
		});
	}

	/** A LOCKED plan changes only with a reason. */
	private static void requireReason(PlanRow plan, PlanChangeReason reason) {
		if (plan.status() == PlanStatus.LOCKED && reason == null) {
			throw ApiException.badRequest("grading.reason_required");
		}
	}

	private void requireOwnScheme(UUID schoolId, UUID schemeId) {
		if (schemeId == null) {
			return;
		}
		boolean own = this.jdbc.sql("select exists (select 1 from grading_schemes where id = :id and school_id = :school)")
			.param("id", schemeId)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
		if (!own) {
			throw ApiException.badRequest("grading.scheme_invalid");
		}
	}

	/** At least one component, names not empty. */
	private static List<ComponentRequest> checked(List<ComponentRequest> components) {
		if (components == null || components.isEmpty()) {
			throw ApiException.badRequest("grading.component_invalid");
		}
		for (ComponentRequest c : components) {
			if (PlainText.clean(c.name()).isEmpty()) {
				throw ApiException.badRequest("grading.component_invalid");
			}
		}
		return components;
	}

	private static boolean weightsTotal100(List<ComponentRequest> components) {
		return components.stream().map(ComponentRequest::weightPct).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(HUNDRED) == 0;
	}

	private void insertComponent(UUID schoolId, UUID planId, ComponentRequest c, int order) {
		this.jdbc.sql("""
				insert into assessment_plan_components (id, plan_id, school_id, name, component_type, weight_pct, max_score, drop_lowest_n, sort_order)
				values (:id, :plan, :school, :name, :type, :weight, :max, :drop, :order)""")
			.param("id", Ids.newId())
			.param("plan", planId)
			.param("school", schoolId)
			.param("name", PlainText.clean(c.name()))
			.param("type", c.componentType().name())
			.param("weight", c.weightPct())
			.param("max", c.maxScore())
			.param("drop", (c.dropLowestN() != null) ? c.dropLowestN() : 0)
			.param("order", order)
			.update();
	}

	private Map<UUID, Integer> assessmentCounts(UUID planId) {
		Map<UUID, Integer> out = new HashMap<>();
		this.jdbc.sql("""
				select a.assessment_plan_component_id as component_id, count(*) as n from assessments a
				join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				where c.plan_id = :plan group by a.assessment_plan_component_id""")
			.param("plan", planId)
			.query((rs, i) -> {
				out.put(Rows.uuid(rs, "component_id"), rs.getInt("n"));
				return 0;
			})
			.list();
		return out;
	}

	PlanView view(PlanRow plan) {
		Map<UUID, Integer> counts = assessmentCounts(plan.id());
		List<ComponentView> components = new ArrayList<>();
		BigDecimal total = BigDecimal.ZERO;
		for (ComponentRow c : this.queries.components(plan.id())) {
			components.add(new ComponentView(c.id(), c.name(), c.type(), c.weightPct(), c.maxScore(), c.dropLowestN(), c.sortOrder(), counts.getOrDefault(c.id(), 0)));
			total = total.add(c.weightPct());
		}
		UUID marklist = this.queries.marklistOfGroup(plan.classId(), plan.subjectId(), plan.periodId()).map(PlanQueries.MarklistRow::id).orElse(null);
		return new PlanView(plan.id(), plan.classId(), plan.subjectId(), plan.periodId(), plan.schemeId(), plan.status(), plan.lockedAt(), total, marklist,
				components, plan.version());
	}

}
