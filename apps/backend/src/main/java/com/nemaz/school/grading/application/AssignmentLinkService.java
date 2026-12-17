package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentGradebookSource;
import com.nemaz.school.assignments.GradebookAssignment;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.AssignmentLinkModels.AssignmentLinkRequest;
import com.nemaz.school.grading.application.AssignmentLinkModels.AssignmentLinkView;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.AssessmentType;
import com.nemaz.school.grading.application.GradingModels.AssessmentUpdateRequest;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A teacher's choice that an assignment counts in the gradebook (the M18 link): it makes an ASSIGNMENT assessment, or takes an
 * existing one, and brings the assignment's marks in as drafts. Who may: a reviewing teacher of the assignment (the assignments
 * module decides) who may write the marks of the subject (the gradebook decides). A subject and period that are finished (marklist
 * submitted or published, period grades or the class's period results published) take no new assessment.
 */
@Service
@Transactional
public class AssignmentLinkService {

	private final JdbcClient jdbc;

	private final AssignmentGradebookSource assignments;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final AssignmentGradeFlow flow;

	private final AuditLog audit;

	AssignmentLinkService(JdbcClient jdbc, AssignmentGradebookSource assignments, GradingAccess access, AssessmentService assessments,
			AssignmentGradeFlow flow, AuditLog audit) {
		this.jdbc = jdbc;
		this.assignments = assignments;
		this.access = access;
		this.assessments = assessments;
		this.flow = flow;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public AssignmentLinkView get(CurrentUser user, UUID schoolId, UUID assignmentId) {
		GradebookAssignment a = this.assignments.reviewable(user, schoolId, assignmentId, false);
		if (!this.access.enabled(schoolId)) {
			return new AssignmentLinkView(false, false, false, null);
		}
		return view(this.access.classRights(user, schoolId, a.classId()), a);
	}

	public AssignmentLinkView put(CurrentUser user, UUID schoolId, UUID assignmentId, AssignmentLinkRequest r) {
		GradebookAssignment a = this.assignments.reviewable(user, schoolId, assignmentId, true);
		ClassRights rights = this.access.classRights(user, schoolId, a.classId());
		if (a.archived()) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		Row linked = this.flow.linked(a.id(), true).orElse(null);
		if (linked != null) {
			change(user, rights, linked, r);
		}
		else {
			link(user, rights, a, r);
		}
		return view(rights, a);
	}

	public void remove(CurrentUser user, UUID schoolId, UUID assignmentId) {
		GradebookAssignment a = this.assignments.reviewable(user, schoolId, assignmentId, true);
		ClassRights rights = this.access.classRights(user, schoolId, a.classId());
		Row row = this.flow.linked(a.id(), true).orElseThrow(() -> ApiException.notFound("grading.assignment_not_linked"));
		GradingAccess.requireWrite(rights, row.subjectId());
		GradingAccess.requireOpen(rights);
		boolean removed = this.flow.release(row);
		this.audit.record(AuditEntry.of("grading.assignment.unlink", AuditOutcome.SUCCESS)
			.target("assessment", row.id())
			.school(schoolId)
			.metadata("assignmentId", a.id().toString())
			.metadata("assessmentRemoved", removed));
	}

	// --- internals ----------------------------------------------------------------------------------------

	private void link(CurrentUser user, ClassRights rights, GradebookAssignment a, AssignmentLinkRequest r) {
		UUID schoolId = rights.ref().schoolId();
		UUID classId = rights.ref().id();
		UUID assessmentId;
		boolean created = r.assessmentId() == null;
		if (!created) {
			assessmentId = takeExisting(rights, a, r);
		}
		else {
			UUID subject = (r.subjectId() != null) ? r.subjectId() : a.subjectId();
			if (a.subjectId() != null && !a.subjectId().equals(subject)) {
				throw ApiException.badRequest("grading.subject_invalid");
			}
			GradingAccess.requireWrite(rights, subject);
			GradingAccess.requireOpen(rights);
			if (subject != null && !this.assessments.classHasSubject(classId, subject)) {
				throw ApiException.badRequest("grading.subject_invalid");
			}
			UUID period = (r.academicPeriodId() != null) ? r.academicPeriodId() : a.academicPeriodId();
			if (period != null && !this.assessments.periodOfClass(schoolId, classId, period)) {
				throw ApiException.badRequest("grading.period_invalid");
			}
			if (r.maxScore() == null) {
				throw ApiException.badRequest("grading.max_score_required");
			}
			requireNotFinished(classId, subject, period);
			assessmentId = this.assessments.insertForAssignment(user.userId(), schoolId, classId, a.id(), subject, period, a.title(),
					r.maxScore(), r.weight());
		}
		Row row = this.assessments.load(schoolId, classId, assessmentId, true);
		this.flow.write(user.userId(), row, this.assignments.currentGrades(a.id()));
		this.audit.record(AuditEntry.of("grading.assignment.link", AuditOutcome.SUCCESS)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("assignmentId", a.id().toString())
			.metadata("created", created));
	}

	private UUID takeExisting(ClassRights rights, GradebookAssignment a, AssignmentLinkRequest r) {
		if (r.subjectId() != null || r.academicPeriodId() != null || r.maxScore() != null || r.weight() != null) {
			throw ApiException.badRequest("grading.assignment_link_invalid");
		}
		Row row = this.assessments.loadWritable(rights, r.assessmentId(), true);
		if (row.status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (row.type() == AssessmentType.QUIZ || row.assignmentId() != null || row.rubricId() != null || row.maxScore() == null
				|| (a.subjectId() != null && !a.subjectId().equals(row.subjectId()))) {
			throw ApiException.conflict("grading.assignment_not_linkable");
		}
		requireNotFinished(row.classId(), row.subjectId(), row.periodId());
		// a mark the teacher already entered is never replaced by linking
		if (this.flow.contradicts(row.id(), this.assignments.currentGrades(a.id()))) {
			throw ApiException.conflict("grading.assignment_marks_conflict");
		}
		this.jdbc.sql("""
				update assessments set assessment_type = 'ASSIGNMENT', assignment_id = :assignment, updated_at = now(), version = version + 1
				where id = :id""")
			.param("assignment", a.id())
			.param("id", row.id())
			.update();
		return row.id();
	}

	/** Changes how a linked assignment counts, through the gradebook's own update (published, marklist and result locks). */
	private void change(CurrentUser user, ClassRights rights, Row row, AssignmentLinkRequest r) {
		if (r.assessmentId() != null && !r.assessmentId().equals(row.id())) {
			throw ApiException.conflict("grading.assignment_already_linked");
		}
		if (r.subjectId() != null && !r.subjectId().equals(row.subjectId())) {
			throw ApiException.badRequest("grading.subject_invalid");
		}
		UUID period = differs(r.academicPeriodId(), row.periodId());
		BigDecimal max = differs(r.maxScore(), row.maxScore());
		BigDecimal weight = differs(r.weight(), row.weight());
		if (period == null && max == null && weight == null) {
			return;
		}
		requireNotFinished(row.classId(), row.subjectId(), row.periodId());
		if (period != null) {
			requireNotFinished(row.classId(), row.subjectId(), period);
		}
		this.assessments.update(user, rights.ref().schoolId(), rights.ref().id(), row.id(),
				new AssessmentUpdateRequest(null, period, null, null, max, weight, null));
	}

	private static UUID differs(UUID wanted, UUID stored) {
		return (wanted == null || wanted.equals(stored)) ? null : wanted;
	}

	private static BigDecimal differs(BigDecimal wanted, BigDecimal stored) {
		return (wanted == null || (stored != null && wanted.compareTo(stored) == 0)) ? null : wanted;
	}

	/** 409 when the class's marks of the subject and period are finished: nothing new is added to them. */
	private void requireNotFinished(UUID classId, UUID subjectId, UUID periodId) {
		if (periodId == null) {
			return;
		}
		if (subjectId != null) {
			if (inGroup("""
					select exists (select 1 from subject_marklists where class_id = :class and academic_period_id = :period
					  and subject_id = :subject and status in ('SUBMITTED', 'APPROVED', 'PUBLISHED'))""", classId, subjectId, periodId)) {
				throw ApiException.conflict("grading.marklist_locked");
			}
			if (inGroup("""
					select exists (select 1 from period_grades where class_id = :class and academic_period_id = :period
					  and subject_id = :subject and status <> 'DRAFT')""", classId, subjectId, periodId)) {
				throw ApiException.conflict("grading.period_grades_published");
			}
		}
		if (this.jdbc.sql("""
				select exists (select 1 from period_results where class_id = :class and academic_period_id = :period and status = 'PUBLISHED')""")
			.param("class", classId)
			.param("period", periodId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.conflict("grading.period_results_published");
		}
	}

	private boolean inGroup(String sql, UUID classId, UUID subjectId, UUID periodId) {
		return this.jdbc.sql(sql).param("class", classId).param("subject", subjectId).param("period", periodId).query(Boolean.class).single();
	}

	private AssignmentLinkView view(ClassRights rights, GradebookAssignment a) {
		Row row = this.flow.linked(a.id(), false).orElse(null);
		UUID subject = (row != null) ? row.subjectId() : a.subjectId();
		boolean canChange = !a.archived() && !rights.ref().archived() && (rights.canWrite(subject));
		boolean plan = row != null && row.subjectId() != null && row.periodId() != null && inGroup("""
				select exists (select 1 from assessment_plans where class_id = :class and academic_period_id = :period and subject_id = :subject
				  and status in ('ACTIVE', 'LOCKED'))""", row.classId(), row.subjectId(), row.periodId());
		return new AssignmentLinkView(true, canChange, plan, (row != null) ? this.assessments.view(row) : null);
	}

}
