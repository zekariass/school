package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.grading.QuizOpened;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.QuizGrader.Normalized;
import com.nemaz.school.grading.application.QuizKeyedQueries.Keyed;
import com.nemaz.school.grading.application.QuizLocator.Located;
import com.nemaz.school.grading.application.QuizModels.AnswersRelease;
import com.nemaz.school.grading.application.QuizModels.QuizAttemptCounts;
import com.nemaz.school.grading.application.QuizModels.QuizDetail;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionDetail;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionRequest;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionsRequest;
import com.nemaz.school.grading.application.QuizModels.QuizRequest;
import com.nemaz.school.grading.application.QuizModels.QuizStatus;
import com.nemaz.school.grading.application.QuizModels.QuizSummary;
import com.nemaz.school.grading.application.QuizModels.QuizUpdateRequest;
import com.nemaz.school.grading.application.QuizModels.ScoringPolicy;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writing and running a quiz of a class (M18b), for the people who grade the class (see {@link QuizLocator}: the same subject limits
 * as the gradebook). A quiz and its QUIZ assessment are created together; the questions are written only while the quiz is a DRAFT
 * and are frozen when it is opened (so an answer key cannot change under a student who is taking it); closing it ends the attempts that
 * are still running. <b>This class and {@link QuizKeyedQueries} are the only ones that write or read an answer key for the staff
 * views; nothing it returns may reach a student.</b> No question, key, explanation or answer goes into the audit entries, which carry ids,
 * counts and codes.
 */
@Service
@Transactional
public class QuizAuthoringService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final QuizLocator locator;

	private final QuizRows rows;

	private final QuizKeyedQueries keyed;

	private final QuizAttemptFinalizer finalizer;

	private final CurriculumTagging tagging;

	private final ExamAccess exams;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final SecureRandom random = new SecureRandom();

	QuizAuthoringService(JdbcClient jdbc, AuditLog audit, GradingAccess access, AssessmentService assessments, QuizLocator locator, QuizRows rows,
			QuizKeyedQueries keyed, QuizAttemptFinalizer finalizer, CurriculumTagging tagging, ExamAccess exams, ApplicationEventPublisher events, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.assessments = assessments;
		this.locator = locator;
		this.rows = rows;
		this.keyed = keyed;
		this.finalizer = finalizer;
		this.tagging = tagging;
		this.exams = exams;
		this.events = events;
		this.clock = clock;
	}

	// --- reads ---------------------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<QuizSummary> list(CurrentUser user, UUID schoolId, UUID classId, String cursor, Integer limit) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("select " + QuizRows.QUIZ_COLUMNS + ", a.id as assessment_id, a.subject_id, a.academic_period_id from quizzes q "
				+ "join assessments a on a.quiz_id = q.id and a.school_id = q.school_id where a.class_id = :class and a.school_id = :school");
		Map<String, Object> params = new HashMap<>();
		params.put("class", classId);
		params.put("school", schoolId);
		if (!rights.readsEverything()) {
			sql.append(" and a.subject_id in (:allowed)");
			params.put("allowed", rights.subjects());
		}
		// t1 exams (M42): the paper of a sitting that has not opened is not listed for other graders (ExamAccess.paperHidden is the same rule)
		if (!this.exams.managesEveryPaper(user, schoolId, classId)) {
			sql.append(" and (q.created_by = :me or not exists (select 1 from exam_sittings es where es.quiz_id = q.id and es.status = 'SCHEDULED' and es.opens_at > :clock))");
			params.put("me", user.userId());
			params.put("clock", Timestamp.from(this.clock.instant()));
		}
		if (cursor != null) {
			sql.append(" and q.id < :after");
			params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
		}
		sql.append(" order by q.id desc limit :n");
		params.put("n", size + 1);
		Instant now = this.clock.instant();
		List<QuizSummary> out = this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> {
			QuizRow q = QuizRows.quiz(rs, i);
			return new QuizSummary(q.id(), Rows.uuid(rs, "assessment_id"), classId, Rows.uuid(rs, "subject_id"), Rows.uuid(rs, "academic_period_id"), q.title(),
					q.status(), q.opensAt(), q.closesAt(), q.closedAt(), q.closed(now), questionCount(q.id()), counts(q.id()));
		}).list();
		return CursorPage.fromOverfetch(out, size, (s) -> Cursors.encode(s.id().toString()));
	}

	@Transactional(readOnly = true)
	public QuizDetail get(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		return detail(this.locator.read(user, schoolId, classId, quizId, false));
	}

	// --- create, change, delete -------------------------------------------------------------------------------------------

	public QuizDetail create(CurrentUser user, UUID schoolId, UUID classId, QuizRequest r) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		GradingAccess.requireWrite(rights, r.subjectId());
		GradingAccess.requireOpen(rights);
		if (r.subjectId() != null && !this.assessments.classHasSubject(classId, r.subjectId())) {
			throw ApiException.badRequest("grading.subject_invalid");
		}
		if (r.academicPeriodId() != null && !this.assessments.periodOfClass(schoolId, classId, r.academicPeriodId())) {
			throw ApiException.badRequest("grading.period_invalid");
		}
		requireWindow(r.opensAt(), r.closesAt());
		String title = PlainText.clean(r.title());
		if (title.isEmpty()) {
			throw ApiException.badRequest("grading.text_required");
		}
		String instructions = blankToNull(PlainText.clean(r.instructions()));
		UUID quizId = Ids.newId();
		this.jdbc.sql("""
				insert into quizzes (id, owner_type, school_id, created_by, title, instructions, time_limit_seconds, attempts_allowed, shuffle_questions,
				                     shuffle_options, scoring_policy, answers_release, opens_at, closes_at)
				values (:id, 'SCHOOL', :school, :by, :title, :instructions, :limit, :attempts, :sq, :so, :scoring, :release, :opens, :closes)""")
			.param("id", quizId)
			.param("school", schoolId)
			.param("by", user.userId())
			.param("title", title)
			.param("instructions", instructions)
			.param("limit", (r.timeLimitMinutes() == null) ? null : r.timeLimitMinutes() * 60)
			.param("attempts", (r.attemptsAllowed() == null) ? 1 : r.attemptsAllowed())
			.param("sq", Boolean.TRUE.equals(r.shuffleQuestions()))
			.param("so", Boolean.TRUE.equals(r.shuffleOptions()))
			.param("scoring", ((r.scoringPolicy() == null) ? ScoringPolicy.BEST : r.scoringPolicy()).name())
			.param("release", ((r.answersRelease() == null) ? AnswersRelease.MANUAL : r.answersRelease()).name())
			.param("opens", stamp(r.opensAt()))
			.param("closes", stamp(r.closesAt()))
			.update();
		UUID assessmentId = Ids.newId();
		this.jdbc.sql("""
				insert into assessments (id, school_id, class_id, subject_id, academic_period_id, assessment_type, title, quiz_id, weight, status, created_by)
				values (:id, :school, :class, :subject, :period, 'QUIZ', :title, :quiz, :weight, 'DRAFT', :by)""")
			.param("id", assessmentId)
			.param("school", schoolId)
			.param("class", classId)
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.param("title", title)
			.param("quiz", quizId)
			.param("weight", r.weight())
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("quiz.create", AuditOutcome.SUCCESS)
			.target("quiz", quizId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("assessmentId", assessmentId.toString()));
		return detail(this.locator.find(rights, quizId, false));
	}

	public QuizDetail update(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, QuizUpdateRequest r) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		requireDraft(l.quiz());
		QuizRow q = l.quiz();
		if (r.academicPeriodId() != null && !this.assessments.periodOfClass(schoolId, classId, r.academicPeriodId())) {
			throw ApiException.badRequest("grading.period_invalid");
		}
		if (l.assessment().componentId() != null) {
			// t1 marklists (M40): the assessment of a quiz that belongs to a plan changes neither its period nor anything once the marklist is locked
			this.assessments.requireMarksOpen(l.assessment().id());
			if (r.academicPeriodId() != null && !r.academicPeriodId().equals(l.assessment().periodId())) {
				throw ApiException.conflict("grading.assessment_in_plan");
			}
		}
		String title = q.title();
		if (r.title() != null) {
			title = PlainText.clean(r.title());
			if (title.isEmpty()) {
				throw ApiException.badRequest("grading.text_required");
			}
		}
		String instructions = (r.instructions() == null) ? q.instructions() : blankToNull(PlainText.clean(r.instructions()));
		Integer limit = Boolean.TRUE.equals(r.clearTimeLimit()) ? null : (r.timeLimitMinutes() != null) ? Integer.valueOf(r.timeLimitMinutes() * 60) : q.timeLimitSeconds();
		Instant opens = Boolean.TRUE.equals(r.clearOpensAt()) ? null : (r.opensAt() != null) ? r.opensAt() : q.opensAt();
		Instant closes = Boolean.TRUE.equals(r.clearClosesAt()) ? null : (r.closesAt() != null) ? r.closesAt() : q.closesAt();
		requireWindow(opens, closes);
		this.jdbc.sql("""
				update quizzes set title = :title, instructions = :instructions, time_limit_seconds = :limit, attempts_allowed = :attempts,
				       shuffle_questions = :sq, shuffle_options = :so, scoring_policy = :scoring, answers_release = :release, opens_at = :opens,
				       closes_at = :closes, updated_at = now(), version = version + 1 where id = :id""")
			.param("title", title)
			.param("instructions", instructions)
			.param("limit", limit)
			.param("attempts", (r.attemptsAllowed() != null) ? r.attemptsAllowed() : q.attemptsAllowed())
			.param("sq", (r.shuffleQuestions() != null) ? r.shuffleQuestions() : q.shuffleQuestions())
			.param("so", (r.shuffleOptions() != null) ? r.shuffleOptions() : q.shuffleOptions())
			.param("scoring", ((r.scoringPolicy() != null) ? r.scoringPolicy() : q.scoringPolicy()).name())
			.param("release", ((r.answersRelease() != null) ? r.answersRelease() : q.answersRelease()).name())
			.param("opens", stamp(opens))
			.param("closes", stamp(closes))
			.param("id", quizId)
			.update();
		this.jdbc.sql("""
				update assessments set title = :title, academic_period_id = :period, weight = :weight, updated_at = now(), version = version + 1
				where id = :id""")
			.param("title", title)
			.param("period", (r.academicPeriodId() != null) ? r.academicPeriodId() : l.assessment().periodId())
			.param("weight", (r.weight() != null) ? r.weight() : l.assessment().weight())
			.param("id", l.assessment().id())
			.update();
		this.audit.record(AuditEntry.of("quiz.update", AuditOutcome.SUCCESS).target("quiz", quizId).school(schoolId).metadata("classId", classId.toString()));
		return detail(this.locator.find(l.rights(), quizId, false));
	}

	public void delete(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		requireDraft(l.quiz());
		for (Keyed q : this.keyed.questions(quizId)) {
			this.tagging.removeAllTags(CurriculumTargetType.QUIZ_QUESTION, q.id());
		}
		this.tagging.removeAllTags(CurriculumTargetType.ASSESSMENT, l.assessment().id());
		this.jdbc.sql("delete from assessments where id = :id").param("id", l.assessment().id()).update();
		this.jdbc.sql("delete from quizzes where id = :id").param("id", quizId).update();
		this.audit.record(AuditEntry.of("quiz.delete", AuditOutcome.SUCCESS).target("quiz", quizId).school(schoolId).metadata("classId", classId.toString()));
	}

	/** Makes the questions exactly the given ones, in order: ids keep a question (and its objectives), missing ones are new, the rest go. */
	public QuizDetail putQuestions(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, QuizQuestionsRequest request) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		requireDraft(l.quiz());
		List<QuizQuestionRequest> questions = request.questions();
		if (questions.size() > QuizGrader.MAX_QUESTIONS) {
			throw ApiException.badRequest("quiz.question_invalid");
		}
		Set<UUID> existing = new HashSet<>();
		this.jdbc.sql("select id from quiz_questions where quiz_id = :quiz").param("quiz", quizId).query((rs, i) -> existing.add(Rows.uuid(rs, "id"))).list();
		Set<UUID> kept = new HashSet<>();
		List<Normalized> normalized = new ArrayList<>();
		for (QuizQuestionRequest q : questions) {
			if (q.id() != null && (!existing.contains(q.id()) || !kept.add(q.id()))) {
				throw ApiException.badRequest("quiz.question_invalid");
			}
			String prompt = PlainText.clean(q.prompt());
			if (prompt.isEmpty() || (q.explanation() != null && PlainText.clean(q.explanation()).length() > 4000)) {
				throw ApiException.badRequest("quiz.question_invalid");
			}
			normalized.add(QuizGrader.normalize(q));
		}
		for (UUID gone : existing) {
			if (!kept.contains(gone)) {
				this.tagging.removeAllTags(CurriculumTargetType.QUIZ_QUESTION, gone);
				this.jdbc.sql("delete from quiz_questions where id = :id").param("id", gone).update();
			}
		}
		for (int i = 0; i < questions.size(); i++) {
			QuizQuestionRequest q = questions.get(i);
			Normalized n = normalized.get(i);
			String prompt = PlainText.clean(q.prompt());
			String explanation = blankToNull(PlainText.clean(q.explanation()));
			UUID id = (q.id() != null) ? q.id() : Ids.newId();
			String options = this.rows.storeOptions(n.options(), n.targets());
			String key = this.rows.storeKey(n.key());
			if (q.id() == null) {
				this.jdbc.sql("""
						insert into quiz_questions (id, quiz_id, school_id, question_type, prompt, options, correct_answer, points, explanation, sort_order)
						values (:id, :quiz, :school, :type, :prompt, cast(:options as jsonb), cast(:key as jsonb), :points, :explanation, :sort)""")
					.param("id", id)
					.param("quiz", quizId)
					.param("school", schoolId)
					.param("type", q.type().name())
					.param("prompt", prompt)
					.param("options", options)
					.param("key", key)
					.param("points", q.points())
					.param("explanation", explanation)
					.param("sort", i)
					.update();
			}
			else {
				this.jdbc.sql("""
						update quiz_questions set question_type = :type, prompt = :prompt, options = cast(:options as jsonb), correct_answer = cast(:key as jsonb),
						       points = :points, explanation = :explanation, sort_order = :sort where id = :id""")
					.param("id", id)
					.param("type", q.type().name())
					.param("prompt", prompt)
					.param("options", options)
					.param("key", key)
					.param("points", q.points())
					.param("explanation", explanation)
					.param("sort", i)
					.update();
			}
		}
		this.jdbc.sql("update quizzes set updated_at = now(), version = version + 1 where id = :id").param("id", quizId).update();
		this.audit.record(AuditEntry.of("quiz.questions.write", AuditOutcome.SUCCESS)
			.target("quiz", quizId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("questions", questions.size()));
		return detail(this.locator.find(l.rights(), quizId, false));
	}

	// --- giving the quiz to the students ------------------------------------------------------------------------------------

	/** Opens the quiz: its questions are frozen, the assessment becomes OPEN with the total of the points as its maximum. */
	public QuizDetail open(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		publish(l);
		// only here, never in publish(): an exam sitting is not announced
		this.events.publishEvent(new QuizOpened(schoolId, classId, quizId));
		return detail(this.locator.find(l.rights(), quizId, false));
	}

	/**
	 * Freezes the questions of a DRAFT the caller was already authorized to write and gives the quiz to the students (also how a
	 * sitting is scheduled, M42). Every option and target gets a new random id first, so no id the student sees says anything about
	 * the order or pairing the teacher typed them in.
	 */
	void publish(Located l) {
		UUID quizId = l.quiz().id();
		UUID schoolId = l.rights().ref().schoolId();
		UUID classId = l.rights().ref().id();
		requireDraft(l.quiz());
		BigDecimal total = totalPoints(quizId);
		int count = questionCount(quizId);
		if (count == 0 || total.signum() <= 0) {
			throw ApiException.conflict("quiz.no_questions");
		}
		Instant now = this.clock.instant();
		if (l.quiz().closesAt() != null && !l.quiz().closesAt().isAfter(now)) {
			throw ApiException.conflict("quiz.window_over");
		}
		this.jdbc.sql("update quizzes set status = 'PUBLISHED', published_at = :at, updated_at = now(), version = version + 1 where id = :id")
			.param("at", Timestamp.from(now))
			.param("id", quizId)
			.update();
		this.jdbc.sql("update assessments set status = 'OPEN', max_score = :max, updated_at = now(), version = version + 1 where id = :id")
			.param("max", total)
			.param("id", l.assessment().id())
			.update();
		assignOptionIds(quizId);
		this.audit.record(AuditEntry.of("quiz.open", AuditOutcome.SUCCESS)
			.target("quiz", quizId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("questions", count));
	}

	private void assignOptionIds(UUID quizId) {
		for (Keyed q : this.keyed.questions(quizId)) {
			if (q.stored().options().isEmpty() && q.stored().targets().isEmpty()) {
				continue;
			}
			Normalized fresh = QuizGrader.withFreshIds(q.stored().options(), q.stored().targets(), q.key(), this::randomOptionId);
			this.jdbc.sql("update quiz_questions set options = cast(:options as jsonb), correct_answer = cast(:key as jsonb) where id = :id")
				.param("options", this.rows.storeOptions(fresh.options(), fresh.targets()))
				.param("key", this.rows.storeKey(fresh.key()))
				.param("id", q.id())
				.update();
		}
	}

	private String randomOptionId() {
		byte[] bytes = new byte[6];
		this.random.nextBytes(bytes);
		return "x" + HexFormat.of().formatHex(bytes);
	}

	/** Closes the quiz now: attempts still running end at this moment (graded where the machine can), and the gradebook column opens for marks. */
	public QuizDetail close(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		if (l.quiz().status() != QuizStatus.PUBLISHED) {
			throw ApiException.conflict("quiz.not_open");
		}
		Instant now = this.clock.instant();
		// t1 exams (M42): only the sitting's managers end an exam, and a sitting that has not opened is cancelled or changed, never closed
		this.exams.requireMayRunSitting(user, schoolId, classId, quizId, l.quiz().createdBy());
		if (this.exams.pendingSitting(quizId)) {
			throw ApiException.conflict("exam.not_open_yet");
		}
		if (!l.quiz().closed(now)) {
			this.jdbc.sql("update quizzes set closed_at = :at, updated_at = now(), version = version + 1 where id = :id")
				.param("at", Timestamp.from(now))
				.param("id", quizId)
				.update();
		}
		QuizRow fresh = this.rows.quiz(quizId, false).orElseThrow();
		int ended = this.finalizer.finishExpired(fresh, java.time.Duration.ZERO);
		moveToGradingWhenOver(fresh, l.assessment());
		this.audit.record(AuditEntry.of("quiz.close", AuditOutcome.SUCCESS)
			.target("quiz", quizId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("attemptsEnded", ended));
		return detail(this.locator.find(l.rights(), quizId, false));
	}

	/** Lets students read the key and their answers (after the marks are published) once the quiz is over. */
	public QuizDetail releaseAnswers(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		this.exams.requireMayRunSitting(user, schoolId, classId, quizId, l.quiz().createdBy());
		Instant now = this.clock.instant();
		if (!l.quiz().closed(now)) {
			throw ApiException.conflict("quiz.not_closed");
		}
		if (l.quiz().answersRelease() == AnswersRelease.NEVER) {
			throw ApiException.conflict("quiz.answers_never_released");
		}
		if (l.quiz().answersReleasedAt() == null) {
			this.jdbc.sql("update quizzes set answers_released_at = :at, updated_at = now(), version = version + 1 where id = :id")
				.param("at", Timestamp.from(now))
				.param("id", quizId)
				.update();
			this.audit.record(AuditEntry.of("quiz.answers.release", AuditOutcome.SUCCESS).target("quiz", quizId).school(schoolId).metadata("classId", classId.toString()));
		}
		return detail(this.locator.find(l.rights(), quizId, false));
	}

	/** The assessment moves from OPEN to GRADING when the quiz is over and nobody is still taking it. Returns true when it moved. */
	boolean moveToGradingWhenOver(QuizRow quiz, Row assessment) {
		if (assessment.status() != AssessmentStatus.OPEN || !quiz.closed(this.clock.instant())) {
			return false;
		}
		boolean running = this.jdbc.sql("select exists (select 1 from quiz_attempts where quiz_id = :quiz and status = 'IN_PROGRESS')")
			.param("quiz", quiz.id())
			.query(Boolean.class)
			.single();
		if (running) {
			return false;
		}
		this.jdbc.sql("update assessments set status = 'GRADING', updated_at = now(), version = version + 1 where id = :id and status = 'OPEN'")
			.param("id", assessment.id())
			.update();
		return true;
	}

	// --- views --------------------------------------------------------------------------------------------------------------

	private QuizDetail detail(Located l) {
		QuizRow q = l.quiz();
		Instant now = this.clock.instant();
		List<QuizQuestionDetail> questions = new ArrayList<>();
		BigDecimal total = BigDecimal.ZERO;
		for (Keyed k : this.keyed.questions(q.id())) {
			questions.add(new QuizQuestionDetail(k.id(), k.type(), k.prompt(), k.stored().options(), k.stored().targets(), k.key(), k.points(), k.explanation(),
					k.sortOrder()));
			total = total.add(k.points());
		}
		Row a = this.assessments.load(l.rights().ref().schoolId(), l.rights().ref().id(), l.assessment().id(), false);
		return new QuizDetail(q.id(), a.id(), a.classId(), a.subjectId(), a.periodId(), q.title(), q.instructions(), q.status(), a.weight(),
				(q.timeLimitSeconds() == null) ? null : q.timeLimitSeconds() / 60, q.attemptsAllowed(), q.shuffleQuestions(), q.shuffleOptions(), q.scoringPolicy(),
				q.answersRelease(), q.opensAt(), q.closesAt(), q.closedAt(), q.publishedAt(), q.answersReleasedAt(), q.closed(now), q.answersReleased(now), a.status(),
				zone(l.rights().ref().schoolId(), l.rights().ref().campusId()).getId(), total, counts(q.id()), questions, q.version(),
				l.rights().canWrite(a.subjectId()) && !l.rights().ref().archived());
	}

	QuizAttemptCounts counts(UUID quizId) {
		return this.jdbc.sql("""
				select count(*) as total, count(*) filter (where status = 'IN_PROGRESS') as in_progress, count(*) filter (where status = 'SUBMITTED') as submitted,
				       count(*) filter (where status = 'GRADED') as graded from quiz_attempts where quiz_id = :quiz""")
			.param("quiz", quizId)
			.query((rs, i) -> new QuizAttemptCounts(rs.getInt("total"), rs.getInt("in_progress"), rs.getInt("submitted"), rs.getInt("graded")))
			.single();
	}

	int questionCount(UUID quizId) {
		return this.jdbc.sql("select count(*) from quiz_questions where quiz_id = :quiz").param("quiz", quizId).query(Integer.class).single();
	}

	private BigDecimal totalPoints(UUID quizId) {
		return this.jdbc.sql("select coalesce(sum(points), 0) from quiz_questions where quiz_id = :quiz").param("quiz", quizId).query(BigDecimal.class).single();
	}

	/** The school's zone (the campus's when it has one): where opening and closing times are shown and picked. */
	ZoneId zone(UUID schoolId, UUID campusId) {
		String name = this.jdbc.sql("""
				select coalesce(c.timezone, s.timezone) from schools s left join campuses c on c.id = :campus and c.school_id = s.id where s.id = :school""")
			.param("school", schoolId)
			.param("campus", campusId)
			.query(String.class)
			.optional()
			.orElse("UTC");
		try {
			return ZoneId.of(name);
		}
		catch (DateTimeException ex) {
			return ZoneId.of("UTC");
		}
	}

	// --- checks ---------------------------------------------------------------------------------------------------------------

	private static void requireDraft(QuizRow quiz) {
		if (quiz.status() != QuizStatus.DRAFT) {
			throw ApiException.conflict("quiz.not_draft");
		}
	}

	private static void requireWindow(Instant opens, Instant closes) {
		if (opens != null && closes != null && !closes.isAfter(opens)) {
			throw ApiException.badRequest("quiz.window_invalid");
		}
	}

	private static Timestamp stamp(Instant at) {
		return (at == null) ? null : Timestamp.from(at);
	}

	private static String blankToNull(String text) {
		return (text == null || text.isEmpty()) ? null : text;
	}

}
