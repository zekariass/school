package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.QuizModels.AnswersRelease;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizModels.QuizStatus;
import com.nemaz.school.grading.application.QuizModels.ScoringPolicy;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Rows of the quiz tables as the rules need them, and the JSON of the three jsonb columns. <b>No answer key and no explanation is
 * selected here</b>: {@link QuizRow} and {@link AttemptRow} have none, and the keyed questions are read only by
 * {@link QuizKeyedQueries}. The options column holds ids and texts only, never whether an option is right.
 */
@Component
class QuizRows {

	/** What is stored in {@code quiz_questions.options}: the options and (MATCHING) the right-hand targets. */
	record Stored(List<PaperOption> options, List<PaperOption> targets) {

		static final Stored NONE = new Stored(List.of(), List.of());

	}

	/** A quiz without its questions. */
	record QuizRow(UUID id, UUID schoolId, UUID createdBy, String title, String instructions, QuizStatus status, Integer timeLimitSeconds,
			int attemptsAllowed, boolean shuffleQuestions, boolean shuffleOptions, ScoringPolicy scoringPolicy, AnswersRelease answersRelease,
			Instant opensAt, Instant closesAt, Instant closedAt, Instant answersReleasedAt, Instant publishedAt, int version) {

		/** The window is over: the closing time has passed or a teacher closed it. */
		boolean closed(Instant now) {
			return this.status == QuizStatus.PUBLISHED && (this.closedAt != null || (this.closesAt != null && !now.isBefore(this.closesAt)));
		}

		/** The instant the window ends, if it does: the earlier of the closing time and the teacher's closing. */
		Instant windowEnd() {
			if (this.closedAt == null) {
				return this.closesAt;
			}
			return (this.closesAt == null || this.closedAt.isBefore(this.closesAt)) ? this.closedAt : this.closesAt;
		}

		boolean opened(Instant now) {
			return this.status == QuizStatus.PUBLISHED && (this.opensAt == null || !now.isBefore(this.opensAt));
		}

		/** The quiz released its answers: a teacher did it, or it releases at close and has closed. Never before the window is over. */
		boolean answersReleased(Instant now) {
			if (!closed(now) || this.answersRelease == AnswersRelease.NEVER) {
				return false;
			}
			return this.answersReleasedAt != null || this.answersRelease == AnswersRelease.AT_CLOSE;
		}

	}

	/** An attempt (never its answers). */
	record AttemptRow(UUID id, UUID schoolId, UUID quizId, UUID studentId, UUID assessmentId, int attemptNumber, AttemptStatus status, UUID clientOpId,
			UUID lastOpId, int shuffleSeed, Instant startedAt, Instant deadlineAt, Instant submittedAt, boolean autoSubmitted, BigDecimal score,
			BigDecimal maxScore, int version) {

		/** The last moment an answer is accepted: the attempt's own deadline or the quiz's early closing, the earlier. */
		Instant effectiveDeadline(QuizRow quiz) {
			Instant end = quiz.closedAt();
			if (this.deadlineAt == null) {
				return end;
			}
			return (end == null || this.deadlineAt.isBefore(end)) ? this.deadlineAt : end;
		}

	}

	static final String QUIZ_COLUMNS = """
			q.id, q.school_id, q.created_by, q.title, q.instructions, q.status, q.time_limit_seconds, q.attempts_allowed, q.shuffle_questions,
			q.shuffle_options, q.scoring_policy, q.answers_release, q.opens_at, q.closes_at, q.closed_at, q.answers_released_at, q.published_at, q.version""";

	static final String ATTEMPT_COLUMNS = """
			t.id, t.school_id, t.quiz_id, t.student_id, t.assessment_id, t.attempt_number, t.status, t.client_op_id, t.last_op_id, t.shuffle_seed,
			t.started_at, t.deadline_at, t.submitted_at, t.auto_submitted, t.score, t.max_score, t.version""";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	QuizRows(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	static QuizRow quiz(ResultSet rs, int i) throws SQLException {
		return new QuizRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "created_by"), rs.getString("title"), rs.getString("instructions"),
				QuizStatus.valueOf(rs.getString("status")), Rows.integer(rs, "time_limit_seconds"), rs.getInt("attempts_allowed"), rs.getBoolean("shuffle_questions"),
				rs.getBoolean("shuffle_options"), ScoringPolicy.valueOf(rs.getString("scoring_policy")), AnswersRelease.valueOf(rs.getString("answers_release")),
				Rows.instant(rs, "opens_at"), Rows.instant(rs, "closes_at"), Rows.instant(rs, "closed_at"), Rows.instant(rs, "answers_released_at"),
				Rows.instant(rs, "published_at"), rs.getInt("version"));
	}

	static AttemptRow attempt(ResultSet rs, int i) throws SQLException {
		return new AttemptRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "quiz_id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "assessment_id"),
				rs.getInt("attempt_number"), AttemptStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "client_op_id"), Rows.uuid(rs, "last_op_id"),
				rs.getInt("shuffle_seed"), Rows.instant(rs, "started_at"), Rows.instant(rs, "deadline_at"), Rows.instant(rs, "submitted_at"),
				rs.getBoolean("auto_submitted"), rs.getBigDecimal("score"), rs.getBigDecimal("max_score"), rs.getInt("version"));
	}

	Optional<QuizRow> quiz(UUID quizId, boolean lock) {
		return this.jdbc.sql("select " + QUIZ_COLUMNS + " from quizzes q where q.id = :id" + (lock ? " for update" : ""))
			.param("id", quizId)
			.query(QuizRows::quiz)
			.optional();
	}

	/** The quiz of one school: a quiz of another school is never read and its row is never locked. */
	Optional<QuizRow> quiz(UUID schoolId, UUID quizId, boolean lock) {
		return this.jdbc.sql("select " + QUIZ_COLUMNS + " from quizzes q where q.id = :id and q.school_id = :school" + (lock ? " for update" : ""))
			.param("id", quizId)
			.param("school", schoolId)
			.query(QuizRows::quiz)
			.optional();
	}

	Optional<AttemptRow> attempt(UUID attemptId, boolean lock) {
		return this.jdbc.sql("select " + ATTEMPT_COLUMNS + " from quiz_attempts t where t.id = :id" + (lock ? " for update" : ""))
			.param("id", attemptId)
			.query(QuizRows::attempt)
			.optional();
	}

	// --- json ----------------------------------------------------------------------------------------------------------------

	String storeOptions(List<PaperOption> options, List<PaperOption> targets) {
		return this.json.writeValueAsString(new Stored(options, targets));
	}

	Stored readOptions(String text) {
		if (text == null) {
			return Stored.NONE;
		}
		Stored s = this.json.readValue(text, Stored.class);
		return new Stored((s.options() == null) ? List.of() : s.options(), (s.targets() == null) ? List.of() : s.targets());
	}

	String storeKey(QuizAnswerKey key) {
		return (key == null) ? null : this.json.writeValueAsString(key);
	}

	QuizAnswerKey readKey(String text) {
		return (text == null) ? null : this.json.readValue(text, QuizAnswerKey.class);
	}

	String storeAnswer(PaperAnswer answer) {
		return (answer == null) ? null : this.json.writeValueAsString(answer);
	}

	PaperAnswer readAnswer(String text) {
		return (text == null) ? null : this.json.readValue(text, PaperAnswer.class);
	}

	static QuestionType type(ResultSet rs) throws SQLException {
		try {
			return QuestionType.valueOf(rs.getString("question_type"));
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.notFound("quiz.not_found");
		}
	}

}
