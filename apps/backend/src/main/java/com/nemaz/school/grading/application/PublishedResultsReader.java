package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.PublishedResults;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The {@link PublishedResults} port (M41). Every query filters on {@code status = 'PUBLISHED'}. The standing repeats the rule of
 * {@code PeriodResultService.recompute} over the published rows, so that a school whose rank visibility is NONE (which stores no
 * rank) still has the rank a document must print (D50); a rank that is stored (the published one) is used as it is.
 */
@Component
@Transactional(readOnly = true)
class PublishedResultsReader implements PublishedResults {

	private final JdbcClient jdbc;

	private final RankPolicy ranks;

	PublishedResultsReader(JdbcClient jdbc, RankPolicy ranks) {
		this.jdbc = jdbc;
		this.ranks = ranks;
	}

	@Override
	public List<StudentPeriod> studentPeriods(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("""
				select r.class_id, c.class_type = 'HOMEROOM' as homeroom, p.academic_year_id, r.academic_period_id, p.sequence, r.total_score,
				       r.average_score, r.conduct_label, r.promotion_decision, r.homeroom_comment, r.published_at
				from period_results r
				join classes c on c.id = r.class_id and c.school_id = r.school_id
				join academic_periods p on p.id = r.academic_period_id and p.school_id = r.school_id
				where r.school_id = :school and r.student_id = :student and r.status = 'PUBLISHED'
				order by p.starts_on, p.sequence, r.published_at, r.id""")
			.param("school", schoolId)
			.param("student", studentId)
			.query((rs, i) -> new StudentPeriod(Rows.uuid(rs, "class_id"), rs.getBoolean("homeroom"), Rows.uuid(rs, "academic_year_id"),
					Rows.uuid(rs, "academic_period_id"), rs.getInt("sequence"), rs.getBigDecimal("total_score"), rs.getBigDecimal("average_score"),
					rs.getString("conduct_label"), rs.getString("promotion_decision"), rs.getString("homeroom_comment"),
					Rows.instant(rs, "published_at")))
			.list();
	}

	@Override
	public List<SubjectResult> subjectResults(UUID schoolId, UUID studentId, Collection<UUID> academicPeriodIds) {
		if (academicPeriodIds.isEmpty()) {
			return List.of();
		}
		return this.jdbc.sql("""
				select g.class_id, g.academic_period_id, g.subject_id, s.name, s.code, coalesce(g.final_score, g.computed_score) as score,
				       g.teacher_comment
				from period_grades g
				join subjects s on s.id = g.subject_id and s.school_id = g.school_id
				where g.school_id = :school and g.student_id = :student and g.academic_period_id in (:periods) and g.status = 'PUBLISHED'
				order by lower(coalesce(s.code, s.name)), lower(s.name), g.subject_id, g.class_id""")
			.param("school", schoolId)
			.param("student", studentId)
			.param("periods", academicPeriodIds)
			.query((rs, i) -> new SubjectResult(Rows.uuid(rs, "class_id"), Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "subject_id"),
					rs.getString("name"), rs.getString("code"), rs.getBigDecimal("score"), rs.getString("teacher_comment")))
			.list();
	}

	@Override
	public List<UUID> studentsWithResults(UUID schoolId, UUID classId, UUID academicPeriodId) {
		return this.jdbc.sql("""
				select student_id from period_results where school_id = :school and class_id = :class and academic_period_id = :period
				  and status = 'PUBLISHED' order by student_id""")
			.param("school", schoolId)
			.param("class", classId)
			.param("period", academicPeriodId)
			.query(UUID.class)
			.list();
	}

	@Override
	public Optional<Standing> periodStanding(UUID schoolId, UUID classId, UUID academicPeriodId, UUID studentId) {
		record Stored(Integer rank, Integer size) {
		}
		Stored stored = this.jdbc.sql("""
				select class_rank, class_size from period_results where school_id = :school and class_id = :class
				  and academic_period_id = :period and student_id = :student and status = 'PUBLISHED'""")
			.param("school", schoolId)
			.param("class", classId)
			.param("period", academicPeriodId)
			.param("student", studentId)
			.query((rs, i) -> new Stored((Integer) rs.getObject("class_rank"), (Integer) rs.getObject("class_size")))
			.optional()
			.orElse(null);
		if (stored == null) {
			return Optional.empty();
		}
		if (stored.rank() != null) {
			return Optional.of(new Standing(stored.rank(), stored.size()));
		}
		// nothing stored: either the school computes no ranks (NONE) or this student does not qualify; the rule below tells them apart
		return standingOf(rankable(schoolId, classId, academicPeriodId), studentId);
	}

	@Override
	public Optional<Standing> combinedStanding(UUID schoolId, UUID classId, List<UUID> academicPeriodIds, UUID studentId) {
		if (academicPeriodIds.isEmpty()) {
			return Optional.empty();
		}
		Map<UUID, BigDecimal> sums = new LinkedHashMap<>();
		Map<UUID, Integer> counts = new HashMap<>();
		for (UUID period : academicPeriodIds) {
			rankable(schoolId, classId, period).forEach((student, average) -> {
				sums.merge(student, average, BigDecimal::add);
				counts.merge(student, 1, Integer::sum);
			});
		}
		Map<UUID, BigDecimal> means = new LinkedHashMap<>();
		sums.forEach((student, sum) -> {
			if (counts.get(student) == academicPeriodIds.size()) {
				means.put(student, sum.divide(BigDecimal.valueOf(academicPeriodIds.size()), 6, RoundingMode.HALF_UP));
			}
		});
		return standingOf(means, studentId);
	}

	@Override
	public boolean familiesSeeRank(UUID schoolId) {
		return this.ranks.familyMaySee(schoolId);
	}

	/** The published averages of the students who qualify for a rank in the class and period. */
	private Map<UUID, BigDecimal> rankable(UUID schoolId, UUID classId, UUID periodId) {
		Set<UUID> required = new HashSet<>(this.jdbc.sql("""
				select subject_id from period_grades where school_id = :school and class_id = :class and academic_period_id = :period
				union select subject_id from subject_marklists where school_id = :school and class_id = :class and academic_period_id = :period""")
			.param("school", schoolId)
			.param("class", classId)
			.param("period", periodId)
			.query(UUID.class)
			.list());
		Map<UUID, Set<UUID>> graded = new HashMap<>();
		this.jdbc.sql("""
				select student_id, subject_id from period_grades where school_id = :school and class_id = :class and academic_period_id = :period
				  and status = 'PUBLISHED' and coalesce(final_score, computed_score) is not null""")
			.param("school", schoolId)
			.param("class", classId)
			.param("period", periodId)
			.query((rs, i) -> graded.computeIfAbsent(Rows.uuid(rs, "student_id"), (k) -> new HashSet<>()).add(Rows.uuid(rs, "subject_id")))
			.list();
		boolean needsAll = this.ranks.requiresAllSubjects(schoolId);
		Map<UUID, BigDecimal> averages = new LinkedHashMap<>();
		this.jdbc.sql("""
				select student_id, average_score from period_results where school_id = :school and class_id = :class
				  and academic_period_id = :period and status = 'PUBLISHED' and average_score is not null order by student_id""")
			.param("school", schoolId)
			.param("class", classId)
			.param("period", periodId)
			.query((rs, i) -> {
				UUID student = Rows.uuid(rs, "student_id");
				Set<UUID> own = graded.getOrDefault(student, Set.of());
				if (!own.isEmpty() && (!needsAll || own.containsAll(required))) {
					averages.put(student, rs.getBigDecimal("average_score"));
				}
				return student;
			})
			.list();
		return averages;
	}

	private static Optional<Standing> standingOf(Map<UUID, BigDecimal> averages, UUID studentId) {
		Integer rank = PlanMath.compete(averages).get(studentId);
		return (rank == null) ? Optional.empty() : Optional.of(new Standing(rank, averages.size()));
	}

}
