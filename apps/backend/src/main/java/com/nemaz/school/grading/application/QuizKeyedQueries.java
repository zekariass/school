package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizRows.Stored;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * <b>The one place that reads an answer key and an explanation from the database.</b> Its callers are the staff views
 * ({@link QuizAuthoringService}, {@link QuizAttemptGrading}), the auto-grader ({@link QuizAttemptFinalizer}) and the released review
 * ({@link QuizReviewService}, which checks the three keys of release before it calls this). Everything a student's request runs goes
 * through {@link QuizPaperQueries}, which selects no such column. {@code QuizSecrecyArchitectureTest} reads the sources and fails
 * when any other class of the module names those columns.
 */
@Component
class QuizKeyedQueries {

	/** A question with its key. Never put one in a response of a student-facing endpoint. */
	record Keyed(UUID id, QuestionType type, String prompt, Stored stored, QuizAnswerKey key, BigDecimal points, String explanation, int sortOrder) {
	}

	/** An answer row with the machine's and the teacher's verdict. */
	record AnswerRow(UUID questionId, PaperAnswer answer, Boolean correct, BigDecimal pointsAwarded, String feedback, boolean gradedByTeacher) {
	}

	private final JdbcClient jdbc;

	private final QuizRows rows;

	QuizKeyedQueries(JdbcClient jdbc, QuizRows rows) {
		this.jdbc = jdbc;
		this.rows = rows;
	}

	List<Keyed> questions(UUID quizId) {
		return this.jdbc.sql("""
				select id, question_type, prompt, options::text as options, correct_answer::text as correct_answer, points, explanation, sort_order
				from quiz_questions where quiz_id = :quiz order by sort_order""")
			.param("quiz", quizId)
			.query((rs, i) -> new Keyed(Rows.uuid(rs, "id"), QuizRows.type(rs), rs.getString("prompt"), this.rows.readOptions(rs.getString("options")),
					this.rows.readKey(rs.getString("correct_answer")), rs.getBigDecimal("points"), rs.getString("explanation"), rs.getInt("sort_order")))
			.list();
	}

	/** The answers of an attempt with their grades (staff, grader and released review only). */
	Map<UUID, AnswerRow> answers(UUID attemptId) {
		Map<UUID, AnswerRow> out = new LinkedHashMap<>();
		this.jdbc.sql("""
				select question_id, answer::text as answer, is_correct, points_awarded, feedback, graded_by is not null as by_teacher
				from quiz_attempt_answers where attempt_id = :attempt""")
			.param("attempt", attemptId)
			.query((rs, i) -> {
				Boolean correct = (rs.getObject("is_correct") == null) ? null : rs.getBoolean("is_correct");
				out.put(Rows.uuid(rs, "question_id"), new AnswerRow(Rows.uuid(rs, "question_id"), this.rows.readAnswer(rs.getString("answer")), correct,
						rs.getBigDecimal("points_awarded"), rs.getString("feedback"), rs.getBoolean("by_teacher")));
				return 0;
			})
			.list();
		return out;
	}

}
