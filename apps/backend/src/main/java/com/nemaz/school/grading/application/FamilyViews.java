package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.GradingModels.AssessmentType;
import com.nemaz.school.grading.application.GradingModels.Capabilities;
import com.nemaz.school.grading.application.GradingModels.FamilyPeriodGrade;
import com.nemaz.school.grading.application.GradingModels.FamilyResult;
import com.nemaz.school.grading.application.GradingModels.FamilyRubricScore;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the student and the student's guardians read: the child's own PUBLISHED results and period grades, nothing else. One SQL
 * condition serves every read (a result is read only while it and its assessment are PUBLISHED, and only by the child or an adult
 * whose link is ACTIVE, not custody-restricted and allows academics, see {@link GradingAccess#familyStudent}); an unpublished
 * mark, a classmate's mark, an average and a rank are never returned. Marks are read on every request, so a link that was
 * restricted or revoked, or a result that was taken back, stops working on the next call.
 */
@Service
@Transactional(readOnly = true)
public class FamilyViews {

	static final int MAX_PERIOD_GRADES = 300;

	private final JdbcClient jdbc;

	private final GradingAccess access;

	FamilyViews(JdbcClient jdbc, GradingAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	/** For menus: what the caller may do with grading here. 404 unless the caller belongs to the school or guards one of its students. */
	public Capabilities capabilities(CurrentUser user, UUID schoolId) {
		boolean member = this.access.canSee(user, schoolId);
		boolean guardian = this.access.guardsAChildOf(user, schoolId);
		if (!member && !guardian) {
			throw ApiException.notFound("school.not_found");
		}
		boolean canManage = member && this.access.canManage(user, schoolId);
		return new Capabilities(this.access.enabled(schoolId), canManage, member && this.access.canReadAll(user, schoolId),
				member && this.access.teaches(user, schoolId), this.access.isActiveStudent(schoolId, user.userId()), guardian);
	}

	public CursorPage<FamilyResult> results(CurrentUser user, UUID schoolId, UUID studentId, UUID subjectId, UUID periodId, String cursor,
			Integer limit) {
		UUID child = this.access.familyStudent(user, schoolId, studentId);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("""
				select r.id, a.id as assessment_id, a.class_id, c.name as class_name, a.subject_id, s.name as subject_name, a.academic_period_id,
				       a.assessment_type, a.title, a.assessed_on, a.max_score, r.score, r.grade_label, r.is_absent, r.is_excused, r.feedback,
				       a.results_published_at
				from assessment_results r
				join assessments a on a.id = r.assessment_id and a.school_id = r.school_id
				join classes c on c.id = a.class_id
				left join subjects s on s.id = a.subject_id
				where r.student_id = :child and r.school_id = :school and r.status = 'PUBLISHED' and a.status = 'PUBLISHED'""");
		Map<String, Object> params = new HashMap<>();
		params.put("child", child);
		params.put("school", schoolId);
		if (subjectId != null) {
			sql.append(" and a.subject_id = :subject");
			params.put("subject", subjectId);
		}
		if (periodId != null) {
			sql.append(" and a.academic_period_id = :period");
			params.put("period", periodId);
		}
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("afterAt", Timestamp.from(Instant.parse(parts.get(0))));
				params.put("afterId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			sql.append(" and (a.results_published_at, r.id) < (:afterAt, :afterId)");
		}
		sql.append(" order by a.results_published_at desc, r.id desc limit :n");
		params.put("n", size + 1);
		List<UUID> resultIds = new ArrayList<>();
		List<Object[]> rows = new ArrayList<>();
		this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> {
			resultIds.add(Rows.uuid(rs, "id"));
			rows.add(new Object[] { Rows.uuid(rs, "id"), Rows.uuid(rs, "assessment_id"), Rows.uuid(rs, "class_id"), rs.getString("class_name"),
					Rows.uuid(rs, "subject_id"), rs.getString("subject_name"), Rows.uuid(rs, "academic_period_id"),
					AssessmentType.valueOf(rs.getString("assessment_type")), rs.getString("title"), Rows.date(rs, "assessed_on"),
					rs.getBigDecimal("max_score"), rs.getBigDecimal("score"), rs.getString("grade_label"), rs.getBoolean("is_absent"),
					rs.getBoolean("is_excused"), rs.getString("feedback"), Rows.instant(rs, "results_published_at") });
			return 0;
		}).list();
		Map<UUID, List<FamilyRubricScore>> rubric = rubricScores(resultIds);
		List<FamilyResult> out = new ArrayList<>();
		List<UUID> ids = new ArrayList<>();
		for (Object[] o : rows) {
			out.add(new FamilyResult((UUID) o[1], (UUID) o[2], (String) o[3], (UUID) o[4], (String) o[5], (UUID) o[6], (AssessmentType) o[7], (String) o[8],
					(java.time.LocalDate) o[9], (java.math.BigDecimal) o[10], (java.math.BigDecimal) o[11], (String) o[12], (boolean) o[13],
					(boolean) o[14], (String) o[15], (Instant) o[16], rubric.getOrDefault((UUID) o[0], List.of())));
			ids.add((UUID) o[0]);
		}
		if (out.size() <= size) {
			return new CursorPage<>(out, null);
		}
		int last = size - 1;
		FamilyResult edge = out.get(last);
		return new CursorPage<>(out.subList(0, size), Cursors.encode(edge.publishedAt().toString(), ids.get(last).toString()));
	}

	public List<FamilyPeriodGrade> periodGrades(CurrentUser user, UUID schoolId, UUID studentId, UUID periodId) {
		UUID child = this.access.familyStudent(user, schoolId, studentId);
		var query = this.jdbc.sql("""
				select pg.class_id, c.name as class_name, pg.subject_id, s.name as subject_name, pg.academic_period_id, p.name as period_name,
				       coalesce(pg.final_score, pg.computed_score) as score, pg.grade_label, pg.teacher_comment, pg.published_at
				from period_grades pg
				join classes c on c.id = pg.class_id
				join subjects s on s.id = pg.subject_id
				join academic_periods p on p.id = pg.academic_period_id
				where pg.student_id = :child and pg.school_id = :school and pg.status = 'PUBLISHED'"""
				+ ((periodId != null) ? " and pg.academic_period_id = :period" : "") + " order by p.starts_on desc, lower(s.name), pg.id limit :n")
			.param("child", child)
			.param("school", schoolId)
			.param("n", MAX_PERIOD_GRADES);
		if (periodId != null) {
			query = query.param("period", periodId);
		}
		return query.query((rs, i) -> new FamilyPeriodGrade(Rows.uuid(rs, "class_id"), rs.getString("class_name"), Rows.uuid(rs, "subject_id"),
					rs.getString("subject_name"), Rows.uuid(rs, "academic_period_id"), rs.getString("period_name"), rs.getBigDecimal("score"),
					rs.getString("grade_label"), rs.getString("teacher_comment"), Rows.instant(rs, "published_at")))
			.list();
	}

	private Map<UUID, List<FamilyRubricScore>> rubricScores(List<UUID> resultIds) {
		Map<UUID, List<FamilyRubricScore>> out = new LinkedHashMap<>();
		if (resultIds.isEmpty()) {
			return out;
		}
		this.jdbc.sql("""
				select s.result_id, c.title, l.label, s.points, s.comment
				from assessment_result_rubric_scores s join rubric_criteria c on c.id = s.criterion_id join rubric_levels l on l.id = s.level_id
				where s.result_id in (:ids) order by s.result_id, c.sort_order""")
			.param("ids", resultIds)
			.query((rs, i) -> {
				out.computeIfAbsent(Rows.uuid(rs, "result_id"), (k) -> new ArrayList<>())
					.add(new FamilyRubricScore(rs.getString("title"), rs.getString("label"), rs.getBigDecimal("points"), rs.getString("comment")));
				return 0;
			})
			.list();
		return out;
	}

}
