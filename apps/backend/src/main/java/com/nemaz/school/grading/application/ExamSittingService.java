package com.nemaz.school.grading.application;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.ExamSittingChanged;
import com.nemaz.school.grading.application.ExamModels.AccessCode;
import com.nemaz.school.grading.application.ExamModels.Accommodation;
import com.nemaz.school.grading.application.ExamModels.AccommodationRequest;
import com.nemaz.school.grading.application.ExamModels.GradingItem;
import com.nemaz.school.grading.application.ExamModels.LiveStatus;
import com.nemaz.school.grading.application.ExamModels.QuizCapabilities;
import com.nemaz.school.grading.application.ExamModels.ReasonCode;
import com.nemaz.school.grading.application.ExamModels.ResultsRelease;
import com.nemaz.school.grading.application.ExamModels.Signal;
import com.nemaz.school.grading.application.ExamModels.SignalCounts;
import com.nemaz.school.grading.application.ExamModels.SignalType;
import com.nemaz.school.grading.application.ExamModels.SittingDetail;
import com.nemaz.school.grading.application.ExamModels.SittingRequest;
import com.nemaz.school.grading.application.ExamModels.StudentState;
import com.nemaz.school.grading.application.ExamModels.StudentStatus;
import com.nemaz.school.grading.application.ExamModels.Timeline;
import com.nemaz.school.grading.application.ExamPaperModels.ExamState;
import com.nemaz.school.grading.application.ExamSittings.Sitting;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.QuizLocator.Located;
import com.nemaz.school.grading.application.QuizModels.AnswersRelease;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizStatus;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The teacher's side of an online exam (M42): scheduling the sitting of a quiz, its access code, accommodations, the live status,
 * the integrity timeline and the grading queue. The gradebook's rules come first ({@link QuizLocator}: subject limits, and the
 * paper hidden from non-managers until the sitting opens); changing a sitting also needs {@link ExamAccess#managesSitting}.
 * Scheduling gives the quiz to the students through the quiz engine's own publication ({@link QuizAuthoringService#publish}), so the
 * questions are frozen. Nothing here reads a solution, and nothing of a question, a code or a reason goes into an audit entry.
 * Signals are listed, never judged: no code path turns them into points or a penalty.
 */
@Service
@Transactional
public class ExamSittingService {

	/** Letters and digits that cannot be mistaken for one another when read out. */
	private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final QuizLocator locator;

	private final QuizAuthoringService authoring;

	private final QuizRows rows;

	private final ExamSittings sittings;

	private final ExamAccess exams;

	private final SchoolPeople people;

	private final BankAccess banks;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final SecureRandom random = new SecureRandom();

	ExamSittingService(JdbcClient jdbc, AuditLog audit, QuizLocator locator, QuizAuthoringService authoring, QuizRows rows, ExamSittings sittings,
			ExamAccess exams, SchoolPeople people, BankAccess banks, ApplicationEventPublisher events, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.locator = locator;
		this.authoring = authoring;
		this.rows = rows;
		this.sittings = sittings;
		this.exams = exams;
		this.people = people;
		this.banks = banks;
		this.events = events;
		this.clock = clock;
	}

	/** A quiz the caller reached, with its sitting. */
	private record Held(Located quiz, Sitting sitting) {
	}

	// --- the sitting -------------------------------------------------------------------------------------------------------

	/** The flags of one quiz, for those who may read it as graders. Exams switched off is an answer here, not a refusal. */
	@Transactional(readOnly = true)
	public QuizCapabilities capabilities(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.read(user, schoolId, classId, quizId, false);
		if (!this.exams.enabled(schoolId)) {
			return new QuizCapabilities(false, false, false, false);
		}
		boolean scheduled = this.sittings.ofQuiz(quizId, false).isPresent();
		boolean draft = writable(l) && l.quiz().status() == QuizStatus.DRAFT;
		return new QuizCapabilities(true, scheduled, draft && !scheduled && manages(user, l), draft && this.banks.findSchool(user, schoolId).isPresent());
	}

	@Transactional(readOnly = true)
	public SittingDetail get(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Held held = read(user, schoolId, classId, quizId);
		return detail(user, held.quiz(), held.sitting());
	}

	public SittingDetail schedule(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, SittingRequest r) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		this.exams.requireEnabled(schoolId);
		requireManager(user, l);
		if (this.sittings.ofQuiz(quizId, false).isPresent()) {
			throw ApiException.conflict("exam.sitting_exists");
		}
		if (l.quiz().status() != QuizStatus.DRAFT) {
			throw ApiException.conflict("quiz.not_draft");
		}
		requireWindow(r);
		List<String> networks = ExamNetworks.normalize(r.allowedNetworks());
		applyToQuiz(quizId, r);
		// the engine's own publication: freezes the questions, opens the gradebook column, assigns new option ids
		this.authoring.publish(this.locator.find(l.rights(), quizId, true));
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into exam_sittings (id, school_id, class_id, assessment_id, quiz_id, opens_at, closes_at, duration_s, grace_s, ip_allowlist, single_device,
				                           shuffle_questions, shuffle_options, results_release, questions_per_page, created_by)
				values (:id, :school, :class, :assessment, :quiz, :opens, :closes, :duration, :grace,
				        cast(string_to_array(nullif(cast(:networks as text), ''), ',') as cidr[]), :single, :sq, :so, :release, :page, :by)""")
			.param("id", id)
			.param("school", schoolId)
			.param("class", classId)
			.param("assessment", l.assessment().id())
			.param("quiz", quizId)
			.param("opens", Timestamp.from(r.opensAt()))
			.param("closes", Timestamp.from(r.closesAt()))
			.param("duration", r.durationMinutes() * 60)
			.param("grace", (r.graceSeconds() == null) ? 10 : r.graceSeconds())
			.param("networks", String.join(",", networks))
			.param("single", r.singleDevice() == null || r.singleDevice())
			.param("sq", r.shuffleQuestions() == null || r.shuffleQuestions())
			.param("so", r.shuffleOptions() == null || r.shuffleOptions())
			.param("release", release(r).name())
			.param("page", (r.questionsPerPage() == null) ? 5 : r.questionsPerPage())
			.param("by", user.userId())
			.update();
		record(user, "exam.sitting.schedule", schoolId, id, quizId);
		this.events.publishEvent(new ExamSittingChanged(Ids.newId(), schoolId, classId, id, quizId, ExamSittingChanged.Kind.SCHEDULED));
		Held held = read(user, schoolId, classId, quizId);
		return detail(user, held.quiz(), held.sitting());
	}

	/** Replaces the schedule, only before the exam opens. */
	public SittingDetail update(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, SittingRequest r) {
		Held held = manage(user, schoolId, classId, quizId);
		if (!this.clock.instant().isBefore(held.sitting().opensAt())) {
			throw ApiException.conflict("exam.sitting_started");
		}
		requireWindow(r);
		List<String> networks = ExamNetworks.normalize(r.allowedNetworks());
		int widest = this.jdbc.sql("select coalesce(max(extra_time_pct), 0) from exam_accommodations where exam_sitting_id = :id")
			.param("id", held.sitting().id())
			.query(Integer.class)
			.single();
		if (widest > 0) {
			requireRoom(r.opensAt(), r.closesAt(), r.durationMinutes() * 60, widest);
		}
		applyToQuiz(quizId, r);
		this.jdbc.sql("""
				update exam_sittings set opens_at = :opens, closes_at = :closes, duration_s = :duration, grace_s = :grace,
				       ip_allowlist = cast(string_to_array(nullif(cast(:networks as text), ''), ',') as cidr[]), single_device = :single,
				       shuffle_questions = :sq, shuffle_options = :so, results_release = :release, questions_per_page = :page,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("opens", Timestamp.from(r.opensAt()))
			.param("closes", Timestamp.from(r.closesAt()))
			.param("duration", r.durationMinutes() * 60)
			.param("grace", (r.graceSeconds() == null) ? 10 : r.graceSeconds())
			.param("networks", String.join(",", networks))
			.param("single", r.singleDevice() == null || r.singleDevice())
			.param("sq", r.shuffleQuestions() == null || r.shuffleQuestions())
			.param("so", r.shuffleOptions() == null || r.shuffleOptions())
			.param("release", release(r).name())
			.param("page", (r.questionsPerPage() == null) ? 5 : r.questionsPerPage())
			.param("id", held.sitting().id())
			.update();
		record(user, "exam.sitting.update", schoolId, held.sitting().id(), quizId);
		// compared at the database's precision (microseconds): a request with nanoseconds is the same time as the stored one
		if (!sameMoment(held.sitting().opensAt(), r.opensAt()) || !sameMoment(held.sitting().closesAt(), r.closesAt())) {
			this.events.publishEvent(new ExamSittingChanged(Ids.newId(), schoolId, classId, held.sitting().id(), quizId, ExamSittingChanged.Kind.RESCHEDULED));
		}
		Held fresh = read(user, schoolId, classId, quizId);
		return detail(user, fresh.quiz(), fresh.sitting());
	}

	/** Cancels a sitting nobody started: the quiz and its assessment are drafts again. */
	public void cancel(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Held held = manage(user, schoolId, classId, quizId);
		if (this.jdbc.sql("select exists (select 1 from quiz_attempts where quiz_id = :quiz)").param("quiz", quizId).query(Boolean.class).single()) {
			throw ApiException.conflict("exam.has_attempts");
		}
		if (held.quiz().assessment().status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (this.jdbc.sql("select exists (select 1 from assessment_results where assessment_id = :id)")
			.param("id", held.quiz().assessment().id())
			.query(Boolean.class)
			.single()) {
			throw ApiException.conflict("grading.assessment_has_results");
		}
		this.jdbc.sql("update exam_sittings set status = 'CANCELLED', cancelled_at = :at, access_code_hash = null, updated_at = now(), version = version + 1 where id = :id")
			.param("at", Timestamp.from(this.clock.instant()))
			.param("id", held.sitting().id())
			.update();
		this.jdbc.sql("""
				update quizzes set status = 'DRAFT', published_at = null, closed_at = null, answers_released_at = null, opens_at = null, closes_at = null,
				       time_limit_seconds = null, updated_at = now(), version = version + 1 where id = :id""")
			.param("id", quizId)
			.update();
		this.jdbc.sql("update assessments set status = 'DRAFT', max_score = null, updated_at = now(), version = version + 1 where id = :id")
			.param("id", held.quiz().assessment().id())
			.update();
		record(user, "exam.sitting.cancel", schoolId, held.sitting().id(), quizId);
		this.events.publishEvent(new ExamSittingChanged(Ids.newId(), schoolId, classId, held.sitting().id(), quizId, ExamSittingChanged.Kind.CANCELLED));
	}

	// --- the access code ---------------------------------------------------------------------------------------------------

	public AccessCode newAccessCode(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Held held = manage(user, schoolId, classId, quizId);
		requireNotClosed(held);
		StringBuilder code = new StringBuilder();
		for (int i = 0; i < 8; i++) {
			code.append(CODE_ALPHABET.charAt(this.random.nextInt(CODE_ALPHABET.length())));
		}
		this.jdbc.sql("update exam_sittings set access_code_hash = :hash, updated_at = now(), version = version + 1 where id = :id")
			.param("hash", ExamSittings.digest(held.sitting().id(), code.toString()))
			.param("id", held.sitting().id())
			.update();
		record(user, "exam.sitting.access_code.set", schoolId, held.sitting().id(), quizId);
		return new AccessCode(code.substring(0, 4) + "-" + code.substring(4));
	}

	public void removeAccessCode(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Held held = manage(user, schoolId, classId, quizId);
		this.jdbc.sql("update exam_sittings set access_code_hash = null, updated_at = now(), version = version + 1 where id = :id")
			.param("id", held.sitting().id())
			.update();
		record(user, "exam.sitting.access_code.remove", schoolId, held.sitting().id(), quizId);
	}

	/** What a typed code is compared as: upper case, without spaces and hyphens. */
	static String normalizeCode(String code) {
		return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
	}

	// --- accommodations ---------------------------------------------------------------------------------------------------

	/** Read by those who manage the sitting only: a reason is nobody else's business. */
	@Transactional(readOnly = true)
	public List<Accommodation> accommodations(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Held held = read(user, schoolId, classId, quizId);
		requireManager(user, held.quiz());
		record Row(UUID student, int pct, ReasonCode reason) {
		}
		List<Row> found = this.jdbc.sql("select student_id, extra_time_pct, reason_code from exam_accommodations where exam_sitting_id = :id order by student_id")
			.param("id", held.sitting().id())
			.query((rs, i) -> new Row(Rows.uuid(rs, "student_id"), rs.getInt("extra_time_pct"), ReasonCode.valueOf(rs.getString("reason_code"))))
			.list();
		Map<UUID, PersonCard> cards = this.people.cards(found.stream().map(Row::student).toList());
		boolean writable = writable(held.quiz());
		Set<UUID> started = new HashSet<>(this.jdbc.sql("select student_id from quiz_attempts where quiz_id = :quiz").param("quiz", quizId).query(UUID.class).list());
		return found.stream()
			.map((row) -> new Accommodation(row.student(), name(cards, row.student()), row.pct(), row.reason(), writable && !started.contains(row.student())))
			.sorted(Comparator.comparing((Accommodation a) -> (a.studentName() == null) ? "" : a.studentName().toLowerCase(Locale.ROOT))
				.thenComparing(Accommodation::studentId))
			.toList();
	}

	public Accommodation accommodate(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID studentId, AccommodationRequest r) {
		Held held = manage(user, schoolId, classId, quizId);
		requireNotClosed(held);
		Sitting s = held.sitting();
		if (!this.jdbc.sql("select exists (select 1 from class_students where class_id = :class and student_id = :student and status = 'ACTIVE')")
			.param("class", classId)
			.param("student", studentId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.notFound("exam.student_not_in_class");
		}
		requireRoom(s.opensAt(), s.closesAt(), s.durationSeconds(), r.extraTimePct());
		AttemptRow attempt = attemptOf(s, studentId);
		if (attempt != null) {
			if (attempt.status() != QuizModels.AttemptStatus.IN_PROGRESS) {
				throw ApiException.conflict("exam.attempt_closed");
			}
			if (r.extraTimePct() < this.sittings.extraTime(s.id(), studentId)) {
				throw ApiException.conflict("exam.accommodation_in_use");
			}
		}
		this.jdbc.sql("""
				insert into exam_accommodations (id, exam_sitting_id, student_id, school_id, extra_time_pct, reason_code, granted_by)
				values (:id, :sitting, :student, :school, :pct, :reason, :by)
				on conflict (exam_sitting_id, student_id) do update set extra_time_pct = excluded.extra_time_pct, reason_code = excluded.reason_code,
				       granted_by = excluded.granted_by, updated_at = now(), version = exam_accommodations.version + 1""")
			.param("id", Ids.newId())
			.param("sitting", s.id())
			.param("student", studentId)
			.param("school", schoolId)
			.param("pct", r.extraTimePct())
			.param("reason", r.reasonCode().name())
			.param("by", user.userId())
			.update();
		if (attempt != null) {
			this.jdbc.sql("update quiz_attempts set deadline_at = :deadline, updated_at = now(), version = version + 1 where id = :id and status = 'IN_PROGRESS'")
				.param("deadline", Timestamp.from(s.deadline(attempt.startedAt(), r.extraTimePct())))
				.param("id", attempt.id())
				.update();
		}
		// ids only: neither the percentage nor the reason
		this.audit.record(AuditEntry.of("exam.accommodation.set", AuditOutcome.SUCCESS)
			.target("exam_sitting", s.id())
			.school(schoolId)
			.metadata("studentId", studentId.toString()));
		return new Accommodation(studentId, name(this.people.cards(List.of(studentId)), studentId), r.extraTimePct(), r.reasonCode(), attempt == null);
	}

	/** Only before the student starts. */
	public void removeAccommodation(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID studentId) {
		Held held = manage(user, schoolId, classId, quizId);
		if (attemptOf(held.sitting(), studentId) != null) {
			throw ApiException.conflict("exam.accommodation_in_use");
		}
		int removed = this.jdbc.sql("delete from exam_accommodations where exam_sitting_id = :sitting and student_id = :student")
			.param("sitting", held.sitting().id())
			.param("student", studentId)
			.update();
		if (removed > 0) {
			this.audit.record(AuditEntry.of("exam.accommodation.remove", AuditOutcome.SUCCESS)
				.target("exam_sitting", held.sitting().id())
				.school(schoolId)
				.metadata("studentId", studentId.toString()));
		}
	}

	// --- while it runs and after -------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public LiveStatus status(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Held held = read(user, schoolId, classId, quizId);
		QuizRow quiz = held.quiz().quiz();
		Instant now = this.clock.instant();
		Map<UUID, AttemptRow> attempts = new HashMap<>();
		this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz")
			.param("quiz", quizId)
			.query(QuizRows::attempt)
			.list()
			.forEach((a) -> attempts.put(a.studentId(), a));
		Set<UUID> students = new LinkedHashSet<>(this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE'")
			.param("class", classId)
			.query(UUID.class)
			.list());
		students.addAll(attempts.keySet());
		Map<UUID, Integer> answered = new HashMap<>();
		this.jdbc.sql("""
				select a.attempt_id, count(*) as n from quiz_attempt_answers a join quiz_attempts t on t.id = a.attempt_id
				where t.quiz_id = :quiz and a.answer is not null group by a.attempt_id""")
			.param("quiz", quizId)
			.query((rs, i) -> answered.put(Rows.uuid(rs, "attempt_id"), rs.getInt("n")))
			.list();
		Map<UUID, int[]> signals = new HashMap<>();
		this.jdbc.sql("""
				select e.attempt_id, e.event_type, count(*) as n from quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id
				where t.quiz_id = :quiz group by e.attempt_id, e.event_type""")
			.param("quiz", quizId)
			.query((rs, i) -> {
				int[] counts = signals.computeIfAbsent(Rows.uuid(rs, "attempt_id"), (k) -> new int[SignalType.values().length]);
				counts[SignalType.valueOf(rs.getString("event_type")).ordinal()] = rs.getInt("n");
				return 0;
			})
			.list();
		Map<UUID, PersonCard> cards = this.people.cards(students);
		List<StudentStatus> out = new ArrayList<>();
		for (UUID student : students) {
			AttemptRow a = attempts.get(student);
			int[] counts = (a == null) ? new int[SignalType.values().length] : signals.getOrDefault(a.id(), new int[SignalType.values().length]);
			StudentState state = (a == null) ? StudentState.NOT_STARTED : StudentState.valueOf(a.status().name());
			out.add(new StudentStatus(student, name(cards, student), state, (a == null) ? null : a.id(), (a == null) ? null : a.startedAt(),
					(a == null) ? null : a.submittedAt(), (a == null) ? null : a.effectiveDeadline(quiz), (a == null) ? null : a.autoSubmitted(),
					(a == null) ? 0 : answered.getOrDefault(a.id(), 0),
					new SignalCounts(counts[SignalType.FOCUS_LOST.ordinal()], counts[SignalType.OFFLINE.ordinal()], counts[SignalType.DEVICE_CHANGED.ordinal()],
							counts[SignalType.LATE_SUBMIT_REFUSED.ordinal()])));
		}
		out.sort(Comparator.comparing((StudentStatus s) -> (s.studentName() == null) ? "" : s.studentName().toLowerCase(Locale.ROOT))
			.thenComparing(StudentStatus::studentId));
		return new LiveStatus(state(held.sitting(), quiz, now), this.authoring.questionCount(quizId), out, now);
	}

	@Transactional(readOnly = true)
	public Timeline timeline(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID attemptId) {
		read(user, schoolId, classId, quizId);
		UUID student = this.jdbc.sql("select student_id from quiz_attempts where id = :id and quiz_id = :quiz")
			.param("id", attemptId)
			.param("quiz", quizId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("exam.attempt_not_found"));
		List<Signal> signals = this.jdbc.sql("select event_type, occurred_at, client_ts from quiz_attempt_events where attempt_id = :id order by id")
			.param("id", attemptId)
			.query((rs, i) -> new Signal(SignalType.valueOf(rs.getString("event_type")), Rows.instant(rs, "occurred_at"), Rows.instant(rs, "client_ts")))
			.list();
		return new Timeline(attemptId, student, signals);
	}

	/** Essays waiting for points and short texts the machine did not accept, of handed-in attempts. No text of an answer. */
	@Transactional(readOnly = true)
	public List<GradingItem> gradingQueue(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		read(user, schoolId, classId, quizId);
		record Row(UUID attempt, UUID student, UUID question, QuestionType type, boolean needs, int version) {
		}
		List<Row> found = this.jdbc.sql("""
				select t.id as attempt_id, t.student_id, qq.id as question_id, qq.question_type, ans.points_awarded is null as needs, t.version
				from quiz_attempts t join quiz_attempt_answers ans on ans.attempt_id = t.id join quiz_questions qq on qq.id = ans.question_id
				where t.quiz_id = :quiz and t.status <> 'IN_PROGRESS'
				  and (ans.points_awarded is null
				    or (qq.question_type = 'SHORT_TEXT' and ans.answer is not null and ans.points_awarded = 0 and ans.graded_at is null))
				order by qq.sort_order, t.started_at, t.id limit 2000""")
			.param("quiz", quizId)
			.query((rs, i) -> new Row(Rows.uuid(rs, "attempt_id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "question_id"), QuizRows.type(rs),
					rs.getBoolean("needs"), rs.getInt("version")))
			.list();
		Map<UUID, PersonCard> cards = this.people.cards(found.stream().map(Row::student).distinct().toList());
		return found.stream()
			.map((r) -> new GradingItem(r.attempt(), r.student(), name(cards, r.student()), r.question(), r.type(), r.needs(), r.version()))
			.toList();
	}

	// --- internals ----------------------------------------------------------------------------------------------------------

	private Held read(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.read(user, schoolId, classId, quizId, false);
		this.exams.requireEnabled(schoolId);
		Sitting sitting = this.sittings.ofQuiz(quizId, false).orElseThrow(() -> ApiException.notFound("exam.sitting_not_found"));
		return new Held(l, sitting);
	}

	/** For a change: the gradebook's write rights, the exam switch, a manager of the sitting, the sitting locked. */
	private Held manage(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		this.exams.requireEnabled(schoolId);
		requireManager(user, l);
		Sitting sitting = this.sittings.ofQuiz(quizId, true).orElseThrow(() -> ApiException.notFound("exam.sitting_not_found"));
		return new Held(l, sitting);
	}

	/** What {@link QuizLocator#write} requires beyond reading, as an answer. */
	private static boolean writable(Located l) {
		return l.rights().canWrite(l.assessment().subjectId()) && !l.rights().ref().archived();
	}

	private boolean manages(CurrentUser user, Located l) {
		return this.exams.managesSitting(user, l.rights().ref().schoolId(), l.rights().ref().id(), l.quiz().createdBy());
	}

	private void requireManager(CurrentUser user, Located l) {
		if (!manages(user, l)) {
			throw ApiException.forbidden("exam.not_allowed");
		}
	}

	private void requireNotClosed(Held held) {
		if (state(held.sitting(), held.quiz().quiz(), this.clock.instant()) == ExamState.CLOSED) {
			throw ApiException.conflict("exam.closed");
		}
	}

	private void requireWindow(SittingRequest r) {
		if (!r.closesAt().isAfter(r.opensAt()) || !r.closesAt().isAfter(this.clock.instant())
				|| Duration.between(r.opensAt(), r.closesAt()).compareTo(Duration.ofDays(31)) > 0) {
			throw ApiException.badRequest("exam.window_invalid");
		}
	}

	/** The window must be able to hold the extra time, or it would silently be lost at the closing time. */
	private static void requireRoom(Instant opens, Instant closes, int durationSeconds, int extraTimePct) {
		long needed = (long) durationSeconds * (100 + extraTimePct) / 100;
		if (Duration.between(opens, closes).getSeconds() < needed) {
			throw ApiException.conflict("exam.accommodation_window");
		}
	}

	private static ResultsRelease release(SittingRequest r) {
		return (r.resultsRelease() == null) ? ResultsRelease.MANUAL : r.resultsRelease();
	}

	/** The quiz carries the window, the limit, one attempt, the shuffles and the release rule the engine already enforces. */
	private void applyToQuiz(UUID quizId, SittingRequest r) {
		AnswersRelease release = switch (release(r)) {
			case NEVER -> AnswersRelease.NEVER;
			case MANUAL -> AnswersRelease.MANUAL;
			case AFTER_CLOSE -> AnswersRelease.AT_CLOSE;
		};
		this.jdbc.sql("""
				update quizzes set opens_at = :opens, closes_at = :closes, time_limit_seconds = :limit, attempts_allowed = 1, shuffle_questions = :sq,
				       shuffle_options = :so, answers_release = :release, updated_at = now(), version = version + 1 where id = :id""")
			.param("opens", Timestamp.from(r.opensAt()))
			.param("closes", Timestamp.from(r.closesAt()))
			.param("limit", r.durationMinutes() * 60)
			.param("sq", r.shuffleQuestions() == null || r.shuffleQuestions())
			.param("so", r.shuffleOptions() == null || r.shuffleOptions())
			.param("release", release.name())
			.param("id", quizId)
			.update();
	}

	private AttemptRow attemptOf(Sitting s, UUID studentId) {
		return this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz and t.student_id = :student for update")
			.param("quiz", s.quizId())
			.param("student", studentId)
			.query(QuizRows::attempt)
			.optional()
			.orElse(null);
	}

	static ExamState state(Sitting s, QuizRow quiz, Instant now) {
		if (quiz.closed(now) || !now.isBefore(s.closesAt())) {
			return ExamState.CLOSED;
		}
		return now.isBefore(s.opensAt()) ? ExamState.SCHEDULED : ExamState.OPEN;
	}

	private SittingDetail detail(CurrentUser user, Located l, Sitting s) {
		QuizRow quiz = this.rows.quiz(s.quizId(), false).orElseThrow();
		return new SittingDetail(s.id(), s.quizId(), s.assessmentId(), s.classId(), s.opensAt(), s.closesAt(), s.durationSeconds() / 60, s.graceSeconds(),
				s.singleDevice(), s.shuffleQuestions(), s.shuffleOptions(), s.resultsRelease(), s.questionsPerPage(), s.networks(), s.accessCodeHash() != null,
				state(s, quiz, this.clock.instant()), this.authoring.zone(s.schoolId(), l.rights().ref().campusId()).getId(), manages(user, l), s.version());
	}

	private static String name(Map<UUID, PersonCard> cards, UUID id) {
		PersonCard card = cards.get(id);
		return (card != null) ? card.displayName() : null;
	}

	private void record(CurrentUser user, String action, UUID schoolId, UUID sittingId, UUID quizId) {
		this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS).target("exam_sitting", sittingId).school(schoolId).metadata("quizId", quizId.toString()));
	}

	private static boolean sameMoment(Instant stored, Instant requested) {
		return stored.truncatedTo(ChronoUnit.MICROS).equals(requested.truncatedTo(ChronoUnit.MICROS));
	}

}
