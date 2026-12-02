package com.nemaz.school.grading.application;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.QuizKeyedQueries.AnswerRow;
import com.nemaz.school.grading.application.QuizKeyedQueries.Keyed;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizReleasedModels.ReleasedKey;
import com.nemaz.school.grading.application.QuizReleasedModels.Review;
import com.nemaz.school.grading.application.QuizReleasedModels.ReviewQuestion;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>The one place an answer key leaves the quiz engine toward a student or a guardian.</b> The review of the child's counted attempt
 * is served only when all of these hold, checked <b>before any key is read</b>: the caller is the student or a guardian with an
 * ACTIVE, unrestricted link that allows academics ({@link GradingAccess#familyStudent}); the quiz is over and released its answers
 * ({@code QuizRow.answersReleased}: never before it closed, never when it releases NEVER, a teacher's release or AT_CLOSE); the
 * assessment's marks are PUBLISHED (the points shown here are the marks, so they are not told earlier); and the child handed an
 * attempt in and it is graded. Anything else is the same 403 {@code quiz.review_unavailable}, which says nothing about which
 * condition failed. Every successful read is audited with ids only.
 */
@Service
@Transactional
public class QuizReviewService {

	private final JdbcClient jdbc;

	private final GradingAccess access;

	private final QuizKeyedQueries keyed;

	private final AuditLog audit;

	private final Clock clock;

	QuizReviewService(JdbcClient jdbc, GradingAccess access, QuizKeyedQueries keyed, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.keyed = keyed;
		this.audit = audit;
		this.clock = clock;
	}

	public Review review(CurrentUser user, UUID schoolId, UUID quizId, UUID studentId) {
		UUID child = this.access.familyStudent(user, schoolId, studentId);
		QuizRow quiz = this.jdbc.sql("select " + QuizRows.QUIZ_COLUMNS + " from quizzes q join assessments a on a.quiz_id = q.id and a.school_id = q.school_id "
				+ "where q.id = :quiz and q.school_id = :school and q.status = 'PUBLISHED' and a.status = 'PUBLISHED' "
				+ "and exists (select 1 from class_students cs where cs.class_id = a.class_id and cs.student_id = :child)")
			.param("quiz", quizId)
			.param("school", schoolId)
			.param("child", child)
			.query(QuizRows::quiz)
			.optional()
			.orElseThrow(() -> ApiException.forbidden("quiz.review_unavailable"));
		if (!quiz.answersReleased(this.clock.instant())) {
			throw ApiException.forbidden("quiz.review_unavailable");
		}
		List<AttemptRow> graded = this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz and t.student_id = :child "
				+ "and t.status = 'GRADED' order by t.attempt_number")
			.param("quiz", quizId)
			.param("child", child)
			.query(QuizRows::attempt)
			.list();
		AttemptRow counted = null;
		for (AttemptRow a : graded) {
			if (a.score() != null && (counted == null || QuizAttemptGrading.prefers(quiz.scoringPolicy(), a, counted))) {
				counted = a;
			}
		}
		if (counted == null || counted.status() != AttemptStatus.GRADED) {
			throw ApiException.forbidden("quiz.review_unavailable");
		}
		// all gates passed: only now is a key read
		Map<UUID, AnswerRow> answers = this.keyed.answers(counted.id());
		List<ReviewQuestion> questions = new ArrayList<>();
		for (Keyed q : this.keyed.questions(quizId)) {
			AnswerRow a = answers.get(q.id());
			questions.add(new ReviewQuestion(q.id(), q.type(), q.prompt(), q.stored().options(), q.stored().targets(), q.points(), (a != null) ? a.answer() : null,
					released(q.key()), (a != null) ? a.correct() : null, (a != null) ? a.pointsAwarded() : null, q.explanation(), (a != null) ? a.feedback() : null));
		}
		this.audit.record(AuditEntry.of("quiz.review.read", AuditOutcome.SUCCESS)
			.target("quiz", quizId)
			.school(schoolId)
			.metadata("attemptId", counted.id().toString())
			.metadata("byGuardian", !child.equals(user.userId())));
		return new Review(quizId, quiz.title(), counted.id(), counted.attemptNumber(), counted.submittedAt(), counted.score(), counted.maxScore(), questions);
	}

	private static ReleasedKey released(QuizAnswerKey k) {
		return (k == null) ? null : new ReleasedKey(k.optionId(), k.optionIds(), k.value(), k.acceptedAnswers(), k.caseSensitive(), k.number(), k.tolerance(), k.pairs(),
				k.order());
	}

}
