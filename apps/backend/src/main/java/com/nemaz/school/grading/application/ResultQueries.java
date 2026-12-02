package com.nemaz.school.grading.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.GradingModels.GradeStatus;
import com.nemaz.school.grading.application.GradingModels.ResultView;
import com.nemaz.school.grading.application.GradingModels.RubricScoreView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads of results for the people who grade (never for families: those go through {@code FamilyViews} and see published rows only). */
@Component
class ResultQueries {

	private final JdbcClient jdbc;

	ResultQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The results of the assessments (of the given students when not null), with their rubric scores. Authorize before calling. */
	List<ResultView> results(Collection<UUID> assessmentIds, Collection<UUID> studentIds) {
		if (assessmentIds.isEmpty() || (studentIds != null && studentIds.isEmpty())) {
			return List.of();
		}
		var query = this.jdbc.sql("""
				select r.id, r.assessment_id, r.student_id, r.score, r.grade_label, r.is_absent, r.is_excused, r.feedback, r.status, r.graded_at, r.version
				from assessment_results r where r.assessment_id in (:assessments)""" + ((studentIds != null) ? " and r.student_id in (:students)" : "")
				+ " order by r.assessment_id, r.student_id")
			.param("assessments", assessmentIds);
		if (studentIds != null) {
			query = query.param("students", studentIds);
		}
		List<UUID> ids = new ArrayList<>();
		List<Object[]> rows = new ArrayList<>();
		query.query((rs, i) -> {
			ids.add(Rows.uuid(rs, "id"));
			rows.add(new Object[] { Rows.uuid(rs, "id"), Rows.uuid(rs, "assessment_id"), Rows.uuid(rs, "student_id"), rs.getBigDecimal("score"),
					rs.getString("grade_label"), rs.getBoolean("is_absent"), rs.getBoolean("is_excused"), rs.getString("feedback"),
					GradeStatus.valueOf(rs.getString("status")), Rows.instant(rs, "graded_at"), rs.getInt("version") });
			return 0;
		}).list();
		Map<UUID, List<RubricScoreView>> scores = rubricScores(ids);
		List<ResultView> out = new ArrayList<>();
		for (Object[] o : rows) {
			out.add(new ResultView((UUID) o[1], (UUID) o[2], (java.math.BigDecimal) o[3], (String) o[4], (boolean) o[5], (boolean) o[6], (String) o[7],
					(GradeStatus) o[8], (java.time.Instant) o[9], (int) o[10], scores.getOrDefault((UUID) o[0], List.of())));
		}
		return out;
	}

	private Map<UUID, List<RubricScoreView>> rubricScores(List<UUID> resultIds) {
		Map<UUID, List<RubricScoreView>> out = new LinkedHashMap<>();
		if (resultIds.isEmpty()) {
			return out;
		}
		this.jdbc.sql("""
				select s.result_id, s.criterion_id, c.title, s.level_id, l.label, s.points, s.comment
				from assessment_result_rubric_scores s join rubric_criteria c on c.id = s.criterion_id join rubric_levels l on l.id = s.level_id
				where s.result_id in (:ids) order by s.result_id, c.sort_order""")
			.param("ids", resultIds)
			.query((rs, i) -> {
				out.computeIfAbsent(Rows.uuid(rs, "result_id"), (k) -> new ArrayList<>())
					.add(new RubricScoreView(Rows.uuid(rs, "criterion_id"), rs.getString("title"), Rows.uuid(rs, "level_id"), rs.getString("label"),
							rs.getBigDecimal("points"), rs.getString("comment")));
				return 0;
			})
			.list();
		return out;
	}

}
