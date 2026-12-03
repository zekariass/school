package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
import com.nemaz.school.grading.ResultAmended;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingScales.Band;
import com.nemaz.school.grading.application.GradingScales.Scale;
import com.nemaz.school.grading.application.MarklistModels.AmendmentReason;
import com.nemaz.school.grading.application.MarklistModels.AmendmentRequest;
import com.nemaz.school.grading.application.MarklistModels.AmendmentStatus;
import com.nemaz.school.grading.application.MarklistModels.AmendmentTarget;
import com.nemaz.school.grading.application.MarklistModels.AmendmentView;
import com.nemaz.school.grading.application.MarklistModels.MarklistStatus;
import com.nemaz.school.grading.application.PlanQueries.MarklistRow;
import com.nemaz.school.grading.application.PlanQueries.PlanRow;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Amendments of a published marklist (Spec_Review D25, Database_Design §4.32): after publication a change is a proposal by a person
 * who may write the subject (a mark of one assessment, or the period score) with a reason code, decided by <b>somebody else</b> who
 * holds {@code school.grading.approve}. On approval, in one transaction, the change is made, the student's line and the class's period
 * results are recomputed, an append-only {@code result_amendments} row records old and new value, labels, reason and both people, and
 * the student and the guardians are told that a result in the subject changed on a date (never the marks, a rank or the reason).
 * <ul>
 * <li>The same person can neither request and decide (the database refuses it too) nor decide twice; a proposal on a marklist that is
 * not published is refused.</li>
 * <li>The note (at most 300 characters) is read only by the graders of the subject. No mark, note or name goes into an audit entry or an
 * event.</li>
 * <li>Rubric-scored assessments are not amended here (the points of the criteria would no longer explain the mark): 409
 * {@code grading.amendment_rubric_unsupported}.</li>
 * </ul>
 */
@Service
@Transactional
public class AmendmentService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final MarklistService marklists;

	private final PlanQueries queries;

	private final PeriodGradeService periods;

	private final PeriodResultService periodResults;

	private final GradingScales scales;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	AmendmentService(JdbcClient jdbc, AuditLog audit, GradingAccess access, MarklistService marklists, PlanQueries queries, PeriodGradeService periods,
			PeriodResultService periodResults, GradingScales scales, ApplicationEventPublisher events, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.marklists = marklists;
		this.queries = queries;
		this.periods = periods;
		this.periodResults = periodResults;
		this.scales = scales;
		this.events = events;
		this.clock = clock;
	}

	private static final String VIEW = """
			select q.id, q.marklist_id, q.student_id, q.target_type, q.assessment_id, q.period_grade_id, q.new_score, q.reason_code, q.note, q.status,
			       q.requested_by, q.requested_at, q.decided_by, q.decided_at, a.old_score, a.old_label, a.new_label
			from result_amendment_requests q left join result_amendments a on a.request_id = q.id""";

	private static AmendmentView view(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new AmendmentView(Rows.uuid(rs, "id"), Rows.uuid(rs, "marklist_id"), Rows.uuid(rs, "student_id"), AmendmentTarget.valueOf(rs.getString("target_type")),
				Rows.uuid(rs, "assessment_id"), Rows.uuid(rs, "period_grade_id"), rs.getBigDecimal("new_score"), AmendmentReason.valueOf(rs.getString("reason_code")),
				rs.getString("note"), AmendmentStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "requested_by"), Rows.instant(rs, "requested_at"),
				Rows.uuid(rs, "decided_by"), Rows.instant(rs, "decided_at"), rs.getBigDecimal("old_score"), rs.getString("old_label"), rs.getString("new_label"));
	}

	@Transactional(readOnly = true)
	public List<AmendmentView> list(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		this.marklists.readable(rights, marklistId, false);
		return this.jdbc.sql(VIEW + " where q.marklist_id = :id order by q.requested_at, q.id")
			.param("id", marklistId)
			.query(AmendmentService::view)
			.list();
	}

	public AmendmentView request(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId, AmendmentRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		MarklistRow m = this.marklists.readable(rights, marklistId, true);
		GradingAccess.requireWrite(rights, m.subjectId());
		GradingAccess.requireOpen(rights);
		if (m.status() != MarklistStatus.PUBLISHED) {
			throw ApiException.conflict("grading.marklist_not_published");
		}
		BigDecimal score = r.newScore();
		if (score.stripTrailingZeros().scale() > 2) {
			throw ApiException.badRequest("grading.score_invalid");
		}
		UUID id = Ids.newId();
		UUID assessmentId = null;
		UUID periodGradeId = null;
		BigDecimal current;
		if (r.target() == AmendmentTarget.RESULT) {
			if (r.assessmentId() == null) {
				throw ApiException.badRequest("grading.amendment_invalid");
			}
			assessmentId = r.assessmentId();
			ResultRef ref = resultOf(m, assessmentId, r.studentId(), false);
			if (ref.rubric()) {
				throw ApiException.conflict("grading.amendment_rubric_unsupported");
			}
			if (score.compareTo(ref.max()) > 0) {
				throw ApiException.badRequest("grading.score_out_of_range");
			}
			current = ref.score();
		}
		else {
			if (r.assessmentId() != null) {
				throw ApiException.badRequest("grading.amendment_invalid");
			}
			if (score.compareTo(BigDecimal.valueOf(100)) > 0) {
				throw ApiException.badRequest("grading.score_out_of_range");
			}
			LineRef line = lineOf(m, r.studentId(), false);
			periodGradeId = line.id();
			current = line.score();
		}
		if (current != null && current.compareTo(score) == 0) {
			throw ApiException.badRequest("grading.amendment_no_change");
		}
		String note = (r.note() == null) ? null : PlainText.clean(r.note());
		try {
			this.jdbc.sql("""
					insert into result_amendment_requests (id, school_id, marklist_id, student_id, target_type, assessment_id, period_grade_id, new_score,
					                                       reason_code, note, requested_by, requested_at)
					values (:id, :school, :marklist, :student, :target, :assessment, :line, :score, :reason, :note, :by, :at)""")
				.param("id", id)
				.param("school", schoolId)
				.param("marklist", marklistId)
				.param("student", r.studentId())
				.param("target", r.target().name())
				.param("assessment", assessmentId)
				.param("line", periodGradeId)
				.param("score", score.setScale(2, RoundingMode.UNNECESSARY))
				.param("reason", r.reasonCode().name())
				.param("note", (note == null || note.isEmpty()) ? null : note)
				.param("by", user.userId())
				.param("at", java.sql.Timestamp.from(this.clock.instant()))
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("grading.amendment_pending");
		}
		this.audit.record(AuditEntry.of("grading.amendment.request", AuditOutcome.SUCCESS)
			.target("amendment_request", id)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("marklistId", marklistId.toString())
			.metadata("target", r.target().name())
			.metadata("reason", r.reasonCode().name()));
		return one(id);
	}

	/** Approves: makes the change, records it, tells the family. A different person than the requester, holding school.grading.approve. */
	public AmendmentView approve(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId, UUID amendmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		requireApprover(user, schoolId);
		MarklistRow m = this.marklists.readable(rights, marklistId, true);
		GradingAccess.requireOpen(rights);
		Pending p = pending(marklistId, amendmentId);
		if (user.userId().equals(p.requestedBy())) {
			throw ApiException.conflict("grading.approver_same_person");
		}
		if (m.status() != MarklistStatus.PUBLISHED) {
			throw ApiException.conflict("grading.marklist_not_published");
		}
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + m.subjectId() + ":" + m.periodId());
		PlanRow plan = this.queries.plan(classId, m.planId(), true).orElseThrow();
		BigDecimal oldScore;
		String oldLabel;
		String newLabel;
		UUID resultId = null;
		UUID lineId = null;
		if (p.target() == AmendmentTarget.RESULT) {
			ResultRef ref = resultOf(m, p.assessmentId(), p.studentId(), true);
			if (ref.rubric()) {
				throw ApiException.conflict("grading.amendment_rubric_unsupported");
			}
			if (p.newScore().compareTo(ref.max()) > 0) {
				throw ApiException.badRequest("grading.score_out_of_range");
			}
			Scale scale = this.scales.forAssessment(schoolId, ref.schemeId()).orElse(null);
			Band band = (scale != null) ? scale.forScore(p.newScore(), ref.max()).orElse(null) : null;
			oldScore = ref.score();
			oldLabel = ref.label();
			newLabel = (band != null) ? band.label() : null;
			resultId = ref.id();
			this.jdbc.sql("""
					update assessment_results set score = :score, is_absent = false, is_excused = false, grade_band_id = :band, grade_label = :label,
					       graded_by = :by, graded_at = :at, updated_at = now(), version = version + 1 where id = :id""")
				.param("score", p.newScore())
				.param("band", (band != null) ? band.id() : null)
				.param("label", newLabel)
				.param("by", p.requestedBy())
				.param("at", java.sql.Timestamp.from(this.clock.instant()))
				.param("id", resultId)
				.update();
			this.periods.recomputePlan(schoolId, classId, plan, p.studentId());
		}
		else {
			LineRef line = lineOf(m, p.studentId(), true);
			Scale scale = this.scales.forAssessment(schoolId, plan.schemeId()).orElse(null);
			Band band = (scale != null) ? scale.forPercent(p.newScore()).orElse(null) : null;
			oldScore = line.score();
			oldLabel = line.label();
			newLabel = (band != null) ? band.label() : null;
			lineId = line.id();
			this.jdbc.sql("""
					update period_grades set final_score = :score, override_reason_code = 'CORRECTION', overridden_by = :by, overridden_at = :at,
					       grade_label = :label, updated_at = now(), version = version + 1 where id = :id""")
				.param("score", p.newScore())
				.param("by", p.requestedBy())
				.param("at", java.sql.Timestamp.from(this.clock.instant()))
				.param("label", newLabel)
				.param("id", lineId)
				.update();
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				insert into result_amendments (id, school_id, marklist_id, student_id, request_id, target_type, assessment_id, assessment_result_id,
				                               period_grade_id, old_score, new_score, old_label, new_label, reason_code, note, amended_by, approved_by, amended_at)
				values (:id, :school, :marklist, :student, :request, :target, :assessment, :result, :line, :old, :new, :oldLabel, :newLabel, :reason, :note,
				        :amender, :approver, :at)""")
			.param("id", Ids.newId())
			.param("school", schoolId)
			.param("marklist", marklistId)
			.param("student", p.studentId())
			.param("request", p.id())
			.param("target", p.target().name())
			.param("assessment", p.assessmentId())
			.param("result", resultId)
			.param("line", lineId)
			.param("old", oldScore)
			.param("new", p.newScore())
			.param("oldLabel", oldLabel)
			.param("newLabel", newLabel)
			.param("reason", p.reason())
			.param("note", p.note())
			.param("amender", p.requestedBy())
			.param("approver", user.userId())
			.param("at", java.sql.Timestamp.from(now))
			.update();
		this.jdbc.sql("update result_amendment_requests set status = 'APPROVED', decided_by = :by, decided_at = :at where id = :id")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(now))
			.param("id", p.id())
			.update();
		this.periodResults.recomputeIfAny(schoolId, classId, m.periodId());
		this.events.publishEvent(new ResultAmended(Ids.newId(), schoolId, classId, m.subjectId(), p.studentId(), localDate(schoolId, now)));
		this.audit.record(AuditEntry.of("grading.amendment.approve", AuditOutcome.SUCCESS)
			.target("amendment_request", p.id())
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("marklistId", marklistId.toString())
			.metadata("target", p.target().name())
			.metadata("reason", p.reason()));
		return one(p.id());
	}

	public AmendmentView reject(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId, UUID amendmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		requireApprover(user, schoolId);
		this.marklists.readable(rights, marklistId, true);
		Pending p = pending(marklistId, amendmentId);
		if (user.userId().equals(p.requestedBy())) {
			throw ApiException.conflict("grading.approver_same_person");
		}
		this.jdbc.sql("update result_amendment_requests set status = 'REJECTED', decided_by = :by, decided_at = :at where id = :id")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("id", p.id())
			.update();
		this.audit.record(AuditEntry.of("grading.amendment.reject", AuditOutcome.SUCCESS)
			.target("amendment_request", p.id())
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("marklistId", marklistId.toString()));
		return one(p.id());
	}

	// --- internals -------------------------------------------------------------------------------------------

	private void requireApprover(CurrentUser user, UUID schoolId) {
		if (!this.access.canApprove(user, schoolId)) {
			throw ApiException.forbidden("grading.not_allowed");
		}
	}

	private record Pending(UUID id, UUID studentId, AmendmentTarget target, UUID assessmentId, BigDecimal newScore, String reason, String note,
			UUID requestedBy, String status) {
	}

	private Pending pending(UUID marklistId, UUID amendmentId) {
		Pending p = this.jdbc.sql("""
				select id, student_id, target_type, assessment_id, new_score, reason_code, note, requested_by, status from result_amendment_requests
				where id = :id and marklist_id = :marklist for update""")
			.param("id", amendmentId)
			.param("marklist", marklistId)
			.query((rs, i) -> new Pending(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), AmendmentTarget.valueOf(rs.getString("target_type")),
					Rows.uuid(rs, "assessment_id"), rs.getBigDecimal("new_score"), rs.getString("reason_code"), rs.getString("note"),
					Rows.uuid(rs, "requested_by"), rs.getString("status")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.amendment_not_found"));
		if (!"PENDING".equals(p.status())) {
			throw ApiException.conflict("grading.amendment_decided");
		}
		return p;
	}

	private record ResultRef(UUID id, BigDecimal score, String label, BigDecimal max, UUID schemeId, boolean rubric) {
	}

	/** A PUBLISHED result of the marklist's plan: 404 when the assessment is not in the plan or the student has no published result. */
	private ResultRef resultOf(MarklistRow m, UUID assessmentId, UUID studentId, boolean lock) {
		return this.jdbc.sql("""
				select r.id, r.score, r.grade_label, a.max_score, a.grading_scheme_id, a.rubric_id from assessment_results r
				join assessments a on a.id = r.assessment_id and a.school_id = r.school_id
				join assessment_plan_components c on c.id = a.assessment_plan_component_id and c.school_id = a.school_id
				where r.assessment_id = :assessment and r.student_id = :student and c.plan_id = :plan and a.class_id = :class
				  and r.status = 'PUBLISHED' and a.status = 'PUBLISHED'""" + (lock ? " for update of r" : ""))
			.param("assessment", assessmentId)
			.param("student", studentId)
			.param("plan", m.planId())
			.param("class", m.classId())
			.query((rs, i) -> new ResultRef(Rows.uuid(rs, "id"), rs.getBigDecimal("score"), rs.getString("grade_label"), rs.getBigDecimal("max_score"),
					Rows.uuid(rs, "grading_scheme_id"), rs.getObject("rubric_id") != null))
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.result_not_found"));
	}

	private record LineRef(UUID id, BigDecimal score, String label) {
	}

	private LineRef lineOf(MarklistRow m, UUID studentId, boolean lock) {
		return this.jdbc.sql("""
				select id, coalesce(final_score, computed_score) as score, grade_label from period_grades
				where class_id = :class and subject_id = :subject and academic_period_id = :period and student_id = :student and status = 'PUBLISHED'"""
				+ (lock ? " for update" : ""))
			.param("class", m.classId())
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.param("student", studentId)
			.query((rs, i) -> new LineRef(Rows.uuid(rs, "id"), rs.getBigDecimal("score"), rs.getString("grade_label")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.result_not_found"));
	}

	private AmendmentView one(UUID id) {
		return this.jdbc.sql(VIEW + " where q.id = :id").param("id", id).query(AmendmentService::view).single();
	}

	/** The school-local date of the instant (the school's time zone, else UTC). */
	private LocalDate localDate(UUID schoolId, Instant instant) {
		String zone = this.jdbc.sql("select timezone from schools where id = :id").param("id", schoolId).query(String.class).optional().orElse("UTC");
		try {
			return LocalDate.ofInstant(instant, ZoneId.of(zone));
		}
		catch (java.time.DateTimeException ex) {
			return LocalDate.ofInstant(instant, ZoneId.of("UTC"));
		}
	}

}
