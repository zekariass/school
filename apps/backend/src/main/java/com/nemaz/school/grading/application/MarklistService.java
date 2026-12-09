package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.GradesPublished;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.GradeStatus;
import com.nemaz.school.grading.application.GradingModels.GradebookStudent;
import com.nemaz.school.grading.application.GradingModels.UnpublishRequest;
import com.nemaz.school.grading.application.MarklistModels.ComponentScore;
import com.nemaz.school.grading.application.MarklistModels.MarklistCapabilities;
import com.nemaz.school.grading.application.MarklistModels.MarklistOpenRequest;
import com.nemaz.school.grading.application.MarklistModels.MarklistReopenRequest;
import com.nemaz.school.grading.application.MarklistModels.MarklistRow;
import com.nemaz.school.grading.application.MarklistModels.MarklistSheet;
import com.nemaz.school.grading.application.MarklistModels.MarklistStatus;
import com.nemaz.school.grading.application.MarklistModels.MarklistView;
import com.nemaz.school.grading.application.PlanQueries.ComponentRow;
import com.nemaz.school.grading.application.PlanQueries.PlanRow;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The marklist workflow of one subject in a class and period (Database_Design §4.32, Spec_Review D25): DRAFT, SUBMITTED, APPROVED
 * (only when the school sets {@code grading.marklist_approval_required}), PUBLISHED, and REOPENED (sent back before publication).
 * <ul>
 * <li><b>Who:</b> the people who may write the subject (lead and co-teachers, the subject's own teacher, grading managers) open,
 * submit and publish; an assistant never. Approval is for holders of {@code school.grading.approve} and <b>never the person who
 * submitted</b> (also a database check). Unpublishing is for grading managers.</li>
 * <li><b>Submitting</b> locks the entry: the marks and the period lines of the subject become FINAL (nothing changes until the
 * marklist is reopened), after the plan's lines are recomputed from the marks. It needs a mark in every assessment of the plan and an
 * assessment in every component, so nothing is published half empty.</li>
 * <li><b>Publishing</b> makes the assessments of the plan and the period lines PUBLISHED together, in one transaction, and tells the
 * students and guardians once (generic text). From then on every change is an amendment ({@link AmendmentService}).</li>
 * <li>While the class's period results of the period are published, a marklist of that period can be neither submitted, reopened,
 * published nor unpublished (unpublish the period results first).</li>
 * <li>Audit entries carry ids, counts and codes, never a mark or a name.</li>
 * </ul>
 */
@Service
@Transactional
public class MarklistService {

	static final String APPROVAL_REQUIRED = "grading.marklist_approval_required";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final PlanQueries queries;

	private final AssessmentPlanService plans;

	private final PeriodGradeService periods;

	private final PeriodResultService periodResults;

	private final GradebookViews gradebook;

	private final GradingScales scales;

	private final SettingsService settings;

	private final CurriculumTagging tagging;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	MarklistService(JdbcClient jdbc, AuditLog audit, GradingAccess access, AssessmentService assessments, PlanQueries queries, AssessmentPlanService plans,
			PeriodGradeService periods, PeriodResultService periodResults, GradebookViews gradebook, GradingScales scales, SettingsService settings,
			CurriculumTagging tagging, ApplicationEventPublisher events, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.assessments = assessments;
		this.queries = queries;
		this.plans = plans;
		this.periods = periods;
		this.periodResults = periodResults;
		this.gradebook = gradebook;
		this.scales = scales;
		this.settings = settings;
		this.tagging = tagging;
		this.events = events;
		this.clock = clock;
	}

	// --- reads -------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<MarklistView> list(CurrentUser user, UUID schoolId, UUID classId, UUID subjectId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (subjectId != null && !rights.canRead(subjectId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
		List<PlanQueries.MarklistRow> rows = this.jdbc.sql("""
				select %s from subject_marklists where class_id = :class and school_id = :school
				  and (cast(:subject as uuid) is null or subject_id = :subject) and (cast(:period as uuid) is null or academic_period_id = :period)
				order by created_at, id""".formatted(PlanQueries.MARKLIST_COLUMNS))
			.param("class", classId)
			.param("school", schoolId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(PlanQueries::marklistRow)
			.list();
		List<MarklistView> out = new ArrayList<>();
		for (PlanQueries.MarklistRow row : rows) {
			if (rights.canRead(row.subjectId())) {
				out.add(view(user, rights, row));
			}
		}
		return out;
	}

	@Transactional(readOnly = true)
	public MarklistSheet get(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanQueries.MarklistRow row = readable(rights, marklistId, false);
		return sheet(user, rights, row);
	}

	// --- workflow ----------------------------------------------------------------------------------------

	public MarklistView open(CurrentUser user, UUID schoolId, UUID classId, MarklistOpenRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		GradingAccess.requireWrite(rights, r.subjectId());
		GradingAccess.requireOpen(rights);
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + r.subjectId() + ":" + r.academicPeriodId());
		PlanRow plan = this.queries.countingPlan(classId, r.subjectId(), r.academicPeriodId()).orElseThrow(() -> ApiException.conflict("grading.plan_not_active"));
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into subject_marklists (id, school_id, class_id, subject_id, academic_period_id, assessment_plan_id)
					values (:id, :school, :class, :subject, :period, :plan)""")
				.param("id", id)
				.param("school", schoolId)
				.param("class", classId)
				.param("subject", r.subjectId())
				.param("period", r.academicPeriodId())
				.param("plan", plan.id())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("grading.marklist_exists");
		}
		this.jdbc.sql("update period_grades set marklist_id = :id where class_id = :class and subject_id = :subject and academic_period_id = :period")
			.param("id", id)
			.param("class", classId)
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.update();
		this.audit.record(AuditEntry.of("grading.marklist.open", AuditOutcome.SUCCESS)
			.target("marklist", id)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("planId", plan.id().toString()));
		return view(user, rights, this.queries.marklist(classId, id, false).orElseThrow());
	}

	public MarklistView submit(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanQueries.MarklistRow m = writable(rights, marklistId);
		if (m.status() != MarklistStatus.DRAFT && m.status() != MarklistStatus.REOPENED) {
			throw ApiException.conflict("grading.marklist_status");
		}
		requirePeriodResultsOpen(m);
		// a mark is written under its assessment's lock, which also reads the marklist's status: taking the locks here makes a write that
		// started earlier finish first (the results below include it) and one that starts later see the submitted marklist and refuse
		List<UUID> locked = planAssessments(m.planId(), true);
		PlanRow plan = this.queries.plan(classId, m.planId(), true).orElseThrow();
		if (!planAssessments(m.planId(), false).equals(locked)) {
			// an assessment joined the plan while the locks were taken: its writer did not wait for this submission, so start again
			throw ApiException.conflict("grading.plan_changed");
		}
		requireComplete(plan);
		this.periods.recomputePlan(schoolId, classId, plan, null);
		this.jdbc.sql("""
				update assessment_results set status = 'FINAL', updated_at = now(), version = version + 1
				where status = 'DRAFT' and assessment_id in (select a.id from assessments a join assessment_plan_components c on c.id = a.assessment_plan_component_id
				  where c.plan_id = :plan)""")
			.param("plan", plan.id())
			.update();
		this.jdbc.sql("""
				update period_grades set status = 'FINAL', marklist_id = :id, updated_at = now(), version = version + 1
				where class_id = :class and subject_id = :subject and academic_period_id = :period and status = 'DRAFT'""")
			.param("id", marklistId)
			.param("class", classId)
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.update();
		this.jdbc.sql("""
				update subject_marklists set status = 'SUBMITTED', submitted_by = :by, submitted_at = :at, approved_by = null, approved_at = null,
				       reopen_reason_code = null, updated_at = now(), version = version + 1 where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("id", marklistId)
			.update();
		this.audit.record(AuditEntry.of("grading.marklist.submit", AuditOutcome.SUCCESS)
			.target("marklist", marklistId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
		return view(user, rights, this.queries.marklist(classId, marklistId, false).orElseThrow());
	}

	/** Approval by somebody other than the submitter (a holder of school.grading.approve); only where the school requires it. */
	public MarklistView approve(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!this.access.canApprove(user, schoolId)) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		PlanQueries.MarklistRow m = readable(rights, marklistId, true);
		GradingAccess.requireOpen(rights);
		if (!approvalRequired(schoolId)) {
			throw ApiException.conflict("grading.approval_not_required");
		}
		if (m.status() != MarklistStatus.SUBMITTED) {
			throw ApiException.conflict("grading.marklist_status");
		}
		if (user.userId().equals(m.submittedBy())) {
			throw ApiException.conflict("grading.approver_same_person");
		}
		this.jdbc.sql("update subject_marklists set status = 'APPROVED', approved_by = :by, approved_at = :at, updated_at = now(), version = version + 1 where id = :id")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("id", marklistId)
			.update();
		this.audit.record(AuditEntry.of("grading.marklist.approve", AuditOutcome.SUCCESS)
			.target("marklist", marklistId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
		return view(user, rights, this.queries.marklist(classId, marklistId, false).orElseThrow());
	}

	/** Sends a submitted or approved marklist back (the teacher who may write it, an approver or a manager), with a reason code. */
	public MarklistView reopen(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId, MarklistReopenRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanQueries.MarklistRow m = readable(rights, marklistId, true);
		if (!rights.canWrite(m.subjectId()) && !this.access.canApprove(user, schoolId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
		GradingAccess.requireOpen(rights);
		if (m.status() != MarklistStatus.SUBMITTED && m.status() != MarklistStatus.APPROVED) {
			throw ApiException.conflict("grading.marklist_status");
		}
		requirePeriodResultsOpen(m);
		this.jdbc.sql("""
				update assessment_results set status = 'DRAFT', updated_at = now(), version = version + 1
				where status = 'FINAL' and assessment_id in (select a.id from assessments a join assessment_plan_components c on c.id = a.assessment_plan_component_id
				  where c.plan_id = :plan)""")
			.param("plan", m.planId())
			.update();
		this.jdbc.sql("""
				update period_grades set status = 'DRAFT', updated_at = now(), version = version + 1
				where class_id = :class and subject_id = :subject and academic_period_id = :period and status = 'FINAL'""")
			.param("class", classId)
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.update();
		this.jdbc.sql("""
				update subject_marklists set status = 'REOPENED', approved_by = null, approved_at = null, reopen_reason_code = :reason, updated_at = now(),
				       version = version + 1 where id = :id""")
			.param("reason", r.reasonCode().name())
			.param("id", marklistId)
			.update();
		this.audit.record(AuditEntry.of("grading.marklist.reopen", AuditOutcome.SUCCESS)
			.target("marklist", marklistId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("reason", r.reasonCode().name()));
		return view(user, rights, this.queries.marklist(classId, marklistId, false).orElseThrow());
	}

	/** Releases the marklist to the students and their guardians: the assessments of the plan and the period lines, together. */
	public MarklistView publish(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanQueries.MarklistRow m = writable(rights, marklistId);
		boolean approval = approvalRequired(schoolId);
		if (approval && m.status() == MarklistStatus.SUBMITTED) {
			throw ApiException.conflict("grading.approval_required");
		}
		if (m.status() != MarklistStatus.APPROVED && !(m.status() == MarklistStatus.SUBMITTED && !approval)) {
			throw ApiException.conflict("grading.marklist_status");
		}
		requirePeriodResultsOpen(m);
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + m.subjectId() + ":" + m.periodId());
		PlanRow plan = this.queries.plan(classId, m.planId(), true).orElseThrow();
		this.periods.recomputePlan(schoolId, classId, plan, null);
		Instant now = this.clock.instant();
		List<UUID> assessmentIds = this.jdbc.sql("""
				select a.id from assessments a join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				where c.plan_id = :plan order by a.id""")
			.param("plan", plan.id())
			.query(UUID.class)
			.list();
		this.jdbc.sql("""
				update assessment_results set status = 'PUBLISHED', updated_at = now(), version = version + 1
				where assessment_id in (:ids) and (score is not null or is_absent or is_excused)""")
			.param("ids", assessmentIds)
			.update();
		this.jdbc.sql("""
				update assessments set status = 'PUBLISHED', results_published_at = :at, updated_at = now(), version = version + 1 where id in (:ids)""")
			.param("at", java.sql.Timestamp.from(now))
			.param("ids", assessmentIds)
			.update();
		int lines = this.jdbc.sql("""
				update period_grades set status = 'PUBLISHED', published_at = :at, updated_at = now(), version = version + 1
				where class_id = :class and subject_id = :subject and academic_period_id = :period and status <> 'PUBLISHED'
				  and coalesce(final_score, computed_score) is not null""")
			.param("at", java.sql.Timestamp.from(now))
			.param("class", classId)
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.update();
		if (lines == 0) {
			throw ApiException.conflict("grading.nothing_to_publish");
		}
		this.jdbc.sql("""
				update subject_marklists set status = 'PUBLISHED', published_by = :by, published_at = :at, updated_at = now(), version = version + 1 where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(now))
			.param("id", marklistId)
			.update();
		this.periodResults.recomputeIfAny(schoolId, classId, m.periodId());
		for (UUID assessment : assessmentIds) {
			List<UUID> objectives = this.tagging.tagsOf(user, CurriculumTargetType.ASSESSMENT, assessment).stream().map((t) -> t.objective().id()).toList();
			if (!objectives.isEmpty()) {
				this.events.publishEvent(new GradesPublished(Ids.newId(), schoolId, classId, GradesPublished.Kind.MARKLIST_ASSESSMENT, assessment, m.subjectId(),
						m.periodId(), objectives, now));
			}
		}
		this.events.publishEvent(new GradesPublished(Ids.newId(), schoolId, classId, GradesPublished.Kind.PERIOD, null, m.subjectId(), m.periodId(),
				List.of(), now));
		this.audit.record(AuditEntry.of("grading.marklist.publish", AuditOutcome.SUCCESS)
			.target("marklist", marklistId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("assessments", assessmentIds.size())
			.metadata("lines", lines));
		return view(user, rights, this.queries.marklist(classId, marklistId, false).orElseThrow());
	}

	/** A grading manager takes a published marklist back (the marks and lines return to drafts), with a reason code. */
	public MarklistView unpublish(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId, UnpublishRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!rights.manage()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		PlanQueries.MarklistRow m = readable(rights, marklistId, true);
		if (m.status() != MarklistStatus.PUBLISHED) {
			throw ApiException.conflict("grading.marklist_not_published");
		}
		requirePeriodResultsOpen(m);
		this.jdbc.sql("""
				update assessment_results set status = 'DRAFT', updated_at = now(), version = version + 1
				where status <> 'DRAFT' and assessment_id in (select a.id from assessments a join assessment_plan_components c on c.id = a.assessment_plan_component_id
				  where c.plan_id = :plan)""")
			.param("plan", m.planId())
			.update();
		this.jdbc.sql("""
				update assessments set status = 'GRADING', results_published_at = null, updated_at = now(), version = version + 1
				where status = 'PUBLISHED' and assessment_plan_component_id in (select id from assessment_plan_components where plan_id = :plan)""")
			.param("plan", m.planId())
			.update();
		this.jdbc.sql("""
				update period_grades set status = 'DRAFT', published_at = null, updated_at = now(), version = version + 1
				where class_id = :class and subject_id = :subject and academic_period_id = :period and status <> 'DRAFT'""")
			.param("class", classId)
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.update();
		this.jdbc.sql("""
				update subject_marklists set status = 'REOPENED', published_at = null, published_by = null, approved_by = null, approved_at = null,
				       reopen_reason_code = :reason, updated_at = now(), version = version + 1 where id = :id""")
			.param("reason", r.reasonCode().name())
			.param("id", marklistId)
			.update();
		this.periodResults.recomputeIfAny(schoolId, classId, m.periodId());
		this.audit.record(AuditEntry.of("grading.marklist.unpublish", AuditOutcome.SUCCESS)
			.target("marklist", marklistId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("reason", r.reasonCode().name()));
		return view(user, rights, this.queries.marklist(classId, marklistId, false).orElseThrow());
	}

	// --- internals -----------------------------------------------------------------------------------------

	/** The ids of the plan's assessments in id order, with their rows locked when asked. */
	private List<UUID> planAssessments(UUID planId, boolean lock) {
		return this.jdbc.sql("""
				select a.id from assessments a join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				where c.plan_id = :plan order by a.id""" + (lock ? " for update of a" : ""))
			.param("plan", planId)
			.query(UUID.class)
			.list();
	}

	PlanQueries.MarklistRow readable(ClassRights rights, UUID marklistId, boolean lock) {
		PlanQueries.MarklistRow m = this.queries.marklist(rights.ref().id(), marklistId, lock).orElseThrow(() -> ApiException.notFound("grading.marklist_not_found"));
		if (!rights.canRead(m.subjectId())) {
			throw ApiException.notFound("grading.marklist_not_found");
		}
		return m;
	}

	/** The marklist for a writer, locked: unreadable is 404, readable but not writable 403, an archived class 409. */
	private PlanQueries.MarklistRow writable(ClassRights rights, UUID marklistId) {
		PlanQueries.MarklistRow m = readable(rights, marklistId, true);
		GradingAccess.requireWrite(rights, m.subjectId());
		GradingAccess.requireOpen(rights);
		return m;
	}

	private boolean approvalRequired(UUID schoolId) {
		return this.settings.getBoolean(APPROVAL_REQUIRED, SettingScope.school(schoolId));
	}

	private void requirePeriodResultsOpen(PlanQueries.MarklistRow m) {
		if (this.periodResults.resultsPublished(m.classId(), m.periodId())) {
			throw ApiException.conflict("grading.period_results_published");
		}
	}

	/** An assessment in every component and a mark in every assessment of the plan: nothing goes final half empty. */
	private void requireComplete(PlanRow plan) {
		Map<UUID, Integer> assessmentsOf = new HashMap<>();
		List<Boolean> empty = new ArrayList<>();
		this.jdbc.sql("""
				select a.assessment_plan_component_id as component_id,
				       exists (select 1 from assessment_results r where r.assessment_id = a.id and (r.score is not null or r.is_absent or r.is_excused)) as marked
				from assessments a join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				where c.plan_id = :plan""")
			.param("plan", plan.id())
			.query((rs, i) -> {
				assessmentsOf.merge(Rows.uuid(rs, "component_id"), 1, Integer::sum);
				if (!rs.getBoolean("marked")) {
					empty.add(true);
				}
				return 0;
			})
			.list();
		for (ComponentRow c : this.queries.components(plan.id())) {
			if (!assessmentsOf.containsKey(c.id())) {
				throw ApiException.conflict("grading.component_empty");
			}
		}
		if (!empty.isEmpty()) {
			throw ApiException.conflict("grading.marklist_incomplete");
		}
	}

	MarklistView view(CurrentUser user, ClassRights rights, PlanQueries.MarklistRow m) {
		UUID schoolId = m.schoolId();
		boolean approval = approvalRequired(schoolId);
		boolean writer = rights.canWrite(m.subjectId()) && !rights.ref().archived();
		boolean approver = this.access.canApprove(user, schoolId);
		MarklistStatus s = m.status();
		MarklistCapabilities can = new MarklistCapabilities(writer && (s == MarklistStatus.DRAFT || s == MarklistStatus.REOPENED),
				approver && approval && s == MarklistStatus.SUBMITTED && !user.userId().equals(m.submittedBy()),
				writer && ((approval && s == MarklistStatus.APPROVED) || (!approval && (s == MarklistStatus.SUBMITTED || s == MarklistStatus.APPROVED))),
				(writer || approver) && (s == MarklistStatus.SUBMITTED || s == MarklistStatus.APPROVED), rights.manage() && s == MarklistStatus.PUBLISHED,
				writer && s == MarklistStatus.PUBLISHED);
		return new MarklistView(m.id(), m.classId(), m.subjectId(), m.periodId(), m.planId(), s, m.submittedBy(), m.submittedAt(), m.approvedBy(),
				m.approvedAt(), m.publishedAt(), m.reopenReason(), approval, can, m.version());
	}

	private MarklistSheet sheet(CurrentUser user, ClassRights rights, PlanQueries.MarklistRow m) {
		PlanRow plan = this.queries.plan(m.classId(), m.planId(), false).orElseThrow();
		List<GradebookStudent> students = this.gradebook.roster(m.classId());
		List<UUID> ids = students.stream().map(GradebookStudent::studentId).toList();
		Map<UUID, PlanMath.PeriodScore> scores = this.periods.planScores(m.schoolId(), plan, ids);
		Map<UUID, ComponentRow> components = new HashMap<>();
		for (ComponentRow c : this.queries.components(plan.id())) {
			components.put(c.id(), c);
		}
		record Line(UUID id, BigDecimal computed, BigDecimal finalScore, String label, GradeStatus status) {
		}
		Map<UUID, Line> lines = new HashMap<>();
		this.jdbc.sql("""
				select id, student_id, computed_score, final_score, grade_label, status from period_grades
				where class_id = :class and subject_id = :subject and academic_period_id = :period""")
			.param("class", m.classId())
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.query((rs, i) -> {
				lines.put(Rows.uuid(rs, "student_id"), new Line(Rows.uuid(rs, "id"), rs.getBigDecimal("computed_score"), rs.getBigDecimal("final_score"),
						rs.getString("grade_label"), GradeStatus.valueOf(rs.getString("status"))));
				return 0;
			})
			.list();
		List<MarklistRow> rows = new ArrayList<>();
		for (UUID student : ids) {
			List<ComponentScore> parts = new ArrayList<>();
			for (PlanMath.ComponentResult c : scores.get(student).components()) {
				BigDecimal percent = (c.percent() != null) ? c.percent().setScale(2, RoundingMode.HALF_UP) : null;
				BigDecimal marks = (c.percent() != null) ? c.percent().multiply(components.get(c.componentId()).maxScore()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP) : null;
				parts.add(new ComponentScore(c.componentId(), percent, marks, c.counted()));
			}
			Line line = lines.get(student);
			BigDecimal counts = (line == null) ? null : (line.finalScore() != null) ? line.finalScore() : line.computed();
			rows.add(new MarklistRow(student, parts, (line != null) ? line.computed() : null, (line != null) ? line.finalScore() : null, counts,
					(line != null) ? line.label() : null, (line != null) ? line.id() : null, (line != null) ? line.status() : null));
		}
		return new MarklistSheet(view(user, rights, m), this.plans.view(plan), students, rows);
	}

}
