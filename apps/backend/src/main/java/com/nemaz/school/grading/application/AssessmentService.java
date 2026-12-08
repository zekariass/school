package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentRequest;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.AssessmentType;
import com.nemaz.school.grading.application.GradingModels.AssessmentUpdateRequest;
import com.nemaz.school.grading.application.GradingModels.AssessmentView;
import com.nemaz.school.grading.application.GradingModels.Counts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Assessments of a class (Database_Design §4.22, R-15): the gradable record of an offline EXAM, a PROJECT, PARTICIPATION or a
 * CUSTOM task. The online sources (QUIZ, ASSIGNMENT) are created by their own modules and are refused here. Rules:
 * <ul>
 * <li>the people who grade the class (see {@link GradingAccess}) create, change and delete assessments of the subjects they may
 * write; a subject is one of the class's subjects; an assessment of no subject is for the lead and co-teachers and managers;</li>
 * <li>the scheme is one of the school's own (else the default applies); a rubric is one the caller may use, and then the maximum
 * score is the rubric's;</li>
 * <li>a PUBLISHED assessment cannot change (amendments are M40); the maximum, scheme and rubric also lock once any result row
 * exists; deleting needs a DRAFT or GRADING assessment without marks.</li>
 * </ul>
 */
@Service
@Transactional
public class AssessmentService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final RubricService rubrics;

	private final CurriculumTagging tagging;

	private final PlanQueries plans;

	AssessmentService(JdbcClient jdbc, AuditLog audit, GradingAccess access, RubricService rubrics, CurriculumTagging tagging, PlanQueries plans) {
		this.plans = plans;
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.rubrics = rubrics;
		this.tagging = tagging;
	}

	/** An assessment as the rules need it. */
	record Row(UUID id, UUID schoolId, UUID classId, UUID subjectId, UUID periodId, AssessmentType type, String title, UUID schemeId,
			UUID rubricId, BigDecimal maxScore, BigDecimal weight, LocalDate assessedOn, AssessmentStatus status, Instant publishedAt,
			int version, UUID componentId, UUID assignmentId) {
	}

	static final String COLUMNS = """
			a.id, a.school_id, a.class_id, a.subject_id, a.academic_period_id, a.assessment_type, a.title, a.grading_scheme_id, a.rubric_id,
			a.max_score, a.weight, a.assessed_on, a.status, a.results_published_at, a.version, a.assessment_plan_component_id, a.assignment_id""";

	static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "academic_period_id"), AssessmentType.valueOf(rs.getString("assessment_type")), rs.getString("title"),
				Rows.uuid(rs, "grading_scheme_id"), Rows.uuid(rs, "rubric_id"), rs.getBigDecimal("max_score"), rs.getBigDecimal("weight"),
				Rows.date(rs, "assessed_on"), AssessmentStatus.valueOf(rs.getString("status")), Rows.instant(rs, "results_published_at"),
				rs.getInt("version"), Rows.uuid(rs, "assessment_plan_component_id"),
				Rows.uuid(rs, "assignment_id"));
	}

	/** The assessment of the class, locked when asked; 404 {@code grading.assessment_not_found} when it is not in this class. */
	Row load(UUID schoolId, UUID classId, UUID assessmentId, boolean lock) {
		return this.jdbc.sql("select " + COLUMNS + " from assessments a where a.id = :id and a.class_id = :class and a.school_id = :school"
				+ (lock ? " for update" : ""))
			.param("id", assessmentId)
			.param("class", classId)
			.param("school", schoolId)
			.query(AssessmentService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.assessment_not_found"));
	}

	/** The assessment for a reader: what the caller may not read is 404, as if it did not exist. */
	Row loadReadable(ClassRights rights, UUID assessmentId, boolean lock) {
		Row row = load(rights.ref().schoolId(), rights.ref().id(), assessmentId, lock);
		if (!rights.canRead(row.subjectId())) {
			throw ApiException.notFound("grading.assessment_not_found");
		}
		return row;
	}

	/** The assessment for a writer: unreadable is 404, readable but not writable 403, an archived class 409. */
	Row loadWritable(ClassRights rights, UUID assessmentId, boolean lock) {
		Row row = loadReadable(rights, assessmentId, lock);
		GradingAccess.requireWrite(rights, row.subjectId());
		GradingAccess.requireOpen(rights);
		return row;
	}

	// --- reads ---------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<AssessmentView> list(CurrentUser user, UUID schoolId, UUID classId, AssessmentStatus status, UUID subjectId,
			UUID periodId, String cursor, Integer limit) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (subjectId != null && !rights.canRead(subjectId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("select " + COLUMNS + ", " + COUNTS + " from assessments a where a.class_id = :class and a.school_id = :school");
		Map<String, Object> params = new HashMap<>();
		params.put("class", classId);
		params.put("school", schoolId);
		if (status != null) {
			sql.append(" and a.status = :status");
			params.put("status", status.name());
		}
		if (subjectId != null) {
			sql.append(" and a.subject_id = :subject");
			params.put("subject", subjectId);
		}
		if (periodId != null) {
			sql.append(" and a.academic_period_id = :period");
			params.put("period", periodId);
		}
		if (!rights.readsEverything()) {
			sql.append(" and a.subject_id in (:allowed)");
			params.put("allowed", rights.subjects());
		}
		if (cursor != null) {
			sql.append(" and a.id < :after");
			params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
		}
		sql.append(" order by a.id desc limit :n");
		params.put("n", size + 1);
		int students = classSize(classId);
		List<AssessmentView> rows = this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> view(row(rs, i), counts(rs, students))).list();
		return CursorPage.fromOverfetch(rows, size, (v) -> Cursors.encode(v.id().toString()));
	}

	@Transactional(readOnly = true)
	public AssessmentView get(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		return view(loadReadable(rights, assessmentId, false));
	}

	// --- writes ----------------------------------------------------------------------------------------

	public AssessmentView create(CurrentUser user, UUID schoolId, UUID classId, AssessmentRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		GradingAccess.requireWrite(rights, r.subjectId());
		GradingAccess.requireOpen(rights);
		if (r.assessmentType() == AssessmentType.QUIZ || r.assessmentType() == AssessmentType.ASSIGNMENT) {
			throw ApiException.badRequest("grading.type_not_supported");
		}
		if (r.subjectId() != null && !classHasSubject(classId, r.subjectId())) {
			throw ApiException.badRequest("grading.subject_invalid");
		}
		if (r.academicPeriodId() != null && !periodOfClass(schoolId, classId, r.academicPeriodId())) {
			throw ApiException.badRequest("grading.period_invalid");
		}
		if (r.gradingSchemeId() != null && !ownScheme(schoolId, r.gradingSchemeId())) {
			throw ApiException.badRequest("grading.scheme_invalid");
		}
		BigDecimal max = r.maxScore();
		if (r.rubricId() != null) {
			max = rubricMax(this.rubrics.usable(user, schoolId, r.rubricId()), max);
		}
		if (max == null) {
			throw ApiException.badRequest("grading.max_score_required");
		}
		String title = PlainText.clean(r.title());
		if (title.isEmpty()) {
			throw ApiException.badRequest("grading.text_required");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into assessments (id, school_id, class_id, subject_id, academic_period_id, assessment_type, title, grading_scheme_id,
				                         rubric_id, max_score, weight, assessed_on, created_by)
				values (:id, :school, :class, :subject, :period, :type, :title, :scheme, :rubric, :max, :weight, :on, :by)""")
			.param("id", id)
			.param("school", schoolId)
			.param("class", classId)
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.param("type", r.assessmentType().name())
			.param("title", title)
			.param("scheme", r.gradingSchemeId())
			.param("rubric", r.rubricId())
			.param("max", max)
			.param("weight", r.weight())
			.param("on", r.assessedOn())
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("grading.assessment.create", AuditOutcome.SUCCESS)
			.target("assessment", id)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("type", r.assessmentType().name()));
		return view(load(schoolId, classId, id, false));
	}

	public AssessmentView update(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId, AssessmentUpdateRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = loadWritable(rights, assessmentId, true);
		if (row.status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (row.type() == AssessmentType.QUIZ && (r.maxScore() != null || r.rubricId() != null || r.gradingSchemeId() != null)) {
			throw ApiException.conflict("grading.quiz_assessment_fixed"); // a quiz's maximum is the total of its questions
		}
		if (row.componentId() != null) {
			requireMarksOpen(assessmentId);
			if (r.academicPeriodId() != null && !r.academicPeriodId().equals(row.periodId())) {
				throw ApiException.conflict("grading.assessment_in_plan");
			}
		}
		if (row.assignmentId() != null && r.rubricId() != null) {
			throw ApiException.conflict("grading.assignment_assessment_rubric"); // its marks come in as plain scores
		}
		boolean structural = r.maxScore() != null || r.gradingSchemeId() != null || r.rubricId() != null;
		if (structural && hasResults(assessmentId)) {
			throw ApiException.conflict("grading.assessment_has_results");
		}
		String title = row.title();
		if (r.title() != null) {
			title = PlainText.clean(r.title());
			if (title.isEmpty()) {
				throw ApiException.badRequest("grading.text_required");
			}
		}
		UUID period = (r.academicPeriodId() != null) ? r.academicPeriodId() : row.periodId();
		if (r.academicPeriodId() != null && !periodOfClass(schoolId, classId, r.academicPeriodId())) {
			throw ApiException.badRequest("grading.period_invalid");
		}
		UUID scheme = (r.gradingSchemeId() != null) ? r.gradingSchemeId() : row.schemeId();
		if (r.gradingSchemeId() != null && !ownScheme(schoolId, r.gradingSchemeId())) {
			throw ApiException.badRequest("grading.scheme_invalid");
		}
		UUID rubric = (r.rubricId() != null) ? r.rubricId() : row.rubricId();
		BigDecimal max = (r.maxScore() != null) ? r.maxScore() : row.maxScore();
		if (r.rubricId() != null) {
			max = rubricMax(this.rubrics.usable(user, schoolId, r.rubricId()), r.maxScore());
		}
		else if (rubric != null && r.maxScore() != null) {
			max = rubricMax(this.rubrics.structureOf(rubric), r.maxScore());
		}
		BigDecimal weight = (r.weight() != null) ? r.weight() : row.weight();
		LocalDate on = (r.assessedOn() != null) ? r.assessedOn() : row.assessedOn();
		this.jdbc.sql("""
				update assessments set title = :title, academic_period_id = :period, grading_scheme_id = :scheme, rubric_id = :rubric,
				       max_score = :max, weight = :weight, assessed_on = :on, updated_at = now(), version = version + 1 where id = :id""")
			.param("title", title)
			.param("period", period)
			.param("scheme", scheme)
			.param("rubric", rubric)
			.param("max", max)
			.param("weight", weight)
			.param("on", on)
			.param("id", assessmentId)
			.update();
		this.audit.record(AuditEntry.of("grading.assessment.update", AuditOutcome.SUCCESS)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
		return view(load(schoolId, classId, assessmentId, false));
	}

	public void delete(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = loadWritable(rights, assessmentId, true);
		if (row.type() == AssessmentType.QUIZ) {
			throw ApiException.conflict("grading.quiz_assessment_fixed"); // deleted with its quiz (DELETE quizzes/{id})
		}
		if (row.status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (hasMarks(assessmentId)) {
			throw ApiException.conflict("grading.assessment_has_results");
		}
		if (row.componentId() != null) {
			requireMarksOpen(assessmentId);
		}
		remove(assessmentId);
		this.audit.record(AuditEntry.of("grading.assessment.delete", AuditOutcome.SUCCESS)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("classId", classId.toString()));
	}

	/**
	 * The assessment made for an assignment that counts in the gradebook (type ASSIGNMENT, refused by {@link #create}). The caller
	 * ({@link AssignmentLinkService}) has checked the rights, the class, the subject and the period.
	 */
	UUID insertForAssignment(UUID actorId, UUID schoolId, UUID classId, UUID assignmentId, UUID subjectId, UUID periodId, String title,
			BigDecimal maxScore, BigDecimal weight) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into assessments (id, school_id, class_id, subject_id, academic_period_id, assessment_type, title, assignment_id,
				                         created_from_assignment, max_score, weight, created_by)
				values (:id, :school, :class, :subject, :period, 'ASSIGNMENT', :title, :assignment, true, :max, :weight, :by)""")
			.param("id", id)
			.param("school", schoolId)
			.param("class", classId)
			.param("subject", subjectId)
			.param("period", periodId)
			.param("title", title)
			.param("assignment", assignmentId)
			.param("max", maxScore)
			.param("weight", weight)
			.param("by", actorId)
			.update();
		return id;
	}

	/** Removes an assessment that holds no mark, with its objective tags. The caller has checked that. */
	void remove(UUID assessmentId) {
		this.tagging.removeAllTags(CurriculumTargetType.ASSESSMENT, assessmentId);
		this.jdbc.sql("delete from assessments where id = :id").param("id", assessmentId).update();
	}

	/** An assessment of a plan whose marklist is submitted, approved or published cannot change (M40): reopen the marklist first. */
	void requireMarksOpen(UUID assessmentId) {
		this.plans.linkOf(assessmentId).filter(PlanQueries.Link::marksLocked).ifPresent((l) -> {
			throw ApiException.conflict("grading.marklist_locked");
		});
	}

	// --- views --------------------------------------------------------------------------------------------

	private static final String COUNTS = """
			(select count(*) from assessment_results r where r.assessment_id = a.id and r.score is not null) as marked,
			(select count(*) from assessment_results r where r.assessment_id = a.id and r.is_absent) as absent,
			(select count(*) from assessment_results r where r.assessment_id = a.id and r.is_excused) as excused""";

	private static Counts counts(java.sql.ResultSet rs, int students) throws java.sql.SQLException {
		return new Counts(students, rs.getInt("marked"), rs.getInt("absent"), rs.getInt("excused"));
	}

	int classSize(UUID classId) {
		return this.jdbc.sql("select count(*) from class_students where class_id = :class and status = 'ACTIVE'")
			.param("class", classId)
			.query(Integer.class)
			.single();
	}

	AssessmentView view(Row row) {
		int students = classSize(row.classId());
		Counts counts = this.jdbc.sql("select " + COUNTS + " from assessments a where a.id = :id")
			.param("id", row.id())
			.query((rs, i) -> counts(rs, students))
			.single();
		return view(row, counts);
	}

	static AssessmentView view(Row r, Counts counts) {
		return new AssessmentView(r.id(), r.classId(), r.subjectId(), r.periodId(), r.type(), r.title(), r.schemeId(), r.rubricId(),
				r.maxScore(), r.weight(), r.assessedOn(), r.status(), r.publishedAt(), counts, r.version(), r.componentId(), r.assignmentId());
	}

	// --- checks -----------------------------------------------------------------------------------------------

	boolean classHasSubject(UUID classId, UUID subjectId) {
		return exists("select exists (select 1 from class_subjects where class_id = :a and subject_id = :b)", classId, subjectId);
	}

	boolean periodOfClass(UUID schoolId, UUID classId, UUID periodId) {
		return this.jdbc.sql("""
				select exists (select 1 from academic_periods p join classes c on c.academic_year_id = p.academic_year_id and c.school_id = p.school_id
				  where p.id = :period and c.id = :class and p.school_id = :school)""")
			.param("period", periodId)
			.param("class", classId)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	private boolean ownScheme(UUID schoolId, UUID schemeId) {
		return exists("select exists (select 1 from grading_schemes where id = :a and school_id = :b)", schemeId, schoolId);
	}

	private boolean hasResults(UUID assessmentId) {
		return this.jdbc.sql("select exists (select 1 from assessment_results where assessment_id = :id)")
			.param("id", assessmentId)
			.query(Boolean.class)
			.single();
	}

	/** True when a result row carries a mark, an absence, an exemption or feedback. */
	boolean hasMarks(UUID assessmentId) {
		return this.jdbc.sql("""
				select exists (select 1 from assessment_results where assessment_id = :id
				  and (score is not null or is_absent or is_excused or feedback is not null))""")
			.param("id", assessmentId)
			.query(Boolean.class)
			.single();
	}

	private boolean exists(String sql, Object a, Object b) {
		return this.jdbc.sql(sql).param("a", a).param("b", b).query(Boolean.class).single();
	}

	/** The maximum score of an assessment that uses a rubric: the rubric's own; a different maximum is refused. */
	private static BigDecimal rubricMax(RubricService.Structure structure, BigDecimal requested) {
		if (structure == null) {
			throw ApiException.badRequest("grading.rubric_invalid");
		}
		BigDecimal max = structure.max();
		if (max.signum() <= 0) {
			throw ApiException.badRequest("grading.rubric_invalid");
		}
		if (requested != null && requested.compareTo(max) != 0) {
			throw ApiException.badRequest("grading.rubric_max_mismatch");
		}
		return max;
	}

}
