package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.ResultEntry;
import com.nemaz.school.grading.application.GradingModels.ResultsRequest;
import com.nemaz.school.grading.application.GradingModels.ResultsWritten;
import com.nemaz.school.grading.application.QuizKeyedQueries.AnswerRow;
import com.nemaz.school.grading.application.QuizKeyedQueries.Keyed;
import com.nemaz.school.grading.application.QuizLocator.Located;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizModels.QuizAttemptAnswerDetail;
import com.nemaz.school.grading.application.QuizModels.QuizAttemptDetail;
import com.nemaz.school.grading.application.QuizModels.QuizAttemptSummary;
import com.nemaz.school.grading.application.QuizModels.QuizGradeEntry;
import com.nemaz.school.grading.application.QuizModels.QuizGradeRequest;
import com.nemaz.school.grading.application.QuizModels.QuizTransferResult;
import com.nemaz.school.grading.application.QuizModels.ScoringPolicy;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the people who grade the class do with the attempts of a quiz: read them, give points by hand (an essay always, any other
 * answer to correct the machine) and carry the counted scores into the gradebook. The subject limits are the gradebook's
 * ({@link QuizLocator}). <b>The scores reach the assessment's results only here and only through {@link ResultService#write}</b>, the
 * same path as a mark typed into the grid (versions, bands, the lock on the assessment); they are published to families by the
 * assessment's own publication, never by this class. Answers, points and feedback are never in audit entries or logs.
 */
@Service
@Transactional
public class QuizAttemptGrading {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final QuizLocator locator;

	private final QuizRows rows;

	private final QuizKeyedQueries keyed;

	private final QuizAttemptFinalizer finalizer;

	private final QuizAuthoringService authoring;

	private final ResultService results;

	private final SchoolPeople people;

	private final Clock clock;

	QuizAttemptGrading(JdbcClient jdbc, AuditLog audit, QuizLocator locator, QuizRows rows, QuizKeyedQueries keyed, QuizAttemptFinalizer finalizer,
			QuizAuthoringService authoring, ResultService results, SchoolPeople people, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.locator = locator;
		this.rows = rows;
		this.keyed = keyed;
		this.finalizer = finalizer;
		this.authoring = authoring;
		this.results = results;
		this.people = people;
		this.clock = clock;
	}

	// --- reading ---------------------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<QuizAttemptSummary> list(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.read(user, schoolId, classId, quizId, false);
		List<AttemptRow> attempts = this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz order by t.started_at, t.id limit 2000")
			.param("quiz", l.quiz().id())
			.query(QuizRows::attempt)
			.list();
		Map<UUID, Integer> pending = new HashMap<>();
		this.jdbc.sql("""
				select a.attempt_id, count(*) as n from quiz_attempt_answers a join quiz_attempts t on t.id = a.attempt_id
				where t.quiz_id = :quiz and a.points_awarded is null group by a.attempt_id""")
			.param("quiz", quizId)
			.query((rs, i) -> {
				pending.put(Rows.uuid(rs, "attempt_id"), rs.getInt("n"));
				return 0;
			})
			.list();
		Map<UUID, PersonCard> cards = this.people.cards(attempts.stream().map(AttemptRow::studentId).distinct().toList());
		List<QuizAttemptSummary> out = new ArrayList<>();
		for (AttemptRow a : attempts) {
			out.add(summary(a, cards.get(a.studentId()), pending.getOrDefault(a.id(), 0)));
		}
		out.sort(Comparator.comparing((QuizAttemptSummary s) -> (s.studentName() == null) ? "" : s.studentName().toLowerCase(java.util.Locale.ROOT))
			.thenComparing(QuizAttemptSummary::attemptNumber));
		return out;
	}

	@Transactional(readOnly = true)
	public QuizAttemptDetail get(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID attemptId) {
		Located l = this.locator.read(user, schoolId, classId, quizId, false);
		AttemptRow attempt = attemptOf(quizId, attemptId, false);
		return detail(l.quiz(), attempt);
	}

	// --- grading ---------------------------------------------------------------------------------------------------------------

	public QuizAttemptDetail grade(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID attemptId, QuizGradeRequest request) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		if (l.assessment().status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		AttemptRow attempt = attemptOf(quizId, attemptId, true);
		if (attempt.status() == AttemptStatus.IN_PROGRESS) {
			throw ApiException.conflict("quiz.attempt_in_progress");
		}
		if (attempt.version() != request.expectedVersion()) {
			throw ApiException.conflict("quiz.attempt_changed");
		}
		Map<UUID, Keyed> questions = new HashMap<>();
		this.keyed.questions(quizId).forEach((q) -> questions.put(q.id(), q));
		Timestamp now = Timestamp.from(this.clock.instant());
		Map<UUID, Boolean> seen = new HashMap<>();
		for (QuizGradeEntry e : request.grades()) {
			Keyed q = questions.get(e.questionId());
			if (q == null || seen.put(e.questionId(), true) != null) {
				throw ApiException.badRequest("quiz.question_invalid");
			}
			if (e.pointsAwarded().compareTo(q.points()) > 0 || e.pointsAwarded().signum() < 0 || e.pointsAwarded().stripTrailingZeros().scale() > 2) {
				throw ApiException.badRequest("quiz.points_out_of_range");
			}
		}
		for (QuizGradeEntry e : request.grades()) {
			String feedback = (e.feedback() == null) ? null : PlainText.clean(e.feedback());
			int changed = this.jdbc.sql("""
					update quiz_attempt_answers set points_awarded = :points, graded_by = :by, graded_at = :at,
					       feedback = case when cast(:setFeedback as boolean) then nullif(cast(:feedback as text), '') else feedback end
					where attempt_id = :attempt and question_id = :question""")
				.param("points", e.pointsAwarded())
				.param("by", user.userId())
				.param("at", now)
				.param("setFeedback", feedback != null)
				.param("feedback", feedback)
				.param("attempt", attemptId)
				.param("question", e.questionId())
				.update();
			if (changed != 1) {
				throw ApiException.badRequest("quiz.question_invalid");
			}
		}
		AttemptRow fresh = this.finalizer.settle(attempt, user.userId());
		this.audit.record(AuditEntry.of("quiz.attempt.grade", AuditOutcome.SUCCESS)
			.target("quiz_attempt", attemptId)
			.school(schoolId)
			.metadata("quizId", quizId.toString())
			.metadata("graded", request.grades().size()));
		return detail(l.quiz(), fresh);
	}

	// --- into the gradebook ---------------------------------------------------------------------------------------------

	/**
	 * Copies each student's counted score (the quiz's scoring policy over the graded attempts) into the assessment's results through the
	 * gradebook's own write. Needs the quiz over, no attempt still running and none still waiting for a teacher. Running it again
	 * replaces the marks of the students who took the quiz with their counted scores (students who did not take it are left alone);
	 * publishing the assessment is the teacher's separate act.
	 */
	public QuizTransferResult transfer(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		QuizRow quiz = l.quiz();
		if (l.assessment().status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (!quiz.closed(this.clock.instant())) {
			throw ApiException.conflict("quiz.not_closed");
		}
		this.finalizer.finishExpired(quiz, Duration.ZERO);
		int pending = this.jdbc.sql("select count(*) from quiz_attempts where quiz_id = :quiz and status <> 'GRADED'").param("quiz", quizId).query(Integer.class).single();
		if (pending > 0) {
			throw ApiException.conflict("quiz.grading_incomplete").with("attemptsWaiting", pending);
		}
		this.authoring.moveToGradingWhenOver(quiz, l.assessment());
		List<AttemptRow> graded = this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz order by t.student_id, t.attempt_number")
			.param("quiz", quizId)
			.query(QuizRows::attempt)
			.list();
		Map<UUID, BigDecimal> counted = countedScores(graded, quiz.scoringPolicy());
		Map<UUID, Integer> versions = new HashMap<>();
		this.jdbc.sql("select student_id, version from assessment_results where assessment_id = :id")
			.param("id", l.assessment().id())
			.query((rs, i) -> {
				versions.put(Rows.uuid(rs, "student_id"), rs.getInt("version"));
				return 0;
			})
			.list();
		List<ResultEntry> entries = new ArrayList<>();
		counted.forEach((student, score) -> entries.add(new ResultEntry(student, score, null, null, null, null, versions.get(student))));
		int saved = 0;
		int unchanged = 0;
		int conflicts = 0;
		int rejected = 0;
		for (int from = 0; from < entries.size(); from += 200) {
			ResultsWritten written = this.results.write(user, schoolId, classId, l.assessment().id(),
					new ResultsRequest(entries.subList(from, Math.min(entries.size(), from + 200))));
			saved += written.saved();
			unchanged += written.unchanged();
			conflicts += written.conflicts();
			rejected += written.rejected();
		}
		this.audit.record(AuditEntry.of("quiz.results.transfer", AuditOutcome.SUCCESS)
			.target("quiz", quizId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("saved", saved)
			.metadata("unchanged", unchanged)
			.metadata("conflicts", conflicts)
			.metadata("rejected", rejected));
		AssessmentStatus status = this.jdbc.sql("select status from assessments where id = :id").param("id", l.assessment().id()).query(String.class).optional()
			.map(AssessmentStatus::valueOf)
			.orElse(l.assessment().status());
		return new QuizTransferResult(saved, unchanged, conflicts, rejected, status);
	}

	/** Each student's counted score by the policy: BEST is the highest (the earliest on a tie), LAST the newest, FIRST the first. */
	static Map<UUID, BigDecimal> countedScores(List<AttemptRow> attempts, ScoringPolicy policy) {
		Map<UUID, AttemptRow> chosen = new HashMap<>();
		for (AttemptRow a : attempts) {
			if (a.status() != AttemptStatus.GRADED || a.score() == null) {
				continue;
			}
			AttemptRow now = chosen.get(a.studentId());
			if (now == null || prefers(policy, a, now)) {
				chosen.put(a.studentId(), a);
			}
		}
		Map<UUID, BigDecimal> out = new HashMap<>();
		chosen.forEach((student, a) -> out.put(student, a.score()));
		return out;
	}

	/** True when {@code candidate} replaces {@code current} as the counted attempt. */
	static boolean prefers(ScoringPolicy policy, AttemptRow candidate, AttemptRow current) {
		return switch (policy) {
			case BEST -> candidate.score().compareTo(current.score()) > 0
					|| (candidate.score().compareTo(current.score()) == 0 && candidate.attemptNumber() < current.attemptNumber());
			case LAST -> candidate.attemptNumber() > current.attemptNumber();
			case FIRST -> candidate.attemptNumber() < current.attemptNumber();
		};
	}

	// --- internals ----------------------------------------------------------------------------------------------------------

	private AttemptRow attemptOf(UUID quizId, UUID attemptId, boolean lock) {
		return this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.id = :id and t.quiz_id = :quiz" + (lock ? " for update" : ""))
			.param("id", attemptId)
			.param("quiz", quizId)
			.query(QuizRows::attempt)
			.optional()
			.orElseThrow(() -> ApiException.notFound("quiz.attempt_not_found"));
	}

	private QuizAttemptSummary summary(AttemptRow a, PersonCard card, int pending) {
		return new QuizAttemptSummary(a.id(), a.studentId(), (card != null) ? card.displayName() : null, a.attemptNumber(), a.status(), a.startedAt(), a.submittedAt(),
				a.autoSubmitted(), a.score(), a.maxScore(), pending, a.version());
	}

	private QuizAttemptDetail detail(QuizRow quiz, AttemptRow attempt) {
		int pending = this.jdbc.sql("select count(*) from quiz_attempt_answers where attempt_id = :id and points_awarded is null").param("id", attempt.id()).query(Integer.class)
			.single();
		PersonCard card = this.people.cards(List.of(attempt.studentId())).get(attempt.studentId());
		Map<UUID, AnswerRow> answers = this.keyed.answers(attempt.id());
		List<QuizAttemptAnswerDetail> out = new ArrayList<>();
		for (Keyed q : this.keyed.questions(quiz.id())) {
			AnswerRow a = answers.get(q.id());
			boolean needs = a != null && a.pointsAwarded() == null && attempt.status() != AttemptStatus.IN_PROGRESS;
			out.add(new QuizAttemptAnswerDetail(q.id(), q.type(), q.prompt(), q.stored().options(), q.stored().targets(), q.key(), q.explanation(), q.points(),
					(a != null) ? a.answer() : null, (a != null) ? a.correct() : null, (a != null) ? a.pointsAwarded() : null, (a != null) ? a.feedback() : null,
					a != null && a.gradedByTeacher(), needs));
		}
		return new QuizAttemptDetail(summary(attempt, card, pending), out);
	}

}
