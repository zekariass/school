package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswerEntry;
import com.nemaz.school.grading.application.QuizPaperQueries.Definition;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes the answers a student saved, for the quiz door and the exam door alike: each entry replaces that question's saved answer
 * and carries the server's time. Idempotent per attempt and question. It checks an answer against the question's type and options
 * only; whether it is right is never asked here. The caller holds the attempt's row lock and has already decided that the attempt
 * still takes answers.
 */
@Component
class QuizAnswerWriter {

	private final JdbcClient jdbc;

	private final QuizRows rows;

	private final QuizPaperQueries paper;

	QuizAnswerWriter(JdbcClient jdbc, QuizRows rows, QuizPaperQueries paper) {
		this.jdbc = jdbc;
		this.rows = rows;
		this.paper = paper;
	}

	/** All entries are checked before the first is written; returns how many were written. */
	int write(UUID quizId, UUID attemptId, UUID schoolId, List<PaperAnswerEntry> entries, Instant now) {
		Map<UUID, Definition> definitions = this.paper.definitions(quizId);
		Map<UUID, PaperAnswer> cleaned = new HashMap<>();
		for (PaperAnswerEntry e : entries) {
			Definition d = definitions.get(e.questionId());
			if (d == null || cleaned.containsKey(e.questionId())) {
				throw ApiException.badRequest("quiz.question_invalid");
			}
			cleaned.put(e.questionId(), QuizGrader.cleanAnswer(d.type(), d.stored().options(), d.stored().targets(), e.answer()));
		}
		for (Map.Entry<UUID, PaperAnswer> e : cleaned.entrySet()) {
			this.jdbc.sql("""
					insert into quiz_attempt_answers (attempt_id, question_id, school_id, answer, answered_at)
					values (:attempt, :question, :school, cast(:answer as jsonb), :at)
					on conflict (attempt_id, question_id) do update set answer = excluded.answer, answered_at = excluded.answered_at""")
				.param("attempt", attemptId)
				.param("question", e.getKey())
				.param("school", schoolId)
				.param("answer", this.rows.storeAnswer(e.getValue()))
				.param("at", Timestamp.from(now))
				.update();
		}
		return cleaned.size();
	}

}
