package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.GradeStatus;
import com.nemaz.school.grading.application.GradingScales.Scale;
import com.nemaz.school.grading.application.MarklistModels.FamilyPeriodResult;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultUpdateRequest;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultView;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultsSheet;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultsUnpublishRequest;
import com.nemaz.school.grading.application.MarklistModels.PromotionDecision;
import com.nemaz.school.grading.application.MarklistModels.RankVisibility;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Period results (Database_Design §4.32, M40, Spec_Review D25 and D26): one row per student and period across the subjects of a
 * class, computed from the <b>published</b> period grades (an unpublished or submitted mark never reaches a total, an average or a
 * rank), idempotently (a recomputation starts from the grades, never from deltas) and published by the class's lead teachers.
 *
 * <p>
 * <b>Rank rules</b> (the coordinator reviews these line by line; the policy is {@link RankPolicy}):
 * <ol>
 * <li>While the school's {@code grading.rank.visibility} is NONE no rank is computed or stored, and a rank left by an earlier setting
 * is never returned.</li>
 * <li>A student is ranked when they have a published grade in every subject graded in the class and period (a subject counts as graded
 * once a period line or a marklist exists for it), or, when {@code grading.rank.requires_all_subjects} is off, in at least one. Ranking
 * is by the average, competition ranking (1, 2, 2, 4), and {@code class_size} is the number of ranked students.</li>
 * <li>Staff (the class's lead and co-teachers, grading managers and readers) see ranks under STAFF and OWN, in a list sorted by
 * <b>name</b>, never by rank; a subject teacher does not read period results at all.</li>
 * <li>A student and their guardians (OWN only) read <b>their own</b> row of PUBLISHED results: their rank and class size, nothing of
 * any other child. No endpoint returns families a list of students, an average of the class or students ordered by rank. A rank is never
 * in a notification or an announcement.</li>
 * <li>The grade-level rank ({@code grading.rank.grade_enabled}, off by default) follows the same visibility and is computed over the
 * ranked students of the homeroom classes of the grade level and academic year.</li>
 * </ol>
 */
@Service
@Transactional
public class PeriodResultService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final GradingScales scales;

	private final RankPolicy ranks;

	private final SchoolPeople people;

	private final Clock clock;

	PeriodResultService(JdbcClient jdbc, AuditLog audit, GradingAccess access, AssessmentService assessments, GradingScales scales, RankPolicy ranks,
			SchoolPeople people, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.assessments = assessments;
		this.scales = scales;
		this.ranks = ranks;
		this.people = people;
		this.clock = clock;
	}

	private static final String COLUMNS = """
			id, student_id, total_score, average_score, subjects_counted, grade_label, class_rank, class_size, grade_rank, grade_size, conduct_label,
			promotion_decision, homeroom_comment, status, computed_at, published_at, version""";

	// --- staff ----------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public PeriodResultsSheet list(CurrentUser user, UUID schoolId, UUID classId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		requireClassResults(rights);
		requirePeriod(schoolId, classId, periodId);
		return sheet(rights, schoolId, classId, periodId);
	}

	public PeriodResultsSheet compute(CurrentUser user, UUID schoolId, UUID classId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		requireRunner(rights);
		GradingAccess.requireOpen(rights);
		requirePeriod(schoolId, classId, periodId);
		AdvisoryLocks.acquire(this.jdbc, "grading.period_results:" + classId + ":" + periodId);
		if (resultsPublished(classId, periodId)) {
			throw ApiException.conflict("grading.period_results_published");
		}
		int rows = recompute(schoolId, classId, periodId);
		this.audit.record(AuditEntry.of("grading.period_results.compute", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("periodId", periodId.toString())
			.metadata("students", rows));
		return sheet(rights, schoolId, classId, periodId);
	}

	/** Conduct, the homeroom comment and (last period of the year only) the promotion decision of one student. */
	public PeriodResultView update(CurrentUser user, UUID schoolId, UUID classId, UUID resultId, PeriodResultUpdateRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		requireRunner(rights);
		GradingAccess.requireOpen(rights);
		Row row = this.jdbc.sql("select id, student_id, academic_period_id, status, version from period_results where id = :id and class_id = :class and school_id = :school for update")
			.param("id", resultId)
			.param("class", classId)
			.param("school", schoolId)
			.query((rs, i) -> new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "academic_period_id"), GradeStatus.valueOf(rs.getString("status")), rs.getInt("version")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.period_result_not_found"));
		if (row.status() == GradeStatus.PUBLISHED) {
			throw ApiException.conflict("grading.period_results_published");
		}
		if (r.expectedVersion() != null && r.expectedVersion() != row.version()) {
			throw ApiException.conflict("grading.result_changed");
		}
		if (r.promotionDecision() != null && r.promotionDecision() != PromotionDecision.NONE && !yearEnd(row.periodId())) {
			throw ApiException.badRequest("grading.promotion_not_year_end");
		}
		String conduct = (r.conductLabel() == null) ? null : PlainText.clean(r.conductLabel());
		String comment = (r.homeroomComment() == null) ? null : PlainText.clean(r.homeroomComment());
		this.jdbc.sql("""
				update period_results set conduct_label = case when :setConduct then cast(:conduct as text) else conduct_label end,
				       homeroom_comment = case when :setComment then cast(:comment as text) else homeroom_comment end,
				       promotion_decision = coalesce(cast(:promotion as text), promotion_decision), updated_at = now(), version = version + 1
				where id = :id""")
			.param("setConduct", conduct != null)
			.param("conduct", (conduct == null || conduct.isEmpty()) ? null : conduct)
			.param("setComment", comment != null)
			.param("comment", (comment == null || comment.isEmpty()) ? null : comment)
			.param("promotion", (r.promotionDecision() != null) ? r.promotionDecision().name() : null)
			.param("id", resultId)
			.update();
		this.audit.record(AuditEntry.of("grading.period_results.update", AuditOutcome.SUCCESS)
			.target("period_result", resultId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("promotion", (r.promotionDecision() != null) ? r.promotionDecision().name() : null));
		return one(schoolId, resultId, this.ranks.visibility(schoolId));
	}

	/** Recomputes, then releases the results that have an average to the students and their guardians. */
	public PeriodResultsSheet publish(CurrentUser user, UUID schoolId, UUID classId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		requireRunner(rights);
		GradingAccess.requireOpen(rights);
		requirePeriod(schoolId, classId, periodId);
		AdvisoryLocks.acquire(this.jdbc, "grading.period_results:" + classId + ":" + periodId);
		recompute(schoolId, classId, periodId);
		int published = this.jdbc.sql("""
				update period_results set status = 'PUBLISHED', published_at = :at, updated_at = now(), version = version + 1
				where class_id = :class and academic_period_id = :period and status <> 'PUBLISHED' and average_score is not null""")
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("class", classId)
			.param("period", periodId)
			.update();
		if (published == 0) {
			throw ApiException.conflict("grading.nothing_to_publish");
		}
		this.audit.record(AuditEntry.of("grading.period_results.publish", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("periodId", periodId.toString())
			.metadata("students", published));
		return sheet(rights, schoolId, classId, periodId);
	}

	/** A grading manager takes published results back, with a reason code. */
	public PeriodResultsSheet unpublish(CurrentUser user, UUID schoolId, UUID classId, PeriodResultsUnpublishRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!rights.manage()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		requirePeriod(schoolId, classId, r.academicPeriodId());
		AdvisoryLocks.acquire(this.jdbc, "grading.period_results:" + classId + ":" + r.academicPeriodId());
		int back = this.jdbc.sql("""
				update period_results set status = 'DRAFT', published_at = null, updated_at = now(), version = version + 1
				where class_id = :class and academic_period_id = :period and status = 'PUBLISHED'""")
			.param("class", classId)
			.param("period", r.academicPeriodId())
			.update();
		if (back == 0) {
			throw ApiException.conflict("grading.period_results_not_published");
		}
		this.audit.record(AuditEntry.of("grading.period_results.unpublish", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("periodId", r.academicPeriodId().toString())
			.metadata("reason", r.reasonCode().name())
			.metadata("students", back));
		return sheet(rights, schoolId, classId, r.academicPeriodId());
	}

	// --- families ---------------------------------------------------------------------------------------

	/**
	 * The child's published period results (the student reads their own; a guardian names the child): never another child's row, a
	 * list of the class or an average of the class. The rank and the size of the ranked group are included only when the school's
	 * visibility is OWN and the child is ranked.
	 */
	@Transactional(readOnly = true)
	public List<FamilyPeriodResult> familyResults(CurrentUser user, UUID schoolId, UUID studentId, UUID periodId) {
		UUID child = this.access.familyStudent(user, schoolId, studentId);
		boolean showRank = this.ranks.familyMaySee(schoolId);
		var query = this.jdbc.sql("""
				select r.class_id, c.name as class_name, r.academic_period_id, p.name as period_name, r.total_score, r.average_score, r.subjects_counted,
				       r.grade_label, r.conduct_label, r.promotion_decision, r.homeroom_comment, r.class_rank, r.class_size, r.grade_rank, r.grade_size,
				       r.published_at
				from period_results r
				join classes c on c.id = r.class_id and c.school_id = r.school_id
				join academic_periods p on p.id = r.academic_period_id and p.school_id = r.school_id
				where r.student_id = :child and r.school_id = :school and r.status = 'PUBLISHED'"""
				+ ((periodId != null) ? " and r.academic_period_id = :period" : "") + " order by p.starts_on desc, r.id limit 100")
			.param("child", child)
			.param("school", schoolId);
		if (periodId != null) {
			query = query.param("period", periodId);
		}
		return query.query((rs, i) -> new FamilyPeriodResult(Rows.uuid(rs, "class_id"), rs.getString("class_name"), Rows.uuid(rs, "academic_period_id"),
				rs.getString("period_name"), rs.getBigDecimal("total_score"), rs.getBigDecimal("average_score"), intOrNull(rs, "subjects_counted"),
				rs.getString("grade_label"), rs.getString("conduct_label"), PromotionDecision.valueOf(rs.getString("promotion_decision")),
				rs.getString("homeroom_comment"), showRank ? intOrNull(rs, "class_rank") : null,
				showRank ? intOrNull(rs, "class_size") : null, showRank ? intOrNull(rs, "grade_rank") : null,
				showRank ? intOrNull(rs, "grade_size") : null, Rows.instant(rs, "published_at")))
			.list();
	}

	// --- computation -------------------------------------------------------------------------------------

	/** True when published period results exist for the class and period (marklists of the period then stay as they are). */
	boolean resultsPublished(UUID classId, UUID periodId) {
		return this.jdbc.sql("select exists (select 1 from period_results where class_id = :class and academic_period_id = :period and status = 'PUBLISHED')")
			.param("class", classId)
			.param("period", periodId)
			.query(Boolean.class)
			.single();
	}

	/** Recomputes the results of the class and period when any exist (after a marklist or an amendment); keeps statuses and the homeroom's words. */
	void recomputeIfAny(UUID schoolId, UUID classId, UUID periodId) {
		boolean any = this.jdbc.sql("select exists (select 1 from period_results where class_id = :class and academic_period_id = :period)")
			.param("class", classId)
			.param("period", periodId)
			.query(Boolean.class)
			.single();
		if (any) {
			AdvisoryLocks.acquire(this.jdbc, "grading.period_results:" + classId + ":" + periodId);
			recompute(schoolId, classId, periodId);
		}
	}

	private record Line(UUID subjectId, BigDecimal score) {
	}

	/**
	 * Writes one row per ACTIVE student of the class from the published period grades. Returns the number of students. A student who
	 * left the class keeps the row they had (it is not touched).
	 */
	int recompute(UUID schoolId, UUID classId, UUID periodId) {
		List<UUID> students = this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE' order by student_id")
			.param("class", classId)
			.query(UUID.class)
			.list();
		Map<UUID, List<Line>> lines = new HashMap<>();
		this.jdbc.sql("""
				select student_id, subject_id, coalesce(final_score, computed_score) as score from period_grades
				where class_id = :class and academic_period_id = :period and status = 'PUBLISHED' and coalesce(final_score, computed_score) is not null""")
			.param("class", classId)
			.param("period", periodId)
			.query((rs, i) -> {
				lines.computeIfAbsent(Rows.uuid(rs, "student_id"), (k) -> new ArrayList<>()).add(new Line(Rows.uuid(rs, "subject_id"), rs.getBigDecimal("score")));
				return 0;
			})
			.list();
		Set<UUID> required = new HashSet<>(this.jdbc.sql("""
				select subject_id from period_grades where class_id = :class and academic_period_id = :period
				union select subject_id from subject_marklists where class_id = :class and academic_period_id = :period""")
			.param("class", classId)
			.param("period", periodId)
			.query(UUID.class)
			.list());
		Scale scale = this.scales.schoolDefault(schoolId).orElse(null);
		int places = (scale != null) ? scale.places() : 2;
		RoundingMode mode = (scale != null) ? scale.mode() : RoundingMode.HALF_UP;
		RankVisibility visibility = this.ranks.visibility(schoolId);
		boolean needsAll = this.ranks.requiresAllSubjects(schoolId);

		Map<UUID, BigDecimal> totals = new LinkedHashMap<>();
		Map<UUID, BigDecimal> averages = new LinkedHashMap<>();
		Map<UUID, Integer> counts = new HashMap<>();
		Map<UUID, BigDecimal> rankable = new LinkedHashMap<>();
		for (UUID student : students) {
			List<Line> own = lines.getOrDefault(student, List.of());
			if (own.isEmpty()) {
				continue;
			}
			BigDecimal total = BigDecimal.ZERO;
			Set<UUID> subjects = new HashSet<>();
			for (Line l : own) {
				total = total.add(l.score());
				subjects.add(l.subjectId());
			}
			BigDecimal average = PlanMath.round(total.divide(BigDecimal.valueOf(own.size()), 6, RoundingMode.HALF_UP), places, mode);
			totals.put(student, total);
			averages.put(student, average);
			counts.put(student, own.size());
			if (needsAll ? subjects.containsAll(required) : true) {
				rankable.put(student, average);
			}
		}
		Map<UUID, Integer> classRank = (visibility == RankVisibility.NONE) ? Map.of() : PlanMath.compete(rankable);
		int size = classRank.size();
		Instant now = this.clock.instant();
		for (UUID student : students) {
			BigDecimal average = averages.get(student);
			Integer rank = classRank.get(student);
			this.jdbc.sql("""
					insert into period_results (id, school_id, student_id, class_id, academic_period_id, total_score, average_score, subjects_counted,
					                            grade_label, class_rank, class_size, computed_at, status)
					values (:id, :school, :student, :class, :period, :total, :average, :count, :label, :rank, :size, :at, 'DRAFT')
					on conflict (student_id, class_id, academic_period_id) do update
					  set total_score = excluded.total_score, average_score = excluded.average_score, subjects_counted = excluded.subjects_counted,
					      grade_label = excluded.grade_label, class_rank = excluded.class_rank, class_size = excluded.class_size,
					      computed_at = excluded.computed_at, updated_at = now(), version = period_results.version + 1""")
				.param("id", Ids.newId())
				.param("school", schoolId)
				.param("student", student)
				.param("class", classId)
				.param("period", periodId)
				.param("total", totals.get(student))
				.param("average", average)
				.param("count", counts.get(student))
				.param("label", (scale != null && average != null) ? scale.forPercent(average).map(GradingScales.Band::label).orElse(null) : null)
				.param("rank", rank)
				.param("size", (rank != null) ? size : null)
				.param("at", java.sql.Timestamp.from(now))
				.update();
		}
		rankGrade(schoolId, classId, periodId, visibility);
		return students.size();
	}

	/**
	 * The grade-level rank over the ranked students of the homeroom classes of the class's grade level and academic year (off by
	 * default, and never while the visibility is NONE). Ties share a rank (competition ranking).
	 */
	private void rankGrade(UUID schoolId, UUID classId, UUID periodId, RankVisibility visibility) {
		record Cls(UUID gradeLevel, UUID year, String type) {
		}
		Cls cls = this.jdbc.sql("select grade_level_id, academic_year_id, class_type from classes where id = :id")
			.param("id", classId)
			.query((rs, i) -> new Cls(Rows.uuid(rs, "grade_level_id"), Rows.uuid(rs, "academic_year_id"), rs.getString("class_type")))
			.single();
		boolean on = visibility != RankVisibility.NONE && this.ranks.gradeRankEnabled(schoolId) && cls.gradeLevel() != null && "HOMEROOM".equals(cls.type());
		if (!on) {
			this.jdbc.sql("update period_results set grade_rank = null, grade_size = null where class_id = :class and academic_period_id = :period and grade_rank is not null")
				.param("class", classId)
				.param("period", periodId)
				.update();
			return;
		}
		this.jdbc.sql("""
				update period_results set grade_rank = null, grade_size = null
				where academic_period_id = :period and school_id = :school and (grade_rank is not null or grade_size is not null)
				  and class_id in (select id from classes where school_id = :school and grade_level_id = :level and academic_year_id = :year and class_type = 'HOMEROOM')""")
			.param("period", periodId)
			.param("school", schoolId)
			.param("level", cls.gradeLevel())
			.param("year", cls.year())
			.update();
		this.jdbc.sql("""
				with ranked as (
				  select pr.id, rank() over (order by pr.average_score desc) as rk, count(*) over () as n
				  from period_results pr join classes c on c.id = pr.class_id and c.school_id = pr.school_id
				  where pr.school_id = :school and pr.academic_period_id = :period and c.grade_level_id = :level and c.academic_year_id = :year
				    and c.class_type = 'HOMEROOM' and pr.class_rank is not null and pr.average_score is not null)
				update period_results pr set grade_rank = cast(r.rk as int), grade_size = cast(r.n as int)
				from ranked r where pr.id = r.id""")
			.param("period", periodId)
			.param("school", schoolId)
			.param("level", cls.gradeLevel())
			.param("year", cls.year())
			.update();
	}

	// --- reading -------------------------------------------------------------------------------------------

	private record Row(UUID id, UUID periodId, GradeStatus status, int version) {
	}

	private PeriodResultsSheet sheet(ClassRights rights, UUID schoolId, UUID classId, UUID periodId) {
		RankVisibility visibility = this.ranks.visibility(schoolId);
		List<UUID> ids = this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE' limit 500")
			.param("class", classId)
			.query(UUID.class)
			.list();
		Map<UUID, PersonCard> cards = this.people.cards(ids);
		List<PeriodResultView> out = new ArrayList<>();
		this.jdbc.sql("select " + COLUMNS + " from period_results where class_id = :class and academic_period_id = :period and student_id in (:students)")
			.param("class", classId)
			.param("period", periodId)
			.param("students", ids.isEmpty() ? List.of(new UUID(0, 0)) : ids)
			.query((rs, i) -> {
				out.add(view(rs, visibility, cards));
				return 0;
			})
			.list();
		out.sort(Comparator.comparing((PeriodResultView v) -> (v.displayName() == null) ? "" : v.displayName().toLowerCase(Locale.ROOT)).thenComparing(PeriodResultView::studentId));
		return new PeriodResultsSheet(classId, periodId, visibility, yearEnd(periodId), rights.manage() || rights.allSubjects(), out);
	}

	private PeriodResultView one(UUID schoolId, UUID resultId, RankVisibility visibility) {
		return this.jdbc.sql("select " + COLUMNS + " from period_results where id = :id")
			.param("id", resultId)
			.query((rs, i) -> view(rs, visibility, this.people.cards(List.of(Rows.uuid(rs, "student_id")))))
			.single();
	}

	/** The rank fields are returned only while the visibility lets the staff see them (a rank stored under an earlier setting stays hidden). */
	private static PeriodResultView view(java.sql.ResultSet rs, RankVisibility visibility, Map<UUID, PersonCard> cards) throws java.sql.SQLException {
		boolean ranks = visibility != RankVisibility.NONE;
		UUID student = Rows.uuid(rs, "student_id");
		PersonCard card = cards.get(student);
		return new PeriodResultView(Rows.uuid(rs, "id"), student, (card != null) ? card.displayName() : null, rs.getBigDecimal("total_score"),
				rs.getBigDecimal("average_score"), intOrNull(rs, "subjects_counted"), rs.getString("grade_label"),
				ranks ? intOrNull(rs, "class_rank") : null, ranks ? intOrNull(rs, "class_size") : null,
				ranks ? intOrNull(rs, "grade_rank") : null, ranks ? intOrNull(rs, "grade_size") : null, rs.getString("conduct_label"),
				PromotionDecision.valueOf(rs.getString("promotion_decision")), rs.getString("homeroom_comment"), GradeStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "computed_at"), Rows.instant(rs, "published_at"), rs.getInt("version"));
	}

	private static Integer intOrNull(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
		int value = rs.getInt(column);
		return rs.wasNull() ? null : value;
	}

	// --- checks ---------------------------------------------------------------------------------------------

	/** Reading the results of a class (and, with them, the ranks): the lead and co-teachers and the graders with a class-wide read. A subject teacher does not. */
	private static void requireClassResults(ClassRights rights) {
		if (!rights.readsEverything()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
	}

	/** Computing, editing and publishing the results of a class: the lead and co-teachers and grading managers. */
	private static void requireRunner(ClassRights rights) {
		if (!(rights.manage() || rights.allSubjects())) {
			throw ApiException.forbidden("grading.not_allowed");
		}
	}

	private void requirePeriod(UUID schoolId, UUID classId, UUID periodId) {
		if (!this.assessments.periodOfClass(schoolId, classId, periodId)) {
			throw ApiException.badRequest("grading.period_invalid");
		}
	}

	/** The last period of an academic year: the only one that carries a promotion decision. */
	private boolean yearEnd(UUID periodId) {
		return this.jdbc.sql("""
				select p.sequence = (select max(q.sequence) from academic_periods q where q.academic_year_id = p.academic_year_id)
				from academic_periods p where p.id = :id""")
			.param("id", periodId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

}
