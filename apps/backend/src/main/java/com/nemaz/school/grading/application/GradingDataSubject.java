package com.nemaz.school.grading.application;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The grading module's data-subject hook (M21a; docs/security and the governance README).
 * <p>
 * <b>Export</b>, the person's own data only: as a student, the results and period grades <b>they could read</b> (PUBLISHED ones, with
 * the rubric levels and the teacher's feedback that came with them: never an unpublished mark, a classmate's mark, an average or a
 * rank); as a teacher, the rubrics they wrote and the assessments they created (titles, types, dates: no mark of any child).
 * <p>
 * Exam accommodations and integrity signals (M42) are the student's and go with them; question banks are the school's records and
 * keep only ids that point at the anonymized account.
 * <p>
 * <b>Erasure:</b> every result (with its rubric scores) and period grade of the person as a student is removed
 * ({@link GradingRecords}); rows of a school under a legal hold stay and the answer says so. What a teacher wrote (rubrics,
 * assessments) is the school's record and holds no personal value but ids that point at the anonymized account, so it stays; marks
 * the person entered about other children stay with those children. Idempotent.
 */
@Component
class GradingDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final GradingRecords records;

	private final RankPolicy ranks;

	private final Clock clock;

	GradingDataSubject(JdbcClient jdbc, GradingRecords records, RankPolicy ranks, Clock clock) {
		this.clock = clock;
		this.jdbc = jdbc;
		this.records = records;
		this.ranks = ranks;
	}

	@Override
	public String module() {
		return "grading";
	}

	@Override
	@Transactional(readOnly = true)
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> results = this.jdbc.sql("""
				select r.id, a.school_id, a.id as assessment_id, a.title, a.assessment_type, a.assessed_on, a.max_score, r.score, r.grade_label,
				       r.is_absent, r.is_excused, r.feedback, a.results_published_at,
				       coalesce((select jsonb_agg(jsonb_build_object('criterion', c.title, 'level', l.label, 'points', s.points, 'comment', s.comment)
				                                  order by c.sort_order)
				                 from assessment_result_rubric_scores s join rubric_criteria c on c.id = s.criterion_id
				                 join rubric_levels l on l.id = s.level_id where s.result_id = r.id), '[]'::jsonb)::text as rubric
				from assessment_results r join assessments a on a.id = r.assessment_id and a.school_id = r.school_id
				where r.student_id = :id and r.status = 'PUBLISHED' and a.status = 'PUBLISHED' order by a.results_published_at, r.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("assessmentId", rs.getObject("assessment_id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("title", rs.getString("title"));
				row.put("type", rs.getString("assessment_type"));
				put(row, "assessedOn", (rs.getDate("assessed_on") != null) ? rs.getDate("assessed_on").toLocalDate().toString() : null);
				put(row, "maxScore", (rs.getBigDecimal("max_score") != null) ? rs.getBigDecimal("max_score").toPlainString() : null);
				put(row, "score", (rs.getBigDecimal("score") != null) ? rs.getBigDecimal("score").toPlainString() : null);
				put(row, "grade", rs.getString("grade_label"));
				row.put("absent", rs.getBoolean("is_absent"));
				row.put("excused", rs.getBoolean("is_excused"));
				put(row, "feedback", rs.getString("feedback"));
				row.put("publishedAt", rs.getTimestamp("results_published_at").toInstant().toString());
				row.put("rubric", rs.getString("rubric"));
				return row;
			})
			.list();
		List<Map<String, Object>> periods = this.jdbc.sql("""
				select pg.school_id, pg.class_id, pg.subject_id, pg.academic_period_id, coalesce(pg.final_score, pg.computed_score) as score,
				       pg.grade_label, pg.teacher_comment, pg.published_at
				from period_grades pg where pg.student_id = :id and pg.status = 'PUBLISHED' order by pg.published_at, pg.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("classId", rs.getObject("class_id").toString());
				row.put("subjectId", rs.getObject("subject_id").toString());
				row.put("periodId", rs.getObject("academic_period_id").toString());
				put(row, "score", (rs.getBigDecimal("score") != null) ? rs.getBigDecimal("score").toPlainString() : null);
				put(row, "grade", rs.getString("grade_label"));
				put(row, "teacherComment", rs.getString("teacher_comment"));
				row.put("publishedAt", rs.getTimestamp("published_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> rubrics = this.jdbc.sql("""
				select r.id, r.school_id, r.title, r.description, r.visibility,
				       coalesce((select jsonb_agg(jsonb_build_object('title', c.title, 'weight', c.weight,
				                   'levels', (select coalesce(jsonb_agg(jsonb_build_object('label', l.label, 'points', l.points) order by l.sort_order), '[]'::jsonb)
				                              from rubric_levels l where l.criterion_id = c.id)) order by c.sort_order)
				                 from rubric_criteria c where c.rubric_id = r.id), '[]'::jsonb)::text as criteria
				from assessment_rubrics r where r.owner_id = :id order by r.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("title", rs.getString("title"));
				put(row, "description", rs.getString("description"));
				row.put("visibility", rs.getString("visibility"));
				row.put("criteria", rs.getString("criteria"));
				return row;
			})
			.list();
		List<Map<String, Object>> created = this.jdbc.sql("""
				select id, school_id, class_id, title, assessment_type, assessed_on, status from assessments where created_by = :id order by id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("classId", rs.getObject("class_id").toString());
				row.put("title", rs.getString("title"));
				row.put("type", rs.getString("assessment_type"));
				put(row, "assessedOn", (rs.getDate("assessed_on") != null) ? rs.getDate("assessed_on").toLocalDate().toString() : null);
				row.put("status", rs.getString("status"));
				return row;
			})
			.list();
		// t1 marklists (M40): the published period results (a rank only where the school lets the student see their own), and the
		// changes made to the person's published results (values, labels, reason code and date; never the note or who decided)
		List<Map<String, Object>> periodResults = this.jdbc.sql("""
				select r.school_id, r.class_id, r.academic_period_id, r.total_score, r.average_score, r.subjects_counted, r.grade_label, r.class_rank,
				       r.class_size, r.grade_rank, r.grade_size, r.conduct_label, r.promotion_decision, r.homeroom_comment, r.published_at
				from period_results r where r.student_id = :id and r.status = 'PUBLISHED' order by r.published_at, r.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				UUID school = (UUID) rs.getObject("school_id");
				boolean rank = this.ranks.familyMaySee(school);
				row.put("schoolId", school.toString());
				row.put("classId", rs.getObject("class_id").toString());
				row.put("periodId", rs.getObject("academic_period_id").toString());
				put(row, "totalScore", (rs.getBigDecimal("total_score") != null) ? rs.getBigDecimal("total_score").toPlainString() : null);
				put(row, "averageScore", (rs.getBigDecimal("average_score") != null) ? rs.getBigDecimal("average_score").toPlainString() : null);
				put(row, "grade", rs.getString("grade_label"));
				put(row, "conduct", rs.getString("conduct_label"));
				row.put("promotion", rs.getString("promotion_decision"));
				put(row, "homeroomComment", rs.getString("homeroom_comment"));
				if (rank) {
					put(row, "classRank", (rs.getObject("class_rank") != null) ? rs.getInt("class_rank") : null);
					put(row, "classSize", (rs.getObject("class_size") != null) ? rs.getInt("class_size") : null);
					put(row, "gradeRank", (rs.getObject("grade_rank") != null) ? rs.getInt("grade_rank") : null);
					put(row, "gradeSize", (rs.getObject("grade_size") != null) ? rs.getInt("grade_size") : null);
				}
				row.put("publishedAt", rs.getTimestamp("published_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> amendments = this.jdbc.sql("""
				select school_id, target_type, assessment_id, old_score, new_score, old_label, new_label, reason_code, amended_at
				from result_amendments where student_id = :id order by amended_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("target", rs.getString("target_type"));
				put(row, "assessmentId", (rs.getObject("assessment_id") != null) ? rs.getObject("assessment_id").toString() : null);
				put(row, "oldScore", (rs.getBigDecimal("old_score") != null) ? rs.getBigDecimal("old_score").toPlainString() : null);
				put(row, "newScore", (rs.getBigDecimal("new_score") != null) ? rs.getBigDecimal("new_score").toPlainString() : null);
				put(row, "oldGrade", rs.getString("old_label"));
				put(row, "newGrade", rs.getString("new_label"));
				row.put("reason", rs.getString("reason_code"));
				row.put("amendedAt", rs.getTimestamp("amended_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> attempts = this.jdbc.sql("""
				select t.id, t.school_id, t.quiz_id, q.title, t.attempt_number, t.started_at, t.submitted_at, t.auto_submitted,
				       case when a.status = 'PUBLISHED' then t.score end as score, case when a.status = 'PUBLISHED' then t.max_score end as max_score,
				       coalesce((select jsonb_agg(jsonb_strip_nulls(jsonb_build_object('question',
				                   case when t.exam_sitting_id is null
				                     or (a.status = 'PUBLISHED' and (q.closed_at is not null or q.closes_at <= :now)) then qq.prompt end, 'answer', ans.answer)) order by qq.sort_order)
				                 from quiz_attempt_answers ans join quiz_questions qq on qq.id = ans.question_id
				                 where ans.attempt_id = t.id and ans.answer is not null), '[]'::jsonb)::text as answers
				from quiz_attempts t join quizzes q on q.id = t.quiz_id left join assessments a on a.id = t.assessment_id and a.school_id = t.school_id
				where t.student_id = :id and t.status <> 'IN_PROGRESS' order by t.started_at, t.id""")
			.param("id", id)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("quizId", rs.getObject("quiz_id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("title", rs.getString("title"));
				row.put("attempt", rs.getInt("attempt_number"));
				row.put("startedAt", rs.getTimestamp("started_at").toInstant().toString());
				row.put("submittedAt", rs.getTimestamp("submitted_at").toInstant().toString());
				row.put("autoSubmitted", rs.getBoolean("auto_submitted"));
				put(row, "score", (rs.getBigDecimal("score") != null) ? rs.getBigDecimal("score").toPlainString() : null);
				put(row, "maxScore", (rs.getBigDecimal("max_score") != null) ? rs.getBigDecimal("max_score").toPlainString() : null);
				row.put("yourAnswers", rs.getString("answers"));
				return row;
			})
			.list();
		// t1 exams (M42): the extra time given to the person, the integrity signals of their own attempts, and (for staff) which banks they
		// own and which questions they wrote: ids and dates, never the school's question text or a solution
		List<Map<String, Object>> accommodations = maps("""
				select school_id as "schoolId", exam_sitting_id as "sittingId", extra_time_pct as "extraTimePct", reason_code as "reason", created_at as "grantedAt"
				from exam_accommodations where student_id = :id order by created_at, id""", id);
		List<Map<String, Object>> signals = maps("""
				select e.school_id as "schoolId", e.attempt_id as "attemptId", e.event_type as "type", e.occurred_at as "occurredAt"
				from quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id where t.student_id = :id order by e.id""", id);
		List<Map<String, Object>> banks = maps("""
				select id as "bankId", school_id as "schoolId", name, visibility, status, created_at as "createdAt"
				from question_banks where owner_id = :id order by id""", id);
		List<Map<String, Object>> bankQuestions = maps("""
				select id as "questionId", school_id as "schoolId", bank_id as "bankId", question_type as "type", status, created_at as "createdAt"
				from bank_questions where created_by = :id order by id""", id);
		if (results.isEmpty() && periods.isEmpty() && rubrics.isEmpty() && created.isEmpty() && periodResults.isEmpty() && amendments.isEmpty()
				&& attempts.isEmpty() && accommodations.isEmpty() && signals.isEmpty() && banks.isEmpty() && bankQuestions.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("publishedResults", results);
		data.put("publishedPeriodGrades", periods);
		data.put("rubricsWritten", rubrics);
		data.put("assessmentsCreated", created);
		data.put("quizAttempts", attempts);
		data.put("publishedPeriodResults", periodResults);
		data.put("amendmentsToPublishedResults", amendments);
		data.put("examAccommodations", accommodations);
		data.put("examSignals", signals);
		data.put("questionBanksOwned", banks);
		data.put("bankQuestionsWritten", bankQuestions);
		return new ExportSection(module(), data);
	}

	@Override
	@Transactional
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		Set<UUID> held = context.heldSchools();
		boolean amendments = this.records.hasAmendments(id, null, Set.of());
		boolean any = this.records.has(id, null, Set.of()) || amendments;
		if (!held.isEmpty() && heldRowsExist(id, held)) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (amendments) {
			// t1 marklists (M40): the append-only ledger of amendments to published results stays until the school's retention period ends
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		this.records.erase(id, null, held);
		return ErasureResult.of(any, kept);
	}

	/** The rows of a query about the person as text values, empty columns left out. */
	private List<Map<String, Object>> maps(String sql, UUID id) {
		return this.jdbc.sql(sql).param("id", id).query((rs, i) -> {
			Map<String, Object> row = new LinkedHashMap<>();
			var meta = rs.getMetaData();
			for (int column = 1; column <= meta.getColumnCount(); column++) {
				Object value = rs.getObject(column);
				if (value != null) {
					put(row, meta.getColumnLabel(column), (value instanceof java.sql.Timestamp at) ? at.toInstant().toString() : value.toString());
				}
			}
			return row;
		}).list();
	}

	private boolean heldRowsExist(UUID id, Set<UUID> held) {
		List<UUID> schools = new ArrayList<>(held);
		return this.jdbc.sql("""
				select exists (select 1 from assessment_results where student_id = :id and school_id = any(:held))
				    or exists (select 1 from period_grades where student_id = :id and school_id = any(:held))
				    or exists (select 1 from period_results where student_id = :id and school_id = any(:held))
				    or exists (select 1 from quiz_attempts where student_id = :id and school_id = any(:held))
				    or exists (select 1 from exam_accommodations where student_id = :id and school_id = any(:held))""")
			.param("id", id)
			.param("held", schools.toArray(UUID[]::new))
			.query(Boolean.class)
			.single();
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

}
