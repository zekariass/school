package com.nemaz.school.grading.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentResults;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.Gradebook;
import com.nemaz.school.grading.application.GradingModels.GradebookAssessment;
import com.nemaz.school.grading.application.GradingModels.GradebookStudent;
import com.nemaz.school.grading.application.GradingModels.PeriodGradeView;
import com.nemaz.school.grading.application.GradingModels.ResultView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the people who grade a class read: one assessment with its results, and the grid of a class (students by assessments, with
 * the period grades). Reads follow {@link GradingAccess}: a subject teacher sees only the assessments of their subjects, an
 * assessment they may not read is 404. The students are the class's ACTIVE students, by name; a student with no result yet has
 * none in the list. At most {@value #GRID_LIMIT} assessments are in a grid (the newest; narrow it with a subject and a period).
 */
@Service
@Transactional(readOnly = true)
public class GradebookViews {

	static final int GRID_LIMIT = 60;

	private final JdbcClient jdbc;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final ResultQueries queries;

	private final PeriodGradeService periods;

	private final SchoolPeople people;

	GradebookViews(JdbcClient jdbc, GradingAccess access, AssessmentService assessments, ResultQueries queries, PeriodGradeService periods,
			SchoolPeople people) {
		this.jdbc = jdbc;
		this.access = access;
		this.assessments = assessments;
		this.queries = queries;
		this.periods = periods;
		this.people = people;
	}

	public AssessmentResults assessmentResults(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = this.assessments.loadReadable(rights, assessmentId, false);
		boolean canWrite = rights.canWrite(row.subjectId()) && !rights.ref().archived() && row.status() != AssessmentStatus.PUBLISHED && row.status() != AssessmentStatus.OPEN;
		return new AssessmentResults(this.assessments.view(row), roster(classId), this.queries.results(List.of(assessmentId), null), canWrite);
	}

	public Gradebook gradebook(CurrentUser user, UUID schoolId, UUID classId, UUID subjectId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (subjectId != null && !rights.canRead(subjectId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
		StringBuilder sql = new StringBuilder("select " + AssessmentService.COLUMNS + " from assessments a where a.class_id = :class and a.school_id = :school");
		Map<String, Object> params = new HashMap<>();
		params.put("class", classId);
		params.put("school", schoolId);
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
		sql.append(" order by a.id desc limit :n");
		params.put("n", GRID_LIMIT);
		List<Row> rows = new ArrayList<>(this.jdbc.sql(sql.toString()).params(params).query(AssessmentService::row).list());
		rows.sort(Comparator.comparing((Row r) -> (r.assessedOn() != null) ? r.assessedOn() : java.time.LocalDate.MIN).thenComparing(Row::id));
		List<GradebookAssessment> columns = new ArrayList<>();
		for (Row r : rows) {
			boolean canWrite = rights.canWrite(r.subjectId()) && !rights.ref().archived() && r.status() != AssessmentStatus.PUBLISHED && r.status() != AssessmentStatus.OPEN;
			columns.add(new GradebookAssessment(r.id(), r.title(), r.subjectId(), r.periodId(), r.type(), r.maxScore(), r.weight(), r.assessedOn(), r.status(),
					canWrite));
		}
		List<ResultView> results = this.queries.results(rows.stream().map(Row::id).toList(), null);
		List<PeriodGradeView> lines = (subjectId != null && periodId != null) ? this.periods.lines(classId, subjectId, periodId) : List.of();
		return new Gradebook(classId, subjectId, periodId, roster(classId), columns, results, lines);
	}

	/** The ACTIVE students of the class by name (a class is small: at most 500). */
	List<GradebookStudent> roster(UUID classId) {
		List<UUID> ids = this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE' order by joined_at, id limit 500")
			.param("class", classId)
			.query((rs, i) -> Rows.uuid(rs, "student_id"))
			.list();
		Map<UUID, PersonCard> cards = this.people.cards(ids);
		List<GradebookStudent> out = new ArrayList<>();
		for (UUID id : ids) {
			PersonCard card = cards.get(id);
			out.add(new GradebookStudent(id, (card != null && card.displayName() != null) ? card.displayName() : ""));
		}
		out.sort(Comparator.comparing((GradebookStudent s) -> s.displayName().toLowerCase(java.util.Locale.ROOT)).thenComparing(GradebookStudent::studentId));
		return Collections.unmodifiableList(out);
	}

}
