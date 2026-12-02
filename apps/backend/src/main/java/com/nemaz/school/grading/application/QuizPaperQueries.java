package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAttempt;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAttemptStatus;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperQuestion;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSavedAnswer;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;
import com.nemaz.school.grading.application.QuizRows.Stored;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * <b>Everything a student's request reads of the paper</b>: the questions and the student's own saved answers, and nothing else. The
 * SQL here selects the prompt, the type, the options and the points of a question, and the {@code answer} column of an answer row:
 * never the stored solution, the explanatory text, the machine's verdict, the points awarded or the teacher's feedback (those are in
 * {@link QuizKeyedQueries}). An attempt that is handed in is returned without its paper.
 */
@Component
class QuizPaperQueries {

	private record PaperRow(UUID id, QuestionType type, String prompt, Stored stored, BigDecimal points) {
	}

	private final JdbcClient jdbc;

	private final QuizRows rows;

	private final Clock clock;

	QuizPaperQueries(JdbcClient jdbc, QuizRows rows, Clock clock) {
		this.jdbc = jdbc;
		this.rows = rows;
		this.clock = clock;
	}

	/** The attempt as its student sees it: with the paper while it is in progress, without it afterwards. */
	PaperAttempt attempt(QuizRow quiz, AttemptRow attempt) {
		boolean open = attempt.status() == AttemptStatus.IN_PROGRESS;
		List<PaperQuestion> questions = open ? paper(quiz, attempt) : List.of();
		List<PaperSavedAnswer> answers = open ? saved(attempt.id()) : List.of();
		return new PaperAttempt(attempt.id(), quiz.id(), quiz.title(), quiz.instructions(), attempt.attemptNumber(),
				open ? PaperAttemptStatus.IN_PROGRESS : PaperAttemptStatus.SUBMITTED, attempt.startedAt(), attempt.effectiveDeadline(quiz),
				this.clock.instant(), attempt.submittedAt(), open ? null : attempt.autoSubmitted(), questions, answers);
	}

	/** The questions of the quiz in this attempt's order, with shuffled options where the quiz or the type asks for it. */
	List<PaperQuestion> paper(QuizRow quiz, AttemptRow attempt) {
		List<PaperRow> rows = this.jdbc.sql("""
				select id, question_type, prompt, options::text as options, points
				from quiz_questions where quiz_id = :quiz order by sort_order""")
			.param("quiz", quiz.id())
			.query((rs, i) -> new PaperRow(Rows.uuid(rs, "id"), QuizRows.type(rs), rs.getString("prompt"), this.rows.readOptions(rs.getString("options")),
					rs.getBigDecimal("points")))
			.list();
		List<PaperRow> ordered = new ArrayList<>(rows);
		if (quiz.shuffleQuestions()) {
			Collections.shuffle(ordered, new Random(attempt.shuffleSeed()));
		}
		List<PaperQuestion> out = new ArrayList<>();
		for (PaperRow r : ordered) {
			// the items of an ordering and the targets of a matching are always shuffled: their stored order may be the solution's
			boolean always = r.type() == QuestionType.ORDERING;
			List<PaperOption> options = shuffled(r.stored().options(), attempt.shuffleSeed(), r.id(), 1, always || quiz.shuffleOptions());
			List<PaperOption> targets = shuffled(r.stored().targets(), attempt.shuffleSeed(), r.id(), 2, true);
			out.add(new PaperQuestion(r.id(), r.type(), r.prompt(), r.points(), options, targets));
		}
		return out;
	}

	private static List<PaperOption> shuffled(List<PaperOption> list, int seed, UUID question, int salt, boolean shuffle) {
		if (!shuffle || list.size() < 2) {
			return list;
		}
		List<PaperOption> copy = new ArrayList<>(list);
		Collections.shuffle(copy, new Random(seed * 31L + question.hashCode() * 17L + salt));
		return List.copyOf(copy);
	}

	/** What an answer is checked against: the type and the options of each question (never the solution). */
	record Definition(QuestionType type, Stored stored) {
	}

	Map<UUID, Definition> definitions(UUID quizId) {
		Map<UUID, Definition> out = new LinkedHashMap<>();
		this.jdbc.sql("select id, question_type, options::text as options from quiz_questions where quiz_id = :quiz")
			.param("quiz", quizId)
			.query((rs, i) -> {
				out.put(Rows.uuid(rs, "id"), new Definition(QuizRows.type(rs), this.rows.readOptions(rs.getString("options"))));
				return 0;
			})
			.list();
		return out;
	}

	/** The student's own saved answers: the {@code answer} column and nothing else of the row. */
	List<PaperSavedAnswer> saved(UUID attemptId) {
		Map<UUID, PaperAnswer> byQuestion = new LinkedHashMap<>();
		this.jdbc.sql("select question_id, answer::text as answer from quiz_attempt_answers where attempt_id = :attempt and answer is not null order by question_id")
			.param("attempt", attemptId)
			.query((rs, i) -> {
				byQuestion.put(Rows.uuid(rs, "question_id"), this.rows.readAnswer(rs.getString("answer")));
				return 0;
			})
			.list();
		List<PaperSavedAnswer> out = new ArrayList<>();
		byQuestion.forEach((q, a) -> out.add(new PaperSavedAnswer(q, a)));
		return out;
	}

}
