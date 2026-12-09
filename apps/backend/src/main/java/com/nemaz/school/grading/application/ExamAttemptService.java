package com.nemaz.school.grading.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import com.nemaz.school.common.web.ClientAddresses;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.grading.application.ExamModels.SignalType;
import com.nemaz.school.grading.application.ExamPaperModels.ExamCard;
import com.nemaz.school.grading.application.ExamPaperModels.ExamMyAttempt;
import com.nemaz.school.grading.application.ExamPaperModels.ExamPage;
import com.nemaz.school.grading.application.ExamPaperModels.ExamPageRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSaveRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSaved;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSession;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSignalEntry;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSignalsRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamStartRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamState;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSubmitRequest;
import com.nemaz.school.grading.application.ExamSittings.Sitting;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAttemptStatus;
import com.nemaz.school.grading.application.QuizPaperModels.PaperQuestion;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSavedAnswer;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a student does with an online exam (M42): sees it in a list, starts or resumes the one attempt, reads the paper one question
 * set at a time, saves, hands in and reports signals. <b>Like the quiz door, everything is read through {@link QuizPaperQueries} and
 * returned as paper records: this class never reads a solution, a verdict or points.</b>
 * <ul>
 * <li><b>Only the student themself</b>, ACTIVE in the school and in the sitting's class; anything else is 404.</li>
 * <li><b>Before the sitting opens there is no paper:</b> the paper needs an attempt, and an attempt can only start inside the
 * window.</li>
 * <li><b>The server's clock decides.</b> The deadline is computed at the start from the duration, the student's extra time and the
 * closing time. A save or submit after it (plus the sitting's grace) is 409 {@code exam.attempt_closed}, recorded as a signal, and
 * the attempt ends at its deadline with what was saved ({@code noRollbackFor} commits that).</li>
 * <li><b>Where and on what:</b> the optional network allowlist is checked on every request that reads the paper or writes; the
 * access code to start and to move to another device (guessing limited, failing closed); with {@code singleDevice} the attempt is
 * bound to the last device that started it and the others are refused, each move recorded as {@code DEVICE_CHANGED}.</li>
 * <li><b>Replays are harmless:</b> a save carries a sequence; an older one changes nothing.</li>
 * <li>Signals are recorded, never judged.</li>
 * </ul>
 * Answers, access codes and device keys never go to a log, an audit entry or an event.
 */
@Service
public class ExamAttemptService {

	private static final int PAGE = 50;

	private static final int CODE_FAILURES = 10;

	private static final Duration CODE_WINDOW = Duration.ofMinutes(10);

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final ExamAccess exams;

	private final ExamSittings sittings;

	private final QuizRows rows;

	private final QuizPaperQueries paper;

	private final QuizAnswerWriter writer;

	private final QuizAttemptFinalizer finalizer;

	private final RateLimiter limiter;

	private final Clock clock;

	ExamAttemptService(JdbcClient jdbc, AuditLog audit, GradingAccess access, ExamAccess exams, ExamSittings sittings, QuizRows rows, QuizPaperQueries paper,
			QuizAnswerWriter writer, QuizAttemptFinalizer finalizer, RateLimiter limiter, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.exams = exams;
		this.sittings = sittings;
		this.rows = rows;
		this.paper = paper;
		this.writer = writer;
		this.finalizer = finalizer;
		this.limiter = limiter;
		this.clock = clock;
	}

	/** The sitting the caller sits and its quiz. */
	private record Seat(Sitting sitting, QuizRow quiz) {
	}

	/** The attempt's binding, which {@link AttemptRow} does not carry. */
	private record Binding(String deviceHash, int lastSequence) {
	}

	// --- the list ---------------------------------------------------------------------------------------------------------------

	/** Which sittings are the caller's own (params school, me), over {@code exam_sittings es} and {@code quizzes q}. */
	private static final String MINE = "es.school_id = :school and es.status = 'SCHEDULED' and q.status = 'PUBLISHED' and exists (select 1 from class_students cs "
			+ "where cs.class_id = es.class_id and cs.student_id = :me and cs.status = 'ACTIVE')";

	/** Whether {@link #cards} would answer with at least one exam; false where it would refuse. */
	@Transactional(readOnly = true)
	public boolean hasExams(CurrentUser user, UUID schoolId) {
		return this.access.isActiveStudent(schoolId, user.userId()) && this.exams.enabled(schoolId)
				&& this.jdbc.sql("select exists (select 1 from exam_sittings es join quizzes q on q.id = es.quiz_id where " + MINE + ")")
					.param("school", schoolId)
					.param("me", user.userId())
					.query(Boolean.class)
					.single();
	}

	@Transactional(readOnly = true)
	public CursorPage<ExamCard> cards(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		if (!this.access.isActiveStudent(schoolId, user.userId())) {
			throw ApiException.notFound("exam.sitting_not_found");
		}
		this.exams.requireEnabled(schoolId);
		int size = Math.min(Cursors.clampLimit(limit), PAGE);
		StringBuilder sql = new StringBuilder("select " + ExamSittings.COLUMNS + ", q.title, a.subject_id, s.name as subject_name, "
				+ "coalesce(c.timezone, sc.timezone) as zone, ac.extra_time_pct, t.status as attempt_status, t.deadline_at as attempt_deadline, q.closed_at "
				+ "from exam_sittings es join quizzes q on q.id = es.quiz_id join assessments a on a.id = es.assessment_id "
				+ "join schools sc on sc.id = es.school_id join classes cl on cl.id = es.class_id "
				+ "left join campuses c on c.id = cl.campus_id and c.school_id = es.school_id left join subjects s on s.id = a.subject_id "
				+ "left join exam_accommodations ac on ac.exam_sitting_id = es.id and ac.student_id = :me "
				+ "left join quiz_attempts t on t.quiz_id = es.quiz_id and t.student_id = :me "
				+ "where " + MINE);
		Map<String, Object> params = new HashMap<>();
		params.put("school", schoolId);
		params.put("me", user.userId());
		if (cursor != null) {
			sql.append(" and es.id < :after");
			params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
		}
		sql.append(" order by es.id desc limit :n");
		params.put("n", size + 1);
		Instant now = this.clock.instant();
		List<ExamCard> out = this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> {
			Sitting s = ExamSittings.sitting(rs, i);
			boolean closedEarly = rs.getTimestamp("closed_at") != null;
			ExamState state = (closedEarly || !now.isBefore(s.closesAt())) ? ExamState.CLOSED : now.isBefore(s.opensAt()) ? ExamState.SCHEDULED : ExamState.OPEN;
			String status = rs.getString("attempt_status");
			Instant deadline = Rows.instant(rs, "attempt_deadline");
			ExamMyAttempt mine = (status == null) ? ExamMyAttempt.NOT_STARTED
					: (status.equals("IN_PROGRESS") && state != ExamState.CLOSED && (deadline == null || now.isBefore(deadline))) ? ExamMyAttempt.IN_PROGRESS
							: ExamMyAttempt.SUBMITTED;
			Integer extra = Rows.integer(rs, "extra_time_pct");
			int minutes = (int) ((s.secondsWith((extra == null) ? 0 : extra) + 59) / 60);
			boolean canStart = state == ExamState.OPEN && mine != ExamMyAttempt.SUBMITTED;
			return new ExamCard(s.id(), s.quizId(), s.classId(), Rows.uuid(rs, "subject_id"), rs.getString("subject_name"), rs.getString("title"), state,
					s.opensAt(), s.closesAt(), minutes, s.accessCodeHash() != null, s.singleDevice(), mine, canStart, rs.getString("zone"), now);
		}).list();
		return CursorPage.fromOverfetch(out, size, (c) -> Cursors.encode(c.sittingId().toString()));
	}

	// --- starting and resuming -----------------------------------------------------------------------------------------------

	@Transactional(noRollbackFor = ApiException.class)
	public ExamSession start(CurrentUser user, UUID schoolId, UUID sittingId, ExamStartRequest request) {
		Seat seat = seat(user, schoolId, sittingId);
		Sitting s = seat.sitting();
		QuizRow quiz = seat.quiz();
		requireNetwork(s);
		AdvisoryLocks.acquire(this.jdbc, "quiz-attempt:" + s.quizId() + ":" + user.userId());
		Instant now = this.clock.instant();
		AttemptRow attempt = find(user, s, true);
		requireNamed(attempt, request.attemptId());
		if (attempt != null) {
			attempt = endIfOver(attempt, seat, now);
			if (attempt.status() != AttemptStatus.IN_PROGRESS) {
				throw ApiException.conflict("exam.attempt_closed");
			}
		}
		else {
			if (now.isBefore(s.opensAt())) {
				throw ApiException.conflict("exam.not_open_yet");
			}
			if (quiz.closed(now) || !now.isBefore(s.closesAt())) {
				throw ApiException.conflict("exam.closed");
			}
		}
		String device = ExamSittings.digest(s.id(), request.deviceKey());
		boolean sameDevice = attempt != null && device.equals(binding(attempt.id()).deviceHash());
		if (!sameDevice) {
			requireCode(user, s, request.accessCode());
		}
		if (attempt == null) {
			int extra = this.sittings.extraTime(s.id(), user.userId());
			UUID id = Ids.newId();
			this.jdbc.sql("""
					insert into quiz_attempts (id, school_id, quiz_id, student_id, context_type, assessment_id, attempt_number, status, shuffle_seed, started_at,
					                           deadline_at, exam_sitting_id, device_hash)
					values (:id, :school, :quiz, :student, 'ASSESSMENT', :assessment, 1, 'IN_PROGRESS', :seed, :now, :deadline, :sitting, :device)""")
				.param("id", id)
				.param("school", schoolId)
				.param("quiz", s.quizId())
				.param("student", user.userId())
				.param("assessment", s.assessmentId())
				.param("seed", ThreadLocalRandom.current().nextInt())
				.param("now", Timestamp.from(now))
				.param("deadline", Timestamp.from(s.deadline(now, extra)))
				.param("sitting", s.id())
				.param("device", device)
				.update();
			this.audit.record(AuditEntry.of("exam.attempt.start", AuditOutcome.SUCCESS)
				.target("quiz_attempt", id)
				.school(schoolId)
				.metadata("sittingId", s.id().toString()));
			attempt = this.rows.attempt(id, false).orElseThrow();
		}
		else if (!sameDevice) {
			this.jdbc.sql("update quiz_attempts set device_hash = :device, updated_at = now(), version = version + 1 where id = :id")
				.param("device", device)
				.param("id", attempt.id())
				.update();
			if (s.singleDevice()) {
				this.sittings.signal(attempt.id(), schoolId, SignalType.DEVICE_CHANGED, now, null);
				this.audit.record(AuditEntry.of("exam.attempt.device_changed", AuditOutcome.SUCCESS)
					.target("quiz_attempt", attempt.id())
					.school(schoolId)
					.metadata("sittingId", s.id().toString()));
			}
			attempt = this.rows.attempt(attempt.id(), false).orElseThrow();
		}
		return session(seat, attempt);
	}

	// --- the paper --------------------------------------------------------------------------------------------------------------

	@Transactional(noRollbackFor = ApiException.class)
	public ExamPage page(CurrentUser user, UUID schoolId, UUID sittingId, ExamPageRequest request) {
		Seat seat = seat(user, schoolId, sittingId);
		Sitting s = seat.sitting();
		requireNetwork(s);
		AttemptRow attempt = own(user, s, null);
		requireDevice(s, attempt, request.deviceKey());
		Instant now = this.clock.instant();
		if (endIfOver(attempt, seat, now).status() != AttemptStatus.IN_PROGRESS) {
			throw ApiException.conflict("exam.attempt_closed");
		}
		List<PaperQuestion> all = this.paper.paper(seat.quiz(), attempt);
		int pages = pages(all.size(), s.questionsPerPage());
		if (request.page() >= pages) {
			throw ApiException.badRequest("exam.page_invalid");
		}
		int from = request.page() * s.questionsPerPage();
		List<PaperQuestion> questions = all.subList(from, Math.min(all.size(), from + s.questionsPerPage()));
		Set<UUID> onPage = new HashSet<>();
		questions.forEach((q) -> onPage.add(q.id()));
		List<PaperSavedAnswer> answers = this.paper.saved(attempt.id()).stream().filter((a) -> onPage.contains(a.questionId())).toList();
		return new ExamPage(attempt.id(), request.page(), pages, questions, answers, attempt.effectiveDeadline(seat.quiz()), now);
	}

	// --- saving and handing in ------------------------------------------------------------------------------------------

	@Transactional(noRollbackFor = ApiException.class)
	public ExamSaved save(CurrentUser user, UUID schoolId, UUID sittingId, ExamSaveRequest request) {
		Seat seat = seat(user, schoolId, sittingId);
		Sitting s = seat.sitting();
		requireNetwork(s);
		AttemptRow attempt = own(user, s, request.attemptId());
		requireDevice(s, attempt, request.deviceKey());
		Instant now = this.clock.instant();
		requireOpen(attempt, seat, now);
		int last = binding(attempt.id()).lastSequence();
		if (request.sequence() <= last) {
			return new ExamSaved(0, true, last, now, attempt.effectiveDeadline(seat.quiz()));
		}
		int saved = this.writer.write(s.quizId(), attempt.id(), schoolId, request.answers(), now);
		this.jdbc.sql("update quiz_attempts set last_save_seq = :seq, updated_at = now(), version = version + 1 where id = :id")
			.param("seq", request.sequence())
			.param("id", attempt.id())
			.update();
		return new ExamSaved(saved, false, request.sequence(), now, attempt.effectiveDeadline(seat.quiz()));
	}

	@Transactional(noRollbackFor = ApiException.class)
	public ExamSession submit(CurrentUser user, UUID schoolId, UUID sittingId, ExamSubmitRequest request) {
		Seat seat = seat(user, schoolId, sittingId);
		AttemptRow attempt = own(user, seat.sitting(), request.attemptId());
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			return session(seat, attempt);
		}
		requireNetwork(seat.sitting());
		requireDevice(seat.sitting(), attempt, request.deviceKey());
		Instant now = this.clock.instant();
		requireOpen(attempt, seat, now);
		AttemptRow done = this.finalizer.finish(attempt, seat.quiz(), now, false);
		return session(seat, done);
	}

	@Transactional
	public void signals(CurrentUser user, UUID schoolId, UUID sittingId, ExamSignalsRequest request) {
		Seat seat = seat(user, schoolId, sittingId);
		AttemptRow attempt = own(user, seat.sitting(), request.attemptId());
		requireDevice(seat.sitting(), attempt, request.deviceKey());
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			return;
		}
		Instant now = this.clock.instant();
		for (ExamSignalEntry e : request.signals()) {
			// a device clock far from ours says nothing: it is not kept
			Instant client = (e.clientTime() != null && Duration.between(e.clientTime(), now).abs().compareTo(Duration.ofDays(1)) < 0) ? e.clientTime() : null;
			this.sittings.signal(attempt.id(), schoolId, SignalType.valueOf(e.type().name()), now, client);
		}
	}

	// --- the gates ----------------------------------------------------------------------------------------------------------

	/** An exam the caller sits: an ACTIVE student of the school and of its class, scheduled and published; then the switches. */
	private Seat seat(CurrentUser user, UUID schoolId, UUID sittingId) {
		if (!this.access.isActiveStudent(schoolId, user.userId())) {
			throw ApiException.notFound("exam.sitting_not_found");
		}
		Sitting sitting = this.jdbc.sql("select " + ExamSittings.COLUMNS + " from exam_sittings es join quizzes q on q.id = es.quiz_id "
				+ "where es.id = :id and es.school_id = :school and es.status = 'SCHEDULED' and q.status = 'PUBLISHED' and exists (select 1 from class_students cs "
				+ "where cs.class_id = es.class_id and cs.student_id = :me and cs.status = 'ACTIVE')")
			.param("id", sittingId)
			.param("school", schoolId)
			.param("me", user.userId())
			.query(ExamSittings::sitting)
			.optional()
			.orElseThrow(() -> ApiException.notFound("exam.sitting_not_found"));
		this.exams.requireEnabled(schoolId);
		return new Seat(sitting, this.rows.quiz(sitting.quizId(), false).orElseThrow());
	}

	/** Fails closed: with an allowlist, an address we cannot read is outside it. */
	private void requireNetwork(Sitting s) {
		if (s.networks().isEmpty()) {
			return;
		}
		String ip = ClientRequests.ip();
		String address = (ip == null) ? null : ClientAddresses.normalize(ip.toLowerCase(java.util.Locale.ROOT));
		boolean inside = address != null && this.jdbc.sql("select exists (select 1 from exam_sittings where id = :id and cast(:ip as inet) <<= any (ip_allowlist))")
			.param("id", s.id())
			.param("ip", address)
			.query(Boolean.class)
			.single();
		if (!inside) {
			throw ApiException.forbidden("exam.network_not_allowed");
		}
	}

	/** Wrong codes are counted per student and sitting and then refused for a while; the limit fails closed. */
	private void requireCode(CurrentUser user, Sitting s, String given) {
		if (s.accessCodeHash() == null) {
			return;
		}
		if (given == null || given.isBlank()) {
			throw ApiException.forbidden("exam.access_code_invalid");
		}
		String key = user.userId() + ":" + s.id();
		this.limiter.check("exam-access-code", key, CODE_FAILURES, CODE_WINDOW, "exam.access_code_rate_limited", RateLimiter.FailureMode.CLOSED);
		String digest = ExamSittings.digest(s.id(), ExamSittingService.normalizeCode(given));
		if (!MessageDigest.isEqual(digest.getBytes(StandardCharsets.US_ASCII), s.accessCodeHash().getBytes(StandardCharsets.US_ASCII))) {
			this.limiter.consume("exam-access-code", key, CODE_FAILURES, CODE_WINDOW, "exam.access_code_rate_limited", RateLimiter.FailureMode.CLOSED);
			throw ApiException.forbidden("exam.access_code_invalid");
		}
	}

	private void requireDevice(Sitting s, AttemptRow attempt, String deviceKey) {
		if (s.singleDevice() && !ExamSittings.digest(s.id(), deviceKey).equals(binding(attempt.id()).deviceHash())) {
			throw ApiException.conflict("exam.device_changed");
		}
	}

	/** The attempt must still take answers; past the deadline and grace it is ended there, the refusal is recorded and committed. */
	private void requireOpen(AttemptRow attempt, Seat seat, Instant now) {
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			if (attempt.autoSubmitted()) {
				this.sittings.signal(attempt.id(), attempt.schoolId(), SignalType.LATE_SUBMIT_REFUSED, now, null);
			}
			throw ApiException.conflict("exam.attempt_closed");
		}
		AttemptRow after = endIfOver(attempt, seat, now);
		if (after.status() != AttemptStatus.IN_PROGRESS) {
			this.sittings.signal(attempt.id(), attempt.schoolId(), SignalType.LATE_SUBMIT_REFUSED, now, null);
			throw ApiException.conflict("exam.attempt_closed");
		}
	}

	private AttemptRow endIfOver(AttemptRow attempt, Seat seat, Instant now) {
		if (attempt.status() != AttemptStatus.IN_PROGRESS) {
			return attempt;
		}
		Instant deadline = attempt.effectiveDeadline(seat.quiz());
		if (deadline != null && now.isAfter(deadline.plusSeconds(seat.sitting().graceSeconds()))) {
			return this.finalizer.finish(attempt, seat.quiz(), deadline.isBefore(attempt.startedAt()) ? attempt.startedAt() : deadline, true);
		}
		return attempt;
	}

	private AttemptRow find(CurrentUser user, Sitting s, boolean lock) {
		return this.jdbc.sql("select " + QuizRows.ATTEMPT_COLUMNS + " from quiz_attempts t where t.quiz_id = :quiz and t.student_id = :student"
				+ (lock ? " for update" : ""))
			.param("quiz", s.quizId())
			.param("student", user.userId())
			.query(QuizRows::attempt)
			.optional()
			.orElse(null);
	}

	/**
	 * A request that names the attempt its screen shows is only for that attempt of the caller: a screen left over from another
	 * sign-in on the same browser reads and writes nothing. Checked before anything is changed.
	 */
	private static void requireNamed(AttemptRow attempt, UUID named) {
		if (named != null && (attempt == null || !attempt.id().equals(named))) {
			throw ApiException.conflict("exam.attempt_changed");
		}
	}

	/** The caller's own attempt at this sitting, locked; {@code named} is the attempt the request says it is about, or null. */
	private AttemptRow own(CurrentUser user, Sitting s, UUID named) {
		AttemptRow attempt = find(user, s, true);
		requireNamed(attempt, named);
		if (attempt == null) {
			throw ApiException.notFound("exam.attempt_not_found");
		}
		return attempt;
	}

	private Binding binding(UUID attemptId) {
		return this.jdbc.sql("select device_hash, last_save_seq from quiz_attempts where id = :id")
			.param("id", attemptId)
			.query((rs, i) -> new Binding(rs.getString("device_hash"), rs.getInt("last_save_seq")))
			.single();
	}

	private static int pages(int questions, int perPage) {
		return (questions + perPage - 1) / perPage;
	}

	private ExamSession session(Seat seat, AttemptRow attempt) {
		QuizRow quiz = seat.quiz();
		boolean open = attempt.status() == AttemptStatus.IN_PROGRESS;
		int count = this.jdbc.sql("select count(*) from quiz_questions where quiz_id = :quiz").param("quiz", quiz.id()).query(Integer.class).single();
		int answered = this.jdbc.sql("select count(*) from quiz_attempt_answers where attempt_id = :id and answer is not null")
			.param("id", attempt.id())
			.query(Integer.class)
			.single();
		return new ExamSession(seat.sitting().id(), quiz.id(), attempt.id(), quiz.title(), open ? quiz.instructions() : null,
				open ? PaperAttemptStatus.IN_PROGRESS : PaperAttemptStatus.SUBMITTED, attempt.startedAt(), attempt.effectiveDeadline(quiz), this.clock.instant(),
				attempt.submittedAt(), open ? null : attempt.autoSubmitted(), count, answered, pages(count, seat.sitting().questionsPerPage()),
				seat.sitting().questionsPerPage(), binding(attempt.id()).lastSequence());
	}

}
