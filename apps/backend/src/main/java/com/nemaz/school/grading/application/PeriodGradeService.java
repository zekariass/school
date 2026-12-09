package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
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
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.grading.GradesPublished;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.GradeStatus;
import com.nemaz.school.grading.application.GradingModels.GradingOverrideReason;
import com.nemaz.school.grading.application.GradingModels.OverrideRequest;
import com.nemaz.school.grading.application.GradingModels.PeriodCommentRequest;
import com.nemaz.school.grading.application.GradingModels.PeriodComputed;
import com.nemaz.school.grading.application.GradingModels.PeriodGradeView;
import com.nemaz.school.grading.application.GradingModels.PeriodRequest;
import com.nemaz.school.grading.application.GradingModels.PeriodUnpublishRequest;
import com.nemaz.school.grading.application.GradingScales.Scale;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Period grades (Database_Design §4.22): one line per student, subject and academic period of a class, <b>computed from the
 * weights</b> of the assessments of that subject and period and never by deltas (a recomputation starts from the marks), with the
 * teacher's override on top.
 * <ul>
 * <li><b>Counted assessments:</b> those of the class, subject and period with a weight above zero that are being graded or are
 * published. A student's percentage is the weighted mean of {@code score / maxScore * 100} over the assessments they have a mark
 * for; an excused result is left out (its weight goes to the others); an absent one counts as 0 when the school setting
 * {@code grading.absent_counts_as_zero} is on (the default), else it is left out like an excused one; an assessment with no mark
 * yet for the student is left out. No counted mark: no computed score. Two decimals, half up.</li>
 * <li><b>Override:</b> a score from 0 to 100 with a reason code, audited; a recomputation keeps it. The label is that of the
 * score that counts, from the school's default scheme (else the country's).</li>
 * <li><b>Publication</b> recomputes first, then needs every counted assessment published (a period line never shows what its
 * assessments do not); a published line cannot change (a manager takes it back with a reason code).</li>
 * </ul>
 */
@Service
@Transactional
public class PeriodGradeService {

	static final String ABSENT_AS_ZERO = "grading.absent_counts_as_zero";

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final GradingScales scales;

	private final SettingsService settings;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final PlanQueries plans;

	private final PeriodResultService periodResults;

	PeriodGradeService(JdbcClient jdbc, AuditLog audit, GradingAccess access, AssessmentService assessments, GradingScales scales,
			SettingsService settings, ApplicationEventPublisher events, Clock clock, PlanQueries plans, PeriodResultService periodResults) {
		this.plans = plans;
		this.periodResults = periodResults;
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.assessments = assessments;
		this.scales = scales;
		this.settings = settings;
		this.events = events;
		this.clock = clock;
	}

	private static final String COLUMNS = """
			id, student_id, subject_id, academic_period_id, computed_score, final_score, grade_label, teacher_comment, override_reason_code,
			status, published_at, version""";

	private static PeriodGradeView view(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		BigDecimal computed = rs.getBigDecimal("computed_score");
		BigDecimal fin = rs.getBigDecimal("final_score");
		String reason = rs.getString("override_reason_code");
		return new PeriodGradeView(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "academic_period_id"), computed, fin, (fin != null) ? fin : computed, rs.getString("grade_label"),
				rs.getString("teacher_comment"), (reason != null) ? GradingOverrideReason.valueOf(reason) : null,
				GradeStatus.valueOf(rs.getString("status")), Rows.instant(rs, "published_at"), rs.getInt("version"));
	}

	@Transactional(readOnly = true)
	public List<PeriodGradeView> list(CurrentUser user, UUID schoolId, UUID classId, UUID subjectId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!rights.canRead(subjectId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
		return lines(classId, subjectId, periodId);
	}

	List<PeriodGradeView> lines(UUID classId, UUID subjectId, UUID periodId) {
		return this.jdbc.sql("select " + COLUMNS + " from period_grades where class_id = :class and subject_id = :subject and academic_period_id = :period order by student_id")
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(PeriodGradeService::view)
			.list();
	}

	/** (Re)computes the lines of every ACTIVE student of the class for a subject and period. */
	public PeriodComputed compute(CurrentUser user, UUID schoolId, UUID classId, PeriodRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		GradingAccess.requireWrite(rights, r.subjectId());
		GradingAccess.requireOpen(rights);
		requireGroup(schoolId, classId, r.subjectId(), r.academicPeriodId());
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + r.subjectId() + ":" + r.academicPeriodId());
		requireNoPublishedLine(classId, r.subjectId(), r.academicPeriodId());
		int counted = recompute(schoolId, classId, r.subjectId(), r.academicPeriodId());
		this.audit.record(AuditEntry.of("grading.period.compute", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("subjectId", r.subjectId().toString())
			.metadata("periodId", r.academicPeriodId().toString())
			.metadata("assessments", counted));
		return new PeriodComputed(counted, lines(classId, r.subjectId(), r.academicPeriodId()));
	}

	public PeriodGradeView override(CurrentUser user, UUID schoolId, UUID classId, UUID periodGradeId, OverrideRequest r) {
		Line line = lockLine(user, schoolId, classId, periodGradeId);
		if (r.expectedVersion() != null && r.expectedVersion() != line.version()) {
			throw ApiException.conflict("grading.result_changed");
		}
		Scale scale = this.scales.schoolDefault(schoolId).orElse(null);
		this.jdbc.sql("""
				update period_grades set final_score = :score, override_reason_code = :reason, overridden_by = :by, overridden_at = :at,
				       grade_label = :label, updated_at = now(), version = version + 1 where id = :id""")
			.param("score", r.finalScore().setScale(2, RoundingMode.HALF_UP))
			.param("reason", r.reasonCode().name())
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("label", label(scale, r.finalScore()))
			.param("id", periodGradeId)
			.update();
		this.audit.record(AuditEntry.of("grading.period.override", AuditOutcome.SUCCESS)
			.target("period_grade", periodGradeId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("reason", r.reasonCode().name()));
		return one(periodGradeId);
	}

	public PeriodGradeView clearOverride(CurrentUser user, UUID schoolId, UUID classId, UUID periodGradeId) {
		Line line = lockLine(user, schoolId, classId, periodGradeId);
		Scale scale = this.scales.schoolDefault(schoolId).orElse(null);
		BigDecimal computed = this.jdbc.sql("select computed_score from period_grades where id = :id").param("id", periodGradeId).query(BigDecimal.class).optional().orElse(null);
		this.jdbc.sql("""
				update period_grades set final_score = null, override_reason_code = null, overridden_by = null, overridden_at = null,
				       grade_label = :label, updated_at = now(), version = version + 1 where id = :id""")
			.param("label", label(scale, computed))
			.param("id", line.id())
			.update();
		this.audit.record(AuditEntry.of("grading.period.override_clear", AuditOutcome.SUCCESS)
			.target("period_grade", periodGradeId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
		return one(periodGradeId);
	}

	public PeriodGradeView comment(CurrentUser user, UUID schoolId, UUID classId, UUID periodGradeId, PeriodCommentRequest r) {
		lockLine(user, schoolId, classId, periodGradeId);
		String text = PlainText.clean(r.teacherComment());
		this.jdbc.sql("update period_grades set teacher_comment = :text, updated_at = now(), version = version + 1 where id = :id")
			.param("text", text.isEmpty() ? null : text)
			.param("id", periodGradeId)
			.update();
		this.audit.record(AuditEntry.of("grading.period.comment", AuditOutcome.SUCCESS)
			.target("period_grade", periodGradeId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
		return one(periodGradeId);
	}

	/** Recomputes, then releases the lines that have a score to the students and their guardians. */
	public PeriodComputed publish(CurrentUser user, UUID schoolId, UUID classId, PeriodRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		GradingAccess.requireWrite(rights, r.subjectId());
		GradingAccess.requireOpen(rights);
		requireGroup(schoolId, classId, r.subjectId(), r.academicPeriodId());
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + r.subjectId() + ":" + r.academicPeriodId());
		if (this.plans.countingPlan(classId, r.subjectId(), r.academicPeriodId()).isPresent()) {
			// a subject with an assessment plan is published through its marklist (M40)
			throw ApiException.conflict("grading.marklist_required");
		}
		int counted = countedAssessments(classId, r.subjectId(), r.academicPeriodId()).size();
		if (counted == 0) {
			throw ApiException.conflict("grading.nothing_to_publish");
		}
		boolean unpublished = this.jdbc.sql("""
				select exists (select 1 from assessments where class_id = :class and subject_id = :subject and academic_period_id = :period
				  and weight > 0 and status <> 'PUBLISHED')""")
			.param("class", classId)
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.query(Boolean.class)
			.single();
		if (unpublished) {
			throw ApiException.conflict("grading.period_has_unpublished");
		}
		requireNoPublishedLine(classId, r.subjectId(), r.academicPeriodId());
		recompute(schoolId, classId, r.subjectId(), r.academicPeriodId());
		Instant now = this.clock.instant();
		int published = this.jdbc.sql("""
				update period_grades set status = 'PUBLISHED', published_at = :at, updated_at = now(), version = version + 1
				where class_id = :class and subject_id = :subject and academic_period_id = :period and status <> 'PUBLISHED'
				  and coalesce(final_score, computed_score) is not null""")
			.param("at", java.sql.Timestamp.from(now))
			.param("class", classId)
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.update();
		if (published == 0) {
			throw ApiException.conflict("grading.nothing_to_publish");
		}
		this.events.publishEvent(new GradesPublished(Ids.newId(), schoolId, classId, GradesPublished.Kind.PERIOD, null, r.subjectId(),
				r.academicPeriodId(), java.util.List.of(), now));
		this.audit.record(AuditEntry.of("grading.period.publish", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("subjectId", r.subjectId().toString())
			.metadata("periodId", r.academicPeriodId().toString())
			.metadata("lines", published));
		return new PeriodComputed(counted, lines(classId, r.subjectId(), r.academicPeriodId()));
	}

	/** A grading manager takes published period lines back, with a reason code. */
	public PeriodComputed unpublish(CurrentUser user, UUID schoolId, UUID classId, PeriodUnpublishRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!rights.manage()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		requireGroup(schoolId, classId, r.subjectId(), r.academicPeriodId());
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + r.subjectId() + ":" + r.academicPeriodId());
		if (this.plans.countingPlan(classId, r.subjectId(), r.academicPeriodId()).isPresent()) {
			throw ApiException.conflict("grading.marklist_required");
		}
		int back = this.jdbc.sql("""
				update period_grades set status = 'DRAFT', published_at = null, updated_at = now(), version = version + 1
				where class_id = :class and subject_id = :subject and academic_period_id = :period and status = 'PUBLISHED'""")
			.param("class", classId)
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.update();
		if (back == 0) {
			throw ApiException.conflict("grading.period_not_published");
		}
		this.periodResults.recomputeIfAny(schoolId, classId, r.academicPeriodId());
		this.audit.record(AuditEntry.of("grading.period.unpublish", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("subjectId", r.subjectId().toString())
			.metadata("periodId", r.academicPeriodId().toString())
			.metadata("reason", r.reasonCode().name())
			.metadata("lines", back));
		return new PeriodComputed(countedAssessments(classId, r.subjectId(), r.academicPeriodId()).size(), lines(classId, r.subjectId(), r.academicPeriodId()));
	}

	// --- internals -------------------------------------------------------------------------------------------

	private void requireNoPublishedLine(UUID classId, UUID subjectId, UUID periodId) {
		boolean published = this.jdbc.sql("""
				select exists (select 1 from period_grades where class_id = :class and subject_id = :subject and academic_period_id = :period
				  and status = 'PUBLISHED')""")
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(Boolean.class)
			.single();
		if (published) {
			throw ApiException.conflict("grading.period_grades_published");
		}
		boolean finalLine = this.jdbc.sql("""
				select exists (select 1 from period_grades where class_id = :class and subject_id = :subject and academic_period_id = :period
				  and status = 'FINAL')""")
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query(Boolean.class)
			.single();
		if (finalLine) {
			// the lines of a submitted marklist change only after it is reopened (M40)
			throw ApiException.conflict("grading.marklist_locked");
		}
	}

	private record Line(UUID id, UUID subjectId, GradeStatus status, int version) {
	}

	/** A line of the class the caller may change: unreadable is 404, not writable 403, a published line 409. */
	private Line lockLine(CurrentUser user, UUID schoolId, UUID classId, UUID periodGradeId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Line line = this.jdbc.sql("select id, subject_id, status, version from period_grades where id = :id and class_id = :class and school_id = :school for update")
			.param("id", periodGradeId)
			.param("class", classId)
			.param("school", schoolId)
			.query((rs, i) -> new Line(Rows.uuid(rs, "id"), Rows.uuid(rs, "subject_id"), GradeStatus.valueOf(rs.getString("status")), rs.getInt("version")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.period_grade_not_found"));
		if (!rights.canRead(line.subjectId())) {
			throw ApiException.notFound("grading.period_grade_not_found");
		}
		GradingAccess.requireWrite(rights, line.subjectId());
		GradingAccess.requireOpen(rights);
		if (line.status() == GradeStatus.PUBLISHED) {
			throw ApiException.conflict("grading.period_grades_published");
		}
		if (line.status() == GradeStatus.FINAL) {
			throw ApiException.conflict("grading.marklist_locked");
		}
		return line;
	}

	private PeriodGradeView one(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from period_grades where id = :id").param("id", id).query(PeriodGradeService::view).single();
	}

	private void requireGroup(UUID schoolId, UUID classId, UUID subjectId, UUID periodId) {
		if (!this.assessments.classHasSubject(classId, subjectId)) {
			throw ApiException.badRequest("grading.subject_invalid");
		}
		if (!this.assessments.periodOfClass(schoolId, classId, periodId)) {
			throw ApiException.badRequest("grading.period_invalid");
		}
	}

	record Counted(UUID id, BigDecimal max, BigDecimal weight) {
	}

	private List<Counted> countedAssessments(UUID classId, UUID subjectId, UUID periodId) {
		return this.jdbc.sql("""
				select id, max_score, weight from assessments where class_id = :class and subject_id = :subject and academic_period_id = :period
				  and status in ('GRADING', 'PUBLISHED') and weight > 0 and max_score > 0 order by id""")
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query((rs, i) -> new Counted(Rows.uuid(rs, "id"), rs.getBigDecimal("max_score"), rs.getBigDecimal("weight")))
			.list();
	}

	record Mark(BigDecimal score, boolean absent, boolean excused) {
	}

	/** Starts from the marks: the lines of the group are written whole, so a repeat gives the same lines. Returns the assessments counted. */
	int recompute(UUID schoolId, UUID classId, UUID subjectId, UUID periodId) {
		PlanQueries.PlanRow plan = this.plans.countingPlan(classId, subjectId, periodId).orElse(null);
		if (plan != null) {
			return recomputePlan(schoolId, classId, plan, null);
		}
		List<Counted> counted = countedAssessments(classId, subjectId, periodId);
		List<UUID> students = this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE' order by student_id")
			.param("class", classId)
			.query(UUID.class)
			.list();
		Map<UUID, Map<UUID, Mark>> marks = new HashMap<>();
		if (!counted.isEmpty()) {
			this.jdbc.sql("select assessment_id, student_id, score, is_absent, is_excused from assessment_results where assessment_id in (:ids)")
				.param("ids", counted.stream().map(Counted::id).toList())
				.query((rs, i) -> {
					marks.computeIfAbsent(Rows.uuid(rs, "student_id"), (k) -> new HashMap<>())
						.put(Rows.uuid(rs, "assessment_id"), new Mark(rs.getBigDecimal("score"), rs.getBoolean("is_absent"), rs.getBoolean("is_excused")));
					return 0;
				})
				.list();
		}
		boolean absentAsZero = this.settings.getBoolean(ABSENT_AS_ZERO, SettingScope.school(schoolId));
		Scale scale = this.scales.schoolDefault(schoolId).orElse(null);
		Map<UUID, BigDecimal> overrides = new HashMap<>();
		this.jdbc.sql("select student_id, final_score from period_grades where class_id = :class and subject_id = :subject and academic_period_id = :period and final_score is not null")
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.query((rs, i) -> {
				overrides.put(Rows.uuid(rs, "student_id"), rs.getBigDecimal("final_score"));
				return 0;
			})
			.list();
		Instant now = this.clock.instant();
		for (UUID student : students) {
			BigDecimal computed = percent(counted, marks.getOrDefault(student, Map.of()), absentAsZero);
			BigDecimal counts = (overrides.get(student) != null) ? overrides.get(student) : computed;
			this.jdbc.sql("""
					insert into period_grades (id, school_id, student_id, class_id, subject_id, academic_period_id, computed_score, grade_label, computed_at, status)
					values (:id, :school, :student, :class, :subject, :period, :computed, :label, :at, 'DRAFT')
					on conflict (student_id, subject_id, academic_period_id, class_id) do update
					  set computed_score = excluded.computed_score, grade_label = excluded.grade_label, computed_at = excluded.computed_at,
					      updated_at = now(), version = period_grades.version + 1""")
				.param("id", Ids.newId())
				.param("school", schoolId)
				.param("student", student)
				.param("class", classId)
				.param("subject", subjectId)
				.param("period", periodId)
				.param("computed", computed)
				.param("label", label(scale, counts))
				.param("at", java.sql.Timestamp.from(now))
				.update();
		}
		return counted.size();
	}

	// --- the plan path (M40) -----------------------------------------------------------------------------

	/**
	 * The period lines of a group that has an ACTIVE or LOCKED assessment plan: the weighted components of the plan, computed from the
	 * marks (never by deltas) and rounded once by the rule of the plan's scheme (else the school's default). Only the assessments that
	 * belong to a component and are being graded or published count. A line the families already see is never rewritten, except when
	 * {@code onlyStudent} is given: an approved amendment, which recomputes that one line and leaves the others alone. Returns the
	 * number of assessments that counted.
	 */
	int recomputePlan(UUID schoolId, UUID classId, PlanQueries.PlanRow plan, UUID onlyStudent) {
		List<UUID> students = (onlyStudent != null) ? List.of(onlyStudent) : activeStudents(classId);
		Map<UUID, PlanMath.PeriodScore> scores = planScores(schoolId, plan, students);
		Scale scale = this.scales.forAssessment(schoolId, plan.schemeId()).orElse(null);
		int places = (scale != null) ? scale.places() : 2;
		RoundingMode mode = (scale != null) ? scale.mode() : RoundingMode.HALF_UP;
		Map<UUID, BigDecimal> overrides = new HashMap<>();
		this.jdbc.sql("select student_id, final_score from period_grades where class_id = :class and subject_id = :subject and academic_period_id = :period and final_score is not null")
			.param("class", classId)
			.param("subject", plan.subjectId())
			.param("period", plan.periodId())
			.query((rs, i) -> {
				overrides.put(Rows.uuid(rs, "student_id"), rs.getBigDecimal("final_score"));
				return 0;
			})
			.list();
		UUID marklist = this.plans.marklistOfGroup(classId, plan.subjectId(), plan.periodId()).map(PlanQueries.MarklistRow::id).orElse(null);
		Instant now = this.clock.instant();
		for (UUID student : students) {
			BigDecimal computed = PlanMath.round(scores.get(student).percent(), places, mode);
			BigDecimal counts = (overrides.get(student) != null) ? overrides.get(student) : computed;
			this.jdbc.sql("""
					insert into period_grades (id, school_id, student_id, class_id, subject_id, academic_period_id, computed_score, grade_label, computed_at, status, marklist_id)
					values (:id, :school, :student, :class, :subject, :period, :computed, :label, :at, 'DRAFT', :marklist)
					on conflict (student_id, subject_id, academic_period_id, class_id) do update
					  set computed_score = excluded.computed_score, grade_label = excluded.grade_label, computed_at = excluded.computed_at,
					      marklist_id = excluded.marklist_id, updated_at = now(), version = period_grades.version + 1
					  where period_grades.status <> 'PUBLISHED' or :amendment""")
				.param("id", Ids.newId())
				.param("school", schoolId)
				.param("student", student)
				.param("class", classId)
				.param("subject", plan.subjectId())
				.param("period", plan.periodId())
				.param("computed", computed)
				.param("label", label(scale, counts))
				.param("at", java.sql.Timestamp.from(now))
				.param("marklist", marklist)
				.param("amendment", onlyStudent != null)
				.update();
		}
		return countedPlanAssessments(plan.id()).stream().mapToInt((c) -> c.assessments().size()).sum();
	}

	List<UUID> activeStudents(UUID classId) {
		return this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE' order by student_id")
			.param("class", classId)
			.query(UUID.class)
			.list();
	}

	/** The components of the plan with the assessments that count (being graded or published), for the arithmetic. */
	List<PlanMath.Component> countedPlanAssessments(UUID planId) {
		Map<UUID, List<PlanMath.Assessment>> byComponent = new HashMap<>();
		this.jdbc.sql("""
				select a.id, a.assessment_plan_component_id as component_id, a.max_score from assessments a
				join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				where c.plan_id = :plan and a.status in ('GRADING', 'PUBLISHED') and a.max_score > 0 order by a.id""")
			.param("plan", planId)
			.query((rs, i) -> {
				byComponent.computeIfAbsent(Rows.uuid(rs, "component_id"), (k) -> new java.util.ArrayList<>())
					.add(new PlanMath.Assessment(Rows.uuid(rs, "id"), rs.getBigDecimal("max_score")));
				return 0;
			})
			.list();
		List<PlanMath.Component> out = new java.util.ArrayList<>();
		for (PlanQueries.ComponentRow c : this.plans.components(planId)) {
			out.add(new PlanMath.Component(c.id(), c.weightPct(), c.dropLowestN(), byComponent.getOrDefault(c.id(), List.of())));
		}
		return out;
	}

	/** Each student's components and score (not yet rounded) from the marks of the plan's assessments. */
	Map<UUID, PlanMath.PeriodScore> planScores(UUID schoolId, PlanQueries.PlanRow plan, List<UUID> students) {
		List<PlanMath.Component> components = countedPlanAssessments(plan.id());
		List<UUID> assessmentIds = components.stream().flatMap((c) -> c.assessments().stream()).map(PlanMath.Assessment::id).toList();
		Map<UUID, Map<UUID, PlanMath.Mark>> marks = new HashMap<>();
		if (!assessmentIds.isEmpty() && !students.isEmpty()) {
			this.jdbc.sql("select assessment_id, student_id, score, is_absent, is_excused from assessment_results where assessment_id in (:ids) and student_id in (:students)")
				.param("ids", assessmentIds)
				.param("students", students)
				.query((rs, i) -> {
					marks.computeIfAbsent(Rows.uuid(rs, "student_id"), (k) -> new HashMap<>())
						.put(Rows.uuid(rs, "assessment_id"), new PlanMath.Mark(rs.getBigDecimal("score"), rs.getBoolean("is_absent"), rs.getBoolean("is_excused")));
					return 0;
				})
				.list();
		}
		boolean absentAsZero = this.settings.getBoolean(ABSENT_AS_ZERO, SettingScope.school(schoolId));
		Map<UUID, PlanMath.PeriodScore> out = new HashMap<>();
		for (UUID student : students) {
			out.put(student, PlanMath.periodScore(components, marks.getOrDefault(student, Map.of()), absentAsZero));
		}
		return out;
	}

	/** The weighted mean percentage of the marks the student has, or null when none counts. */
	static BigDecimal percent(List<Counted> counted, Map<UUID, Mark> marks, boolean absentAsZero) {
		BigDecimal sum = BigDecimal.ZERO;
		BigDecimal weights = BigDecimal.ZERO;
		for (Counted a : counted) {
			Mark m = marks.get(a.id());
			if (m == null || m.excused()) {
				continue;
			}
			BigDecimal pct;
			if (m.absent()) {
				if (!absentAsZero) {
					continue;
				}
				pct = BigDecimal.ZERO;
			}
			else if (m.score() == null) {
				continue;
			}
			else {
				pct = m.score().multiply(HUNDRED).divide(a.max(), 6, RoundingMode.HALF_UP);
			}
			sum = sum.add(pct.multiply(a.weight()));
			weights = weights.add(a.weight());
		}
		return (weights.signum() == 0) ? null : sum.divide(weights, 2, RoundingMode.HALF_UP);
	}

	private static String label(Scale scale, BigDecimal percent) {
		if (scale == null || percent == null) {
			return null;
		}
		return scale.forPercent(percent).map(GradingScales.Band::label).orElse(null);
	}

}
