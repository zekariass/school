package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.QuizRows.QuizRow;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The scheduled job of the quiz engine: it ends the attempts whose time is over (so a student who closed the app still gets an attempt
 * that ended at its deadline with what was saved, and the teacher's list shows it) and opens the gradebook column of a quiz that is
 * over and has nobody taking it. Idempotent (an ended attempt is no longer in progress) and safe on several instances (ShedLock). The
 * locked method returns {@code Integer}: ShedLock refuses primitive return types. Each quiz is handled in its own transaction.
 */
@Component
public class QuizMaintenance {

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final QuizRows rows;

	private final QuizAttemptFinalizer finalizer;

	private final QuizAuthoringService authoring;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final Duration grace;

	QuizMaintenance(JdbcClient jdbc, QuizRows rows, QuizAttemptFinalizer finalizer, QuizAuthoringService authoring, TransactionTemplate tx, Clock clock,
			@Value("${school.quizzes.submit-grace-seconds:5}") long graceSeconds) {
		this.jdbc = jdbc;
		this.rows = rows;
		this.finalizer = finalizer;
		this.authoring = authoring;
		this.tx = tx;
		this.clock = clock;
		this.grace = Duration.ofSeconds(Math.max(0, graceSeconds));
	}

	@Scheduled(cron = "20 * * * * *", zone = "UTC")
	@SchedulerLock(name = "grading.quiz-attempts", lockAtMostFor = "PT10M")
	public Integer endExpiredAttemptsJob() {
		return endExpiredAttempts();
	}

	/** One pass (also what tests call): returns how many quizzes had attempts ended or their column opened. */
	public Integer endExpiredAttempts() {
		Timestamp cutoff = Timestamp.from(this.clock.instant().minus(this.grace));
		List<UUID> running = this.jdbc.sql("""
				select distinct t.quiz_id from quiz_attempts t join quizzes q on q.id = t.quiz_id
				where t.status = 'IN_PROGRESS' and least(coalesce(t.deadline_at, 'infinity'::timestamptz), coalesce(q.closed_at, 'infinity'::timestamptz)) < :cutoff
				limit :n""")
			.param("cutoff", cutoff)
			.param("n", BATCH)
			.query(UUID.class)
			.list();
		int touched = 0;
		for (UUID quizId : running) {
			Integer ended = this.tx.execute((status) -> {
				QuizRow quiz = this.rows.quiz(quizId, true).orElse(null);
				if (quiz == null) {
					return 0;
				}
				int done = this.finalizer.finishExpired(quiz, graceOf(quizId));
				openColumn(quiz);
				return done;
			});
			touched += (ended == null) ? 0 : 1;
		}
		List<UUID> over = this.jdbc.sql("""
				select q.id from quizzes q join assessments a on a.quiz_id = q.id and a.school_id = q.school_id
				where q.status = 'PUBLISHED' and a.status = 'OPEN' and (q.closed_at is not null or q.closes_at < :now)
				  and not exists (select 1 from quiz_attempts t where t.quiz_id = q.id and t.status = 'IN_PROGRESS')
				limit :n""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("n", BATCH)
			.query(UUID.class)
			.list();
		for (UUID quizId : over) {
			Boolean moved = this.tx.execute((status) -> this.rows.quiz(quizId, true).map(this::openColumn).orElse(false));
			touched += Boolean.TRUE.equals(moved) ? 1 : 0;
		}
		return touched;
	}

	/** t1 exams (M42): a sitting names its own grace for the network. */
	private Duration graceOf(UUID quizId) {
		return this.jdbc.sql("select grace_s from exam_sittings where quiz_id = :quiz and status = 'SCHEDULED'")
			.param("quiz", quizId)
			.query(Integer.class)
			.optional()
			.map((s) -> Duration.ofSeconds(s))
			.orElse(this.grace);
	}

	private boolean openColumn(QuizRow quiz) {
		Row assessment = this.jdbc.sql("select " + AssessmentService.COLUMNS + " from assessments a where a.quiz_id = :quiz")
			.param("quiz", quiz.id())
			.query(AssessmentService::row)
			.optional()
			.orElse(null);
		return assessment != null && this.authoring.moveToGradingWhenOver(quiz, assessment);
	}

}
