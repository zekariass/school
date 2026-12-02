package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizPaperModels.CardState;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswerEntry;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAttempt;
import com.nemaz.school.grading.application.QuizPaperModels.PaperCard;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSaveRequest;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSaved;
import com.nemaz.school.grading.application.QuizPaperModels.PaperStartRequest;
import com.nemaz.school.grading.application.QuizPaperQueries.Definition;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a student does with a quiz: sees it in a list, starts an attempt, saves answers and hands it in. <b>Everything here is
 * answered from {@link QuizPaperQueries} and the records of {@link QuizPaperModels}: no answer key, no verdict, no points and no
 * explanation is read or returned by this class</b> (the machine grades only when the attempt ends, inside
 * {@link QuizAttemptFinalizer}, and a student learns marks through the published assessment and answers through the released
 * review).
 * <ul>
 * <li><b>The server's clock decides.</b> An attempt's deadline is computed at the start from the quiz's window and time limit; an
 * answer or a submission that arrives after it (plus a small grace for the network, {@code school.quizzes.submit-grace-seconds}) is
 * refused with 409 {@code quiz.attempt_closed}, and the attempt ends at its deadline with what was saved. The refusal commits the
 * ending ({@code noRollbackFor}), so the next read already shows it. The device clock is never asked.</li>
 * <li><b>Idempotent:</b> starting twice with the same {@code clientOpId} returns the same attempt; saving the request that was last
 * applied again changes nothing; submitting a handed-in attempt answers its state.</li>
 * <li>Only the student themself starts, saves and submits (a guardian reads results, never answers for the child); a quiz or attempt
 * that is not the caller's is 404.</li>
 * </ul>
 * Answers are the student's own words and never go to a log, an audit entry, an event or a notification.
 */
@Service
public class QuizAttemptService {

	private static final int PAGE = 50;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final QuizRows rows;

	private final QuizPaperQueries paper;

	private final QuizAttemptFinalizer finalizer;

	private final Clock clock;

	private final Duration grace;

	QuizAttemptService(JdbcClient jdbc, AuditLog audit, GradingAccess access, QuizRows rows, QuizPaperQueries paper, QuizAttemptFinalizer finalizer, Clock clock,
			@Value("${school.quizzes.submit-grace-seconds:5}") long graceSeconds) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.rows = rows;
		this.paper = paper;
		this.finalizer = finalizer;
		this.clock = clock;
		this.grace = Duration.ofSeconds(Math.max(0, graceSeconds));
	}

	/** The quiz a student reaches: its row, its class and the assessment's status. */
	private record Seat(QuizRow quiz, UUID classId, UUID assessmentId, AssessmentStatus assessmentStatus) {
	}

	// --- the list ---------------------------------------------------------------------------------------------------------------

	/**
	 * The quizzes of the child's classes. The student reads their own (all that are published to their classes); a guardian passes the
	 * child and sees only quizzes whose marks were published. Nothing of the questions.
	 */
	@Transactional(readOnly = true)
	public CursorPage<PaperCard> cards(CurrentUser user, UUID schoolId, UUID studentId, String cursor, Integer limit) {
		UUID child = this.access.familyStudent(user, schoolId, studentId);
		boolean student = child.equals(user.userId());
		int size = Math.min(Cursors.clampLimit(limit), PAGE);
		StringBuilder sql = new StringBuilder("select " + QuizRows.QUIZ_COLUMNS + ", a.class_id, a.subject_id, a.status as assessment_status, s.name as subject_name "
				+ "from quizzes q join assessments a on a.quiz_id = q.id and a.school_id = q.school_id left join subjects s on s.id = a.subject_id "
				+ "where q.school_id = :school and q.status = 'PUBLISHED' and exists (select 1 from class_students cs where cs.class_id = a.class_id "
				+ "and cs.student_id = :child" + (student ? " and cs.status = 'ACTIVE'" : "") + ")" + (student ? "" : " and a.status = 'PUBLISHED'"));
		Map<String, Object> params = new HashMap<>();
		params.put("school", schoolId);
		params.put("child", child);
		if (cursor != null) {
			sql.append(" and q.id < :after");
			params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
		}
		sql.append(" order by q.id desc limit :n");
		params.put("n", size + 1);
		Instant now = this.clock.instant();
		List<PaperCard> out = this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> {
			QuizRow q = QuizRows.quiz(rs, i);
			boolean published = AssessmentStatus.valueOf(rs.getString("assessment_status")) == AssessmentStatus.PUBLISHED;
			int used = this.jdbc.sql("select count(*) from quiz_attempts where quiz_id = :quiz and student_id = :child")
				.param("quiz", q.id())
				.param("child", child)
				.query(Integer.class)
				.single();
			UUID running = this.jdbc.sql("select id from quiz_attempts where quiz_id = :quiz and student_id = :child and status = 'IN_PROGRESS'")
				.param("quiz", q.id())
				.param("child", child)
				.query(UUID.class)
				.optional()
				.orElse(null);
			boolean handedIn = this.jdbc.sql("select exists (select 1 from quiz_attempts where quiz_id = :quiz and student_id = :child and status <> 'IN_PROGRESS')")
				.param("quiz", q.id())
				.param("child", child)
				.query(Boolean.class)
				.single();
			CardState state = q.closed(now) ? CardState.CLOSED : q.opened(now) ? CardState.OPEN : CardState.NOT_OPEN;
			boolean canStart = student && state == CardState.OPEN && running == null && used < q.attemptsAllowed();
			boolean review = published && q.answersReleased(now) && handedIn;
			return new PaperCard(q.id(), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"), rs.getString("subject_name"), q.title(), state, q.opensAt(),
					q.windowEnd(), (q.timeLimitSeconds() == null) ? null : q.timeLimitSeconds() / 60, q.attemptsAllowed(), used, running, canStart, published, review,
					now);
		}).list();
		return CursorPage.fromOverfetch(out, size, (c) -> Cursors.encode(c.quizId().toString()));
	}

	// --- starting ---------------------------------------------------------------------------------------------------------------

	@Transactional(noRollbackFor = ApiException.class)
	public PaperAttempt start(CurrentUser user, UUID schoolId, UUID quizId, PaperStartRequest request) {
		Seat seat = requireSeat(user, schoolId, quizId);
		QuizRow quiz = seat.quiz();
		AdvisoryLocks.acquire(this.jdbc, "quiz-attempt:" + quizId + ":" + user.userId());
		AttemptRow replay = this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz and t.student_id = :student and t.client_op_id = :op")
			.param("quiz", quizId)
			.param("student", user.userId())
			.param("op", request.clientOpId())
			.query(QuizRows::attempt)
			.optional()
			.orElse(null);
		if (replay != null) {
			return this.paper.attempt(quiz, endIfOver(replay, quiz));
		}
		Instant now = this.clock.instant();
		AttemptRow running = this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz and t.student_id = :student and t.status = 'IN_PROGRESS'")
			.param("quiz", quizId)
			.param("student", user.userId())
			.query(QuizRows::attempt)
			.optional()
			.orElse(null);
		if (running != null) {
			AttemptRow now0 = endIfOver(running, quiz);
			if (now0.status() == AttemptStatus.IN_PROGRESS) {
				return this.paper.attempt(quiz, now0); // resume: a second start (another device, a lost answer) returns the same attempt
			}
		}
		if (!quiz.opened(now)) {
			throw ApiException.conflict("quiz.not_open_yet");
		}
		if (quiz.closed(now)) {
			throw ApiException.conflict("quiz.closed");
		}
		int used = this.jdbc.sql("select count(*) from quiz_attempts where quiz_id = :quiz and student_id = :student")
			.param("quiz", quizId)
			.param("student", user.userId())
			.query(Integer.class)
			.single();
		if (used >= quiz.attemptsAllowed()) {
			throw ApiException.conflict("quiz.attempts_exhausted");
		}
		Instant deadline = deadlineFor(quiz, now);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into quiz_attempts (id, school_id, quiz_id, student_id, context_type, assessment_id, attempt_number, status, client_op_id, shuffle_seed,
				                           started_at, deadline_at)
				values (:id, :school, :quiz, :student, 'ASSESSMENT', :assessment, :number, 'IN_PROGRESS', :op, :seed, :now, :deadline)""")
			.param("id", id)
			.param("school", schoolId)
			.param("quiz", quizId)
			.param("student", user.userId())
			.param("assessment", seat.assessmentId())
			.param("number", used + 1)
			.param("op", request.clientOpId())
			.param("seed", ThreadLocalRandom.current().nextInt())
			.param("now", Timestamp.from(now))
			.param("deadline", (deadline == null) ? null : Timestamp.from(deadline))
			.update();
		this.audit.record(AuditEntry.of("quiz.attempt.start", AuditOutcome.SUCCESS)
			.target("quiz_attempt", id)
			.school(schoolId)
			.metadata("quizId", quizId.toString())
			.metadata("attempt", used + 1));
		return this.paper.attempt(quiz, this.rows.attempt(id, false).orElseThrow());
	}

	/** The earlier of the time limit and the end of the window; none when there is neither. */
	private static Instant deadlineFor(QuizRow quiz, Instant start) {
		Instant byLimit = (quiz.timeLimitSeconds() == null) ? null : start.plusSeconds(quiz.timeLimitSeconds());
		Instant end = quiz.windowEnd();
		if (byLimit == null) {
			return end;
		}
		return (end == null || byLimit.isBefore(end)) ? byLimit : end;
	}

	// --- reading an attempt ----------------------------------------------------------------------------------------------

	@Transactional(noRollbackFor = ApiException.class)
	public PaperAttempt get(CurrentUser user, UUID schoolId, UUID quizId, UUID attemptId) {
		Seat seat = requireSeat(user, schoolId, quizId);
		AttemptRow attempt = own(user, quizId, attemptId, true);
		return this.paper.attempt(seat.quiz(), endIfOver(attempt, seat.quiz()));
	}

	// --- saving and handing in ------------------------------------------------------------------------------------------

	@Transactional(noRollbackFor = ApiException.class)
	public PaperSaved save(CurrentUser user, UUID schoolId, UUID quizId, UUID attemptId, PaperSaveRequest request) {
		Seat seat = requireSeat(user, schoolId, quizId);
		AttemptRow attempt = own(user, quizId, attemptId, true);
		Instant now = this.clock.instant();
		requireOpen(attempt, seat.quiz(), now);
		if (request.clientOpId().equals(attempt.lastOpId())) {
			return new PaperSaved(0, true, now, attempt.effectiveDeadline(seat.quiz()));
		}
		Map<UUID, Definition> definitions = this.paper.definitions(quizId);
		Map<UUID, PaperAnswer> cleaned = new HashMap<>();
		for (PaperAnswerEntry e : request.answers()) {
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
		this.jdbc.sql("update quiz_attempts set last_op_id = :op, updated_at = now(), version = version + 1 where id = :id")
			.param("op", request.clientOpId())
			.param("id", attemptId)
			.update();
		return new PaperSaved(cleaned.size(), false, now, attempt.effectiveDeadline(seat.quiz()));
	}

	@Transactional(noRollbackFor = ApiException.class)
	public PaperAttempt submit(CurrentUser user, UUID schoolId, UUID quizId, UUID attemptId) {
		Seat seat = requireSeat(user, schoolId, quizId);
		AttemptRow attempt = own(user, quizId, attemptId, true);
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			return this.paper.attempt(seat.quiz(), attempt);
		}
		requireOpen(attempt, seat.quiz(), this.clock.instant());
		this.finalizer.finish(attempt, seat.quiz(), this.clock.instant(), false);
		return this.paper.attempt(seat.quiz(), this.rows.attempt(attemptId, false).orElseThrow());
	}

	// --- internals ----------------------------------------------------------------------------------------------------------

	/**
	 * The attempt must still take answers: in progress and not past its deadline (plus the grace). Past it, the attempt is ended at
	 * its deadline with what was saved and the request is refused.
	 */
	private void requireOpen(AttemptRow attempt, QuizRow quiz, Instant now) {
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			throw ApiException.conflict("quiz.attempt_closed");
		}
		Instant deadline = attempt.effectiveDeadline(quiz);
		if (deadline != null && now.isAfter(deadline.plus(this.grace))) {
			endAt(attempt, quiz, deadline);
			throw ApiException.conflict("quiz.attempt_closed");
		}
	}

	/** Ends an attempt whose time is over (without the grace: nothing is being sent); returns it as it is now. */
	private AttemptRow endIfOver(AttemptRow attempt, QuizRow quiz) {
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			return attempt;
		}
		Instant deadline = attempt.effectiveDeadline(quiz);
		if (deadline != null && !this.clock.instant().isBefore(deadline.plus(this.grace))) {
			return endAt(attempt, quiz, deadline);
		}
		return attempt;
	}

	private AttemptRow endAt(AttemptRow attempt, QuizRow quiz, Instant deadline) {
		Instant at = deadline.isBefore(attempt.startedAt()) ? attempt.startedAt() : deadline;
		return this.finalizer.finish(attempt, quiz, at, true);
	}

	/** The caller's own attempt at this quiz, locked when asked; anything else is 404 {@code quiz.attempt_not_found}. */
	private AttemptRow own(CurrentUser user, UUID quizId, UUID attemptId, boolean lock) {
		return this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.id = :id and t.quiz_id = :quiz and t.student_id = :student"
				+ (lock ? " for update" : ""))
			.param("id", attemptId)
			.param("quiz", quizId)
			.param("student", user.userId())
			.query(QuizRows::attempt)
			.optional()
			.orElseThrow(() -> ApiException.notFound("quiz.attempt_not_found"));
	}

	/**
	 * A quiz the caller may take: they are an ACTIVE student of the school and of the quiz's class and the quiz is PUBLISHED (a draft and a
	 * quiz of another class or school do not exist for them: 404 {@code quiz.not_found}); then the grading switch.
	 */
	private Seat requireSeat(CurrentUser user, UUID schoolId, UUID quizId) {
		if (!this.access.isActiveStudent(schoolId, user.userId())) {
			throw ApiException.notFound("quiz.not_found");
		}
		List<Seat> seats = new ArrayList<>();
		this.jdbc.sql("select " + QuizRows.QUIZ_COLUMNS + ", a.class_id, a.id as assessment_id, a.status as assessment_status "
				+ "from quizzes q join assessments a on a.quiz_id = q.id and a.school_id = q.school_id "
				+ "where q.id = :quiz and q.school_id = :school and q.status = 'PUBLISHED' and exists (select 1 from class_students cs "
				+ "where cs.class_id = a.class_id and cs.student_id = :student and cs.status = 'ACTIVE')")
			.param("quiz", quizId)
			.param("school", schoolId)
			.param("student", user.userId())
			.query((rs, i) -> {
				seats.add(new Seat(QuizRows.quiz(rs, i), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "assessment_id"),
						AssessmentStatus.valueOf(rs.getString("assessment_status"))));
				return 0;
			})
			.list();
		if (seats.isEmpty()) {
			throw ApiException.notFound("quiz.not_found");
		}
		this.access.requireEnabled(schoolId);
		return seats.getFirst();
	}

}
