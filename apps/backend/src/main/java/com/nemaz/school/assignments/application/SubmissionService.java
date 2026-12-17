package com.nemaz.school.assignments.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentGradeChange;
import com.nemaz.school.assignments.AssignmentReturned;
import com.nemaz.school.assignments.application.AssignmentAccess.Acting;
import com.nemaz.school.assignments.application.AssignmentAccess.Relation;
import com.nemaz.school.assignments.application.EffectiveDeadlines.Deadline;
import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentModels.MarkStatus;
import com.nemaz.school.assignments.application.AssignmentModels.ReviewAction;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionMode;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionRosterEntry;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionReviewRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionStatus;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionType;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionUpdateRequest;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionView;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
import com.nemaz.school.assignments.application.AssignmentRows.SubmissionRow;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handing in work and reviewing it (plan M17 steps 2 and 3). A student, or a guardian helping a child (an ACTIVE, unrestricted link
 * that allows academics), writes a DRAFT and submits it; the teacher returns it with feedback, asks for a resubmission, or marks a
 * student who handed nothing in as MISSING or EXCUSED.
 *
 * <p>
 * <b>Idempotent by {@code clientOpId}:</b> creating an attempt twice with the same id returns the attempt that already exists, before
 * any other rule is applied, so a retry of an offline submission always gets its answer. Everything is decided by the server's clock
 * (device time never decides lateness). The writers of one (assignment, student) pair are serialized by an advisory lock. Text,
 * feedback and files never reach the audit log, an event or a notification.
 */
@Service
public class SubmissionService {

	static final int PER_DAY = 200;

	private final JdbcClient jdbc;

	private final AssignmentAccess access;

	private final AssignmentQueries assignments;

	private final SubmissionQueries queries;

	private final AssignmentFiles files;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	private final EffectiveDeadlines deadlines;

	private final GradebookFlow gradebook;

	SubmissionService(JdbcClient jdbc, AssignmentAccess access, AssignmentQueries assignments, SubmissionQueries queries,
			AssignmentFiles files, AuditLog audit, ApplicationEventPublisher events, RateLimiter limiter, Clock clock,
			EffectiveDeadlines deadlines, GradebookFlow gradebook) {
		this.gradebook = gradebook;
		this.deadlines = deadlines;
		this.jdbc = jdbc;
		this.access = access;
		this.assignments = assignments;
		this.queries = queries;
		this.files = files;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
	}

	// --- create ---------------------------------------------------------------------------------

	@Transactional
	public SubmissionView create(CurrentUser user, UUID schoolId, UUID assignmentId, SubmissionRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.require(user, schoolId, assignmentId);
		UUID student = (r.studentId() != null) ? r.studentId() : user.userId();
		Relation relation = this.access.relationTo(user, schoolId, student);
		if (relation == Relation.NONE || !this.access.addressedTo(a.id(), student)) {
			throw ApiException.forbidden("assignments.not_allowed");
		}
		// a group's shared work is written by its members themselves: a guardian does not read it, so does not write it either
		if (a.groupWork() && relation != Relation.SELF) {
			throw ApiException.forbidden("assignments.not_allowed");
		}
		if (!this.access.schoolActive(schoolId)) {
			throw ApiException.forbidden("assignments.school_inactive");
		}
		// a group assignment: the work belongs to the student's group (a student outside every group cannot hand in), and a person who
		// was taken out of the group is no longer answered, not even for a replay
		UUID group = null;
		if (a.groupWork()) {
			group = this.access.groupOf(a.id(), student).orElseThrow(() -> ApiException.conflict("assignments.no_group"));
		}
		if (r.groupId() != null && !r.groupId().equals(group)) {
			throw ApiException.conflict("assignments.group_mismatch");
		}
		lockOwner(a.id(), student, group);
		Optional<SubmissionRow> replay = (group != null) ? this.queries.byOpOfGroup(a.id(), group, r.clientOpId())
				: this.queries.byOp(a.id(), student, r.clientOpId());
		if (replay.isPresent()) {
			return this.queries.view(user, a, replay.get());
		}
		this.limiter.consume("assignment-submit", user.userId().toString(), PER_DAY, Duration.ofDays(1), "assignments.rate_limited",
				RateLimiter.FailureMode.OPEN);
		Instant now = this.clock.instant();
		Deadline deadline = deadlineOf(a, student, group);
		requireOpen(a, deadline, now);
		SubmissionRow latest = ((group != null) ? this.queries.latestOfGroup(a.id(), group) : this.queries.latest(a.id(), student)).orElse(null);
		int attempt = nextAttempt(a, latest);
		String text = text(r.textContent());
		List<UUID> mediaIds = (r.mediaIds() == null) ? List.of() : r.mediaIds();
		checkContent(a, text, mediaIds);
		boolean submit = r.mode() == SubmissionMode.SUBMIT;
		if (submit) {
			requireContent(text, mediaIds.size());
		}
		boolean late = submit && deadline.dueAt() != null && now.isAfter(deadline.dueAt());
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into assignment_submissions (id, assignment_id, school_id, student_id, group_id, attempt_number, status, is_late, text_content,
				  created_by, submitted_by, submitted_at, client_op_id)
				values (:id, :a, :school, :student, :group, :attempt, :status, :late, :text, :user, :submittedBy, :submittedAt, :op)""")
			.param("id", id)
			.param("a", a.id())
			.param("school", schoolId)
			.param("student", (group == null) ? student : null)
			.param("group", group)
			.param("attempt", attempt)
			.param("status", submit ? "SUBMITTED" : "DRAFT")
			.param("late", late)
			.param("text", text)
			.param("user", user.userId())
			.param("submittedBy", submit ? user.userId() : null)
			.param("submittedAt", submit ? Timestamp.from(now) : null)
			.param("op", r.clientOpId())
			.update();
		this.files.attach(Owner.SUBMISSION, user, schoolId, id, mediaIds, AssignmentFiles.kindsOf(a.submissionTypes()));
		if (group != null) {
			contribute(id, schoolId, student, relation == Relation.GUARDIAN, submit ? "SUBMIT" : "CREATE", 0);
		}
		this.audit.record(AuditEntry.of(submit ? "assignment.submission.submit" : "assignment.submission.create", AuditOutcome.SUCCESS)
			.target("assignment_submission", id)
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("group", group != null)
			.metadata("attempt", attempt)
			.metadata("late", late)
			.metadata("byRole", relation.name())
			.metadata("files", mediaIds.size()));
		return this.queries.view(user, a, this.queries.raw(id).orElseThrow());
	}

	/** The number of the next attempt, or the reason there is none. */
	private static int nextAttempt(AssignmentRow a, SubmissionRow latest) {
		if (latest == null) {
			return 1;
		}
		return switch (latest.status()) {
			case DRAFT -> throw ApiException.conflict("assignments.attempt_in_progress");
			case SUBMITTED -> throw ApiException.conflict("assignments.already_submitted");
			case RETURNED -> throw ApiException.conflict("assignments.attempt_closed");
			case EXCUSED, MISSING -> throw ApiException.conflict("assignments.marked_by_teacher");
			case RESUBMIT_REQUESTED -> {
				if (latest.attemptNumber() >= a.maxAttempts()) {
					throw ApiException.conflict("assignments.no_attempts_left");
				}
				yield latest.attemptNumber() + 1;
			}
		};
	}

	// --- edit and submit a draft -----------------------------------------------------------------

	@Transactional
	public SubmissionView update(CurrentUser user, UUID schoolId, UUID assignmentId, UUID submissionId, SubmissionUpdateRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.require(user, schoolId, assignmentId);
		SubmissionRow seen = this.queries.find(user, a, submissionId).orElseThrow(() -> ApiException.notFound("assignments.submission_not_found"));
		Acting actor = requireWriter(user, seen);
		lockOwner(a.id(), seen.studentId(), seen.groupId());
		SubmissionRow s = this.queries.raw(submissionId).orElseThrow();
		if (s.status() != SubmissionStatus.DRAFT) {
			throw ApiException.conflict("assignments.not_draft");
		}
		// a group's work is shared: an edit must say which version it was made against, so that nobody overwrites a teammate unseen
		if (s.groupId() != null && r.expectedVersion() == null) {
			throw ApiException.badRequest("assignments.expected_version_required");
		}
		if (r.expectedVersion() != null && r.expectedVersion() != s.version()) {
			throw ApiException.conflict("assignments.submission_changed");
		}
		requireOpen(a, deadlineOf(a, s.studentId(), s.groupId()), this.clock.instant());
		String text = (r.textContent() == null) ? s.textContent() : text(r.textContent());
		List<UUID> mediaIds = (r.mediaIds() == null) ? null : r.mediaIds();
		checkContent(a, text, (mediaIds != null) ? mediaIds : this.files.idsOf(Owner.SUBMISSION, s.id()));
		this.jdbc.sql("update assignment_submissions set text_content = :text, updated_at = now(), version = version + 1 where id = :id")
			.param("id", s.id())
			.param("text", text)
			.update();
		boolean filesChanged = false;
		if (mediaIds != null) {
			AssignmentFiles.validate(mediaIds);
			filesChanged = this.files.replace(Owner.SUBMISSION, user, schoolId, s.id(), mediaIds, AssignmentFiles.kindsOf(a.submissionTypes()));
		}
		if (s.groupId() != null) {
			contribute(s.id(), schoolId, actor.studentId(), actor.relation() == Relation.GUARDIAN, "EDIT", s.version() + 1);
		}
		this.audit.record(AuditEntry.of("assignment.submission.update", AuditOutcome.SUCCESS)
			.target("assignment_submission", s.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("filesChanged", filesChanged));
		return this.queries.view(user, a, this.queries.raw(s.id()).orElseThrow());
	}

	/** DRAFT to SUBMITTED. Submitting what is already submitted returns it unchanged (a retry). */
	@Transactional
	public SubmissionView submit(CurrentUser user, UUID schoolId, UUID assignmentId, UUID submissionId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.require(user, schoolId, assignmentId);
		SubmissionRow seen = this.queries.find(user, a, submissionId).orElseThrow(() -> ApiException.notFound("assignments.submission_not_found"));
		Acting actor = requireWriter(user, seen);
		Relation relation = actor.relation();
		lockOwner(a.id(), seen.studentId(), seen.groupId());
		SubmissionRow s = this.queries.raw(submissionId).orElseThrow();
		if (s.status() == SubmissionStatus.SUBMITTED) {
			return this.queries.view(user, a, s);
		}
		if (s.status() != SubmissionStatus.DRAFT) {
			throw ApiException.conflict("assignments.not_draft");
		}
		Instant now = this.clock.instant();
		Deadline deadline = deadlineOf(a, s.studentId(), s.groupId());
		requireOpen(a, deadline, now);
		int fileCount = this.files.idsOf(Owner.SUBMISSION, s.id()).size();
		requireContent(s.textContent(), fileCount);
		boolean late = deadline.dueAt() != null && now.isAfter(deadline.dueAt());
		this.jdbc.sql("""
				update assignment_submissions set status = 'SUBMITTED', is_late = :late, submitted_by = :user, submitted_at = :now,
				  updated_at = now(), version = version + 1 where id = :id""")
			.param("id", s.id())
			.param("late", late)
			.param("user", user.userId())
			.param("now", Timestamp.from(now))
			.update();
		if (s.groupId() != null) {
			contribute(s.id(), schoolId, actor.studentId(), relation == Relation.GUARDIAN, "SUBMIT", s.version() + 1);
		}
		this.audit.record(AuditEntry.of("assignment.submission.submit", AuditOutcome.SUCCESS)
			.target("assignment_submission", s.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("attempt", s.attemptNumber())
			.metadata("late", late)
			.metadata("byRole", relation.name())
			.metadata("files", fileCount));
		return this.queries.view(user, a, this.queries.raw(s.id()).orElseThrow());
	}

	// --- review ----------------------------------------------------------------------------------

	@Transactional
	public SubmissionView review(CurrentUser user, UUID schoolId, UUID assignmentId, UUID submissionId, SubmissionReviewRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		SubmissionRow seen = this.queries.find(user, a, submissionId).orElseThrow(() -> ApiException.notFound("assignments.submission_not_found"));
		lockOwner(a.id(), seen.studentId(), seen.groupId());
		SubmissionRow s = this.queries.raw(submissionId).orElseThrow();
		if (s.status() != SubmissionStatus.SUBMITTED) {
			throw ApiException.conflict("assignments.not_submitted");
		}
		boolean resubmit = r.action() == ReviewAction.REQUEST_RESUBMISSION;
		if (resubmit && s.attemptNumber() >= a.maxAttempts()) {
			throw ApiException.conflict("assignments.no_attempts_left");
		}
		String feedback = text(r.feedback());
		this.jdbc.sql("""
				update assignment_submissions set status = :status, feedback = :feedback, returned_at = :now, returned_by = :user,
				  updated_at = now(), version = version + 1 where id = :id""")
			.param("id", s.id())
			.param("status", resubmit ? "RESUBMIT_REQUESTED" : "RETURNED")
			.param("feedback", feedback)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("user", user.userId())
			.update();
		this.audit.record(AuditEntry.of(resubmit ? "assignment.submission.request_resubmission" : "assignment.submission.return",
				AuditOutcome.SUCCESS)
			.target("assignment_submission", s.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("attempt", s.attemptNumber())
			.metadata("hasFeedback", feedback != null));
		this.events.publishEvent(new AssignmentReturned(s.id(), a.id(), schoolId));
		return this.queries.view(user, a, this.queries.raw(s.id()).orElseThrow());
	}

	/** Marks a student who handed nothing in as MISSING or EXCUSED; an unsubmitted draft of theirs is discarded. */
	@Transactional
	public SubmissionView mark(CurrentUser user, UUID schoolId, UUID assignmentId, UUID studentId, MarkStatus status) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		if (a.groupWork()) {
			// a group's work is one: it is returned or sent back for everybody, a member is never marked missing alone
			throw ApiException.conflict("assignments.group_assignment");
		}
		if (!this.access.addressedTo(a.id(), studentId) || !this.access.isSchoolStudent(schoolId, studentId)) {
			throw ApiException.notFound("assignments.student_not_found");
		}
		if (a.status() != AssignmentStatus.PUBLISHED && a.status() != AssignmentStatus.CLOSED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		lockPair(a.id(), studentId);
		SubmissionRow latest = this.queries.latest(a.id(), studentId).orElse(null);
		UUID id;
		boolean discarded = false;
		if (latest == null) {
			id = Ids.newId();
			this.jdbc.sql("""
					insert into assignment_submissions (id, assignment_id, school_id, student_id, attempt_number, status, marked_by)
					values (:id, :a, :school, :student, 1, :status, :user)""")
				.param("id", id)
				.param("a", a.id())
				.param("school", schoolId)
				.param("student", studentId)
				.param("status", status.name())
				.param("user", user.userId())
				.update();
		}
		else if (latest.status() == SubmissionStatus.DRAFT || latest.status() == SubmissionStatus.MISSING
				|| latest.status() == SubmissionStatus.EXCUSED) {
			id = latest.id();
			discarded = latest.status() == SubmissionStatus.DRAFT;
			if (discarded) {
				this.files.discardAll(Owner.SUBMISSION, id);
			}
			this.jdbc.sql("""
					update assignment_submissions set status = :status, marked_by = :user, text_content = null, is_late = false,
					  updated_at = now(), version = version + 1 where id = :id""")
				.param("id", id)
				.param("status", status.name())
				.param("user", user.userId())
				.update();
		}
		else {
			throw ApiException.conflict("assignments.mark_not_allowed");
		}
		this.gradebook.changed(user.userId(), a.id(), List.of(AssignmentGradeChange.of(studentId,
				(status == MarkStatus.MISSING) ? AssignmentGradeChange.Kind.MISSING : AssignmentGradeChange.Kind.EXCUSED)));
		this.audit.record(AuditEntry.of("assignment.submission.mark", AuditOutcome.SUCCESS)
			.target("assignment_submission", id)
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("status", status.name())
			.metadata("draftDiscarded", discarded));
		return this.queries.view(user, a, this.queries.raw(id).orElseThrow());
	}

	/** Takes a MISSING or EXCUSED mark back: the student is "not started" again. */
	@Transactional
	public void unmark(CurrentUser user, UUID schoolId, UUID assignmentId, UUID studentId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		lockPair(a.id(), studentId);
		SubmissionRow latest = this.queries.latest(a.id(), studentId)
			.filter((s) -> s.status() == SubmissionStatus.MISSING || s.status() == SubmissionStatus.EXCUSED)
			.orElseThrow(() -> ApiException.notFound("assignments.submission_not_found"));
		this.jdbc.sql("delete from assignment_submissions where id = :id").param("id", latest.id()).update();
		this.gradebook.changed(user.userId(), a.id(),
				List.of(AssignmentGradeChange.of(studentId, AssignmentGradeChange.Kind.EXEMPTION_REMOVED)));
		this.audit.record(AuditEntry.of("assignment.submission.unmark", AuditOutcome.SUCCESS)
			.target("assignment_submission", latest.id())
			.school(schoolId)
			.metadata("assignmentId", a.id()));
	}

	// --- reads -----------------------------------------------------------------------------------

	/** The assignment's addressed students with their latest handed-in attempt: the assignment's reviewers only. */
	@Transactional(readOnly = true)
	public CursorPage<SubmissionRosterEntry> roster(CurrentUser user, UUID schoolId, UUID assignmentId, String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		return this.queries.roster(user, a, cursor, limit);
	}

	/**
	 * The attempts of one student at an assignment, oldest first, as far as the caller may read them: the student and their
	 * guardians every attempt, the reviewers those that are not drafts, everybody else none (an empty list, like a student who has
	 * not started).
	 */
	@Transactional(readOnly = true)
	public List<SubmissionView> attempts(CurrentUser user, UUID schoolId, UUID assignmentId, UUID studentId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.require(user, schoolId, assignmentId);
		return this.queries.views(user, a, this.queries.attemptsReadable(user, a, studentId));
	}

	@Transactional(readOnly = true)
	public SubmissionView get(CurrentUser user, UUID schoolId, UUID assignmentId, UUID submissionId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.require(user, schoolId, assignmentId);
		SubmissionRow s = this.queries.find(user, a, submissionId).orElseThrow(() -> ApiException.notFound("assignments.submission_not_found"));
		return this.queries.view(user, a, s);
	}

	// --- rules -----------------------------------------------------------------------------------

	private void lockPair(UUID assignmentId, UUID studentId) {
		AdvisoryLocks.acquire(this.jdbc, "assignment-submission:" + assignmentId + ":" + studentId);
	}

	/** The writers of one owner's attempts are serialized: the student, or the group in a group assignment. */
	private void lockOwner(UUID assignmentId, UUID studentId, UUID groupId) {
		if (groupId != null) {
			AdvisoryLocks.acquire(this.jdbc, "assignment-submission:" + assignmentId + ":g:" + groupId);
		}
		else {
			lockPair(assignmentId, studentId);
		}
	}

	/** The deadline that applies to the hand-in of the student, or of the group when there is one. */
	private Deadline deadlineOf(AssignmentRow a, UUID studentId, UUID groupId) {
		return (groupId != null) ? this.deadlines.ofGroup(a.id(), groupId) : this.deadlines.of(a.id(), studentId);
	}

	/**
	 * Who may write the attempt: the student themself or their guardian, and for a group's hand-in a member only (a guardian, who
	 * does not read the shared work, a teacher who can read it and a classmate may not).
	 */
	private Acting requireWriter(CurrentUser user, SubmissionRow s) {
		Acting acting = (s.groupId() != null) ? this.access.actingFor(user, s.schoolId(), s.groupId()).orElse(null)
				: new Acting(s.studentId(), this.access.relationTo(user, s.schoolId(), s.studentId()));
		if (acting == null || acting.relation() == Relation.NONE || (s.groupId() != null && acting.relation() != Relation.SELF)) {
			throw ApiException.forbidden("assignments.not_allowed");
		}
		return acting;
	}

	/**
	 * Work is accepted while the assignment is PUBLISHED and before the deadline that applies to the student or group, or after it
	 * when late work is allowed (and not past the last day for it).
	 */
	private static void requireOpen(AssignmentRow a, Deadline deadline, Instant now) {
		if (a.status() == AssignmentStatus.CLOSED) {
			throw ApiException.conflict("assignments.closed");
		}
		if (a.status() != AssignmentStatus.PUBLISHED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		if (!EffectiveDeadlines.accepting(a, deadline, now)) {
			throw ApiException.conflict("assignments.past_due");
		}
	}

	/** One line of the contributor history of a group's hand-in. */
	private void contribute(UUID submissionId, UUID schoolId, UUID studentId, boolean onBehalf, String action, int version) {
		this.jdbc.sql("""
				insert into submission_contributions (submission_id, school_id, student_id, on_behalf, action, version)
				values (:s, :school, :student, :onBehalf, :action, :version)""")
			.param("s", submissionId)
			.param("school", schoolId)
			.param("student", studentId)
			.param("onBehalf", onBehalf)
			.param("action", action)
			.param("version", version)
			.update();
	}

	private static String text(String raw) {
		if (raw == null) {
			return null;
		}
		String text = PlainText.clean(raw);
		return text.isEmpty() ? null : text;
	}

	private static void checkContent(AssignmentRow a, String text, List<UUID> mediaIds) {
		if (text != null && !a.submissionTypes().contains(SubmissionType.TEXT)) {
			throw ApiException.badRequest("assignments.type_not_allowed");
		}
		AssignmentFiles.validate(mediaIds);
		if (!mediaIds.isEmpty() && AssignmentFiles.kindsOf(a.submissionTypes()).isEmpty()) {
			throw ApiException.badRequest("assignments.type_not_allowed");
		}
	}

	private static void requireContent(String text, int files) {
		if (text == null && files == 0) {
			throw ApiException.badRequest("assignments.submission_empty");
		}
	}

}
