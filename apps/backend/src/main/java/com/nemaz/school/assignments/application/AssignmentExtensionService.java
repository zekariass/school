package com.nemaz.school.assignments.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentDeadlineChanged;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionHistoryEntry;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionView;
import com.nemaz.school.assignments.application.AssignmentGroupModels.ExtensionAction;
import com.nemaz.school.assignments.application.AssignmentGroupModels.ExtensionReason;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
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
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Individual deadlines (plan M17c): the assignment's reviewing teachers set, change and take back the deadline of ONE student (an
 * assignment for individuals) or ONE group (a group assignment), before or after publishing and after the original deadline has
 * passed. An extension has a new due date (later than the assignment's), optionally a new last day for late work, and a reason
 * <b>code</b> that only teachers read. Every change is a row of {@code assignment_extension_history} (who, when, old and new dates,
 * the code) and an audit row with ids and counts only (never a date, a reason or a name); the student or the group's members and
 * their guardians are told once with the school's name only; nobody else ever learns of it.
 *
 * <p>
 * What the deadline of a student then is, is decided in one place ({@link EffectiveDeadlines}, the SQL functions of the migration):
 * this service only writes the extension.
 */
@Service
public class AssignmentExtensionService {

	static final int PER_DAY = 300;

	private final JdbcClient jdbc;

	private final AssignmentAccess access;

	private final AssignmentQueries assignments;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	AssignmentExtensionService(JdbcClient jdbc, AssignmentAccess access, AssignmentQueries assignments, AuditLog audit,
			ApplicationEventPublisher events, RateLimiter limiter, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.assignments = assignments;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
	}

	private record Existing(UUID id, UUID studentId, UUID groupId, Instant dueAt, Instant lateUntil, ExtensionReason reason) {
	}

	@Transactional
	public AssignmentExtensionView set(CurrentUser user, UUID schoolId, UUID assignmentId, AssignmentExtensionRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		if (a.status() == AssignmentStatus.ARCHIVED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		if (a.dueAt() == null) {
			throw ApiException.conflict("assignments.no_deadline");
		}
		this.limiter.consume("assignment-extension", user.userId().toString(), PER_DAY, Duration.ofDays(1), "assignments.rate_limited",
				RateLimiter.FailureMode.OPEN);
		// exactly one target, of the kind the assignment has: a student's own extension in an assignment for individuals, a group's in group work
		if ((r.studentId() == null) == (r.groupId() == null) || (a.groupWork() ? r.groupId() == null : r.studentId() == null)) {
			throw ApiException.badRequest("assignments.extension_target_invalid");
		}
		if (r.studentId() != null && (!this.access.addressedTo(a.id(), r.studentId()) || !this.access.isSchoolStudent(schoolId, r.studentId()))) {
			throw ApiException.notFound("assignments.student_not_found");
		}
		if (r.groupId() != null && !this.jdbc.sql("select exists (select 1 from assignment_groups where id = :g and assignment_id = :a)")
			.param("g", r.groupId())
			.param("a", a.id())
			.query(Boolean.class)
			.single()) {
			throw ApiException.notFound("assignments.group_not_found");
		}
		Instant now = this.clock.instant();
		// the database keeps microseconds: compare what is stored with what is asked for
		Instant dueAt = r.dueAt().truncatedTo(ChronoUnit.MICROS);
		Instant lateUntil = (r.lateUntil() == null) ? null : r.lateUntil().truncatedTo(ChronoUnit.MICROS);
		if (!dueAt.isAfter(now)) {
			throw ApiException.badRequest("assignments.extension_in_past");
		}
		if (!dueAt.isAfter(a.dueAt())) {
			throw ApiException.badRequest("assignments.extension_not_later");
		}
		if (lateUntil != null && (!a.allowLate() || !lateUntil.isAfter(dueAt))) {
			throw ApiException.badRequest("assignments.extension_late_invalid");
		}
		AdvisoryLocks.acquire(this.jdbc, "assignment-extension:" + a.id());
		Existing old = find(a.id(), r.studentId(), r.groupId());
		UUID id = (old != null) ? old.id() : Ids.newId();
		if (old == null) {
			this.jdbc.sql("""
					insert into assignment_extensions (id, assignment_id, school_id, student_id, group_id, due_at, late_until, reason_code, set_by,
					  created_at, updated_at)
					values (:id, :a, :school, :student, :group, :due, :late, :reason, :user, :now, :now)""")
				.param("now", Timestamp.from(now))
				.param("id", id)
				.param("a", a.id())
				.param("school", schoolId)
				.param("student", r.studentId())
				.param("group", r.groupId())
				.param("due", Timestamp.from(dueAt))
				.param("late", ts(lateUntil))
				.param("reason", r.reasonCode().name())
				.param("user", user.userId())
				.update();
		}
		else {
			if (old.dueAt().equals(dueAt) && java.util.Objects.equals(old.lateUntil(), lateUntil) && old.reason() == r.reasonCode()) {
				return view(id); // nothing changed: nobody is told twice
			}
			// a new date is reminded of again
			this.jdbc.sql("""
					update assignment_extensions set due_at = :due, late_until = :late, reason_code = :reason, set_by = :user,
					  due_soon_notified_at = null, updated_at = :now, version = version + 1 where id = :id""")
				.param("now", Timestamp.from(now))
				.param("id", id)
				.param("due", Timestamp.from(dueAt))
				.param("late", ts(lateUntil))
				.param("reason", r.reasonCode().name())
				.param("user", user.userId())
				.update();
		}
		UUID change = history(a, r.studentId(), r.groupId(), (old == null) ? ExtensionAction.SET : ExtensionAction.CHANGED,
				(old == null) ? null : old.dueAt(), dueAt, (old == null) ? null : old.lateUntil(), lateUntil, r.reasonCode(), user);
		this.audit.record(AuditEntry.of("assignment.extension.set", AuditOutcome.SUCCESS)
			.target("assignment_extension", id)
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("kind", (r.studentId() != null) ? "STUDENT" : "GROUP")
			.metadata("changed", old != null));
		this.events.publishEvent(new AssignmentDeadlineChanged(change, a.id(), schoolId));
		return view(id);
	}

	/** Takes an extension back: the assignment's own deadline applies again. */
	@Transactional
	public void remove(CurrentUser user, UUID schoolId, UUID assignmentId, UUID extensionId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		AdvisoryLocks.acquire(this.jdbc, "assignment-extension:" + a.id());
		Existing old = this.jdbc.sql("""
				select id, student_id, group_id, due_at, late_until, reason_code from assignment_extensions where id = :id and assignment_id = :a""")
			.param("id", extensionId)
			.param("a", a.id())
			.query(AssignmentExtensionService::existing)
			.optional()
			.orElseThrow(() -> ApiException.notFound("assignments.extension_not_found"));
		this.jdbc.sql("delete from assignment_extensions where id = :id").param("id", old.id()).update();
		UUID change = history(a, old.studentId(), old.groupId(), ExtensionAction.REMOVED, old.dueAt(), null, old.lateUntil(), null, old.reason(), user);
		this.audit.record(AuditEntry.of("assignment.extension.remove", AuditOutcome.SUCCESS)
			.target("assignment_extension", old.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("kind", (old.studentId() != null) ? "STUDENT" : "GROUP"));
		this.events.publishEvent(new AssignmentDeadlineChanged(change, a.id(), schoolId));
	}

	/** The extensions of the assignment: the reviewing teachers only (404 for those who do not see it, 403 for those who do but do not review it). */
	@Transactional(readOnly = true)
	public CursorPage<AssignmentExtensionView> list(CurrentUser user, UUID schoolId, UUID assignmentId, String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		int size = Cursors.clampLimit(limit);
		String after = (cursor == null) ? null : Cursors.decode(cursor, 1).getFirst();
		List<AssignmentExtensionView> rows = this.jdbc.sql(VIEW_SQL
				+ " where x.assignment_id = :a and (cast(:after as uuid) is null or x.id > cast(:after as uuid)) order by x.id limit :n")
			.param("a", a.id())
			.param("after", after)
			.param("n", size + 1)
			.query(AssignmentExtensionService::view)
			.list();
		return CursorPage.fromOverfetch(rows, size, (v) -> Cursors.encode(v.id().toString()));
	}

	/** Every change of an extension of the assignment, newest first. */
	@Transactional(readOnly = true)
	public CursorPage<AssignmentExtensionHistoryEntry> history(CurrentUser user, UUID schoolId, UUID assignmentId, String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		int size = Cursors.clampLimit(limit);
		String after = (cursor == null) ? null : Cursors.decode(cursor, 1).getFirst();
		List<AssignmentExtensionHistoryEntry> rows = this.jdbc.sql("""
				select id, student_id, group_id, action, old_due_at, new_due_at, old_late_until, new_late_until, reason_code, actor_id, at
				from assignment_extension_history where assignment_id = :a and (cast(:after as uuid) is null or id < cast(:after as uuid))
				order by id desc limit :n""")
			.param("a", a.id())
			.param("after", after)
			.param("n", size + 1)
			.query((rs, i) -> new AssignmentExtensionHistoryEntry(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "group_id"),
					ExtensionAction.valueOf(rs.getString("action")), Rows.instant(rs, "old_due_at"), Rows.instant(rs, "new_due_at"),
					Rows.instant(rs, "old_late_until"), Rows.instant(rs, "new_late_until"),
					(rs.getString("reason_code") == null) ? null : ExtensionReason.valueOf(rs.getString("reason_code")), Rows.uuid(rs, "actor_id"),
					Rows.instant(rs, "at")))
			.list();
		return CursorPage.fromOverfetch(rows, size, (h) -> Cursors.encode(h.id().toString()));
	}

	// --- internals -------------------------------------------------------------------------------

	private static final String VIEW_SQL = "select x.id, x.assignment_id, x.student_id, x.group_id, x.due_at, x.late_until, x.reason_code, x.set_by,"
			+ " x.updated_at from assignment_extensions x";

	private static AssignmentExtensionView view(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new AssignmentExtensionView(Rows.uuid(rs, "id"), Rows.uuid(rs, "assignment_id"), Rows.uuid(rs, "student_id"),
				Rows.uuid(rs, "group_id"), Rows.instant(rs, "due_at"), Rows.instant(rs, "late_until"),
				ExtensionReason.valueOf(rs.getString("reason_code")), Rows.uuid(rs, "set_by"), Rows.instant(rs, "updated_at"));
	}

	private AssignmentExtensionView view(UUID id) {
		return this.jdbc.sql(VIEW_SQL + " where x.id = :id").param("id", id).query(AssignmentExtensionService::view).single();
	}

	private static Existing existing(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new Existing(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "group_id"), Rows.instant(rs, "due_at"),
				Rows.instant(rs, "late_until"), ExtensionReason.valueOf(rs.getString("reason_code")));
	}

	private Existing find(UUID assignmentId, UUID studentId, UUID groupId) {
		return this.jdbc.sql("select id, student_id, group_id, due_at, late_until, reason_code from assignment_extensions where assignment_id = :a"
				+ " and (student_id = cast(:s as uuid) or group_id = cast(:g as uuid))")
			.param("a", assignmentId)
			.param("s", studentId)
			.param("g", groupId)
			.query(AssignmentExtensionService::existing)
			.optional()
			.orElse(null);
	}

	private UUID history(AssignmentRow a, UUID studentId, UUID groupId, ExtensionAction action, Instant oldDue, Instant newDue, Instant oldLate,
			Instant newLate, ExtensionReason reason, CurrentUser user) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into assignment_extension_history (id, assignment_id, school_id, student_id, group_id, action, old_due_at, new_due_at,
				  old_late_until, new_late_until, reason_code, actor_id)
				values (:id, :a, :school, :student, :group, :action, :oldDue, :newDue, :oldLate, :newLate, :reason, :user)""")
			.param("id", id)
			.param("a", a.id())
			.param("school", a.schoolId())
			.param("student", studentId)
			.param("group", groupId)
			.param("action", action.name())
			.param("oldDue", ts(oldDue))
			.param("newDue", ts(newDue))
			.param("oldLate", ts(oldLate))
			.param("newLate", ts(newLate))
			.param("reason", (reason == null) ? null : reason.name())
			.param("user", user.userId())
			.update();
		return id;
	}

	private static Timestamp ts(Instant instant) {
		return (instant == null) ? null : Timestamp.from(instant);
	}

}
