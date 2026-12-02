package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.grading.application.QuizKeyedQueries.AnswerRow;
import com.nemaz.school.grading.application.QuizKeyedQueries.Keyed;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizGrader.Grade;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Ends an attempt: stamps the submission time, grades every answer the machine can grade and leaves the rest (an essay with text) for
 * a teacher. The one place that moves an attempt from IN_PROGRESS, whoever asked: the student's submit, the first request that
 * finds the time over, the closing of the quiz and the sweep job. The caller holds the attempt's row lock and passes the attempt it
 * read under it. Nothing a student wrote and no key leaves this class except into the quiz tables; the audit entry carries ids and
 * counts.
 */
@Component
class QuizAttemptFinalizer {

	private final JdbcClient jdbc;

	private final QuizRows rows;

	private final QuizKeyedQueries keyed;

	private final AuditLog audit;

	private final Clock clock;

	QuizAttemptFinalizer(JdbcClient jdbc, QuizRows rows, QuizKeyedQueries keyed, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.rows = rows;
		this.keyed = keyed;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Hands the attempt in at {@code submittedAt} and grades it. {@code auto} marks a submission the server made because time ran
	 * out (the audit actor is then the system).
	 */
	AttemptRow finish(AttemptRow attempt, QuizRow quiz, Instant submittedAt, boolean auto) {
		List<Keyed> questions = this.keyed.questions(quiz.id());
		Map<UUID, AnswerRow> existing = this.keyed.answers(attempt.id());
		BigDecimal max = BigDecimal.ZERO;
		BigDecimal total = BigDecimal.ZERO;
		int pending = 0;
		for (Keyed q : questions) {
			AnswerRow row = existing.get(q.id());
			Grade grade = QuizGrader.grade(q.type(), q.points(), q.key(), (row != null) ? row.answer() : null);
			max = max.add(q.points());
			if (grade.pending()) {
				pending++;
			}
			else {
				total = total.add(grade.points());
			}
			this.jdbc.sql("""
					insert into quiz_attempt_answers (attempt_id, question_id, school_id, answer, is_correct, points_awarded)
					values (:attempt, :question, :school, null, :correct, :points)
					on conflict (attempt_id, question_id) do update set is_correct = excluded.is_correct, points_awarded = excluded.points_awarded""")
				.param("attempt", attempt.id())
				.param("question", q.id())
				.param("school", attempt.schoolId())
				.param("correct", grade.correct())
				.param("points", grade.points())
				.update();
		}
		boolean graded = pending == 0;
		Timestamp stamp = Timestamp.from(submittedAt);
		this.jdbc.sql("""
				update quiz_attempts set status = :status, submitted_at = :at, auto_submitted = :auto, score = :score, max_score = :max,
				       graded_at = :gradedAt, updated_at = now(), version = version + 1
				where id = :id""")
			.param("status", graded ? AttemptStatus.GRADED.name() : AttemptStatus.SUBMITTED.name())
			.param("at", stamp)
			.param("auto", auto)
			.param("score", graded ? total : null)
			.param("max", max)
			.param("gradedAt", graded ? Timestamp.from(this.clock.instant()) : null)
			.param("id", attempt.id())
			.update();
		AuditEntry entry = AuditEntry.of("quiz.attempt.submit", AuditOutcome.SUCCESS)
			.target("quiz_attempt", attempt.id())
			.school(attempt.schoolId())
			.metadata("quizId", quiz.id().toString())
			.metadata("auto", auto)
			.metadata("pendingGrading", pending);
		this.audit.record(auto ? entry.actor(null) : entry);
		return this.rows.attempt(attempt.id(), false).orElseThrow();
	}

	/**
	 * Hands in the attempts of the quiz whose deadline passed more than {@code grace} ago (the grace is what the student's own save and
	 * submit get for the network; closing the quiz by hand passes zero). Each ends at its deadline, with what was saved. Returns how many.
	 */
	int finishExpired(QuizRow quiz, Duration grace) {
		Instant now = this.clock.instant();
		List<AttemptRow> open = this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz and t.status = 'IN_PROGRESS' for update")
			.param("quiz", quiz.id())
			.query(QuizRows::attempt)
			.list();
		int done = 0;
		for (AttemptRow a : open) {
			Instant deadline = a.effectiveDeadline(quiz);
			if (deadline != null && !now.isBefore(deadline.plus(grace))) {
				finish(a, quiz, deadline.isBefore(a.startedAt()) ? a.startedAt() : deadline, true);
				done++;
			}
		}
		return done;
	}

	/** Recomputes the status and score of an attempt from its answers' points (after a teacher graded). */
	AttemptRow settle(AttemptRow attempt, UUID gradedBy) {
		BigDecimal total = this.jdbc.sql("select coalesce(sum(points_awarded), 0) from quiz_attempt_answers where attempt_id = :id")
			.param("id", attempt.id())
			.query(BigDecimal.class)
			.single();
		int pending = this.jdbc.sql("select count(*) from quiz_attempt_answers where attempt_id = :id and points_awarded is null")
			.param("id", attempt.id())
			.query(Integer.class)
			.single();
		boolean graded = pending == 0;
		this.jdbc.sql("""
				update quiz_attempts set status = :status, score = :score, graded_by = :by, graded_at = :at, updated_at = now(), version = version + 1
				where id = :id""")
			.param("status", graded ? AttemptStatus.GRADED.name() : AttemptStatus.SUBMITTED.name())
			.param("score", graded ? total : null)
			.param("by", gradedBy)
			.param("at", Timestamp.from(this.clock.instant()))
			.param("id", attempt.id())
			.update();
		return this.rows.attempt(attempt.id(), false).orElseThrow();
	}

}
