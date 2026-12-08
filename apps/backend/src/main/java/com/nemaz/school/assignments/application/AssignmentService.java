package com.nemaz.school.assignments.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.assignments.AssignmentDueSoon;
import com.nemaz.school.assignments.AssignmentExtensionDueSoon;
import com.nemaz.school.assignments.AssignmentPublished;
import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentMode;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentPublishRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentUpdateRequest;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentView;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionType;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Setting and managing assignments (plan M17 step 1). Created by an ACTIVE LEAD or CO_TEACHER of the class, or by the
 * SUBJECT_TEACHER for their own subject only; managed (edited, published, closed, archived, deleted) by the same people for that
 * subject. Every change is audited in its transaction with ids, status and counts only, never the title or the instructions, and
 * publishes its event there. Text is plain text ({@link PlainText}).
 */
@Service
public class AssignmentService {

	static final int PER_DAY = 100;

	private final JdbcClient jdbc;

	private final AssignmentAccess access;

	private final AssignmentQueries queries;

	private final AssignmentFiles files;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	private final CurriculumTagging tagging;

	private final GradebookFlow gradebook;

	AssignmentService(JdbcClient jdbc, AssignmentAccess access, AssignmentQueries queries, AssignmentFiles files, AuditLog audit,
			ApplicationEventPublisher events, RateLimiter limiter, Clock clock, CurriculumTagging tagging, GradebookFlow gradebook) {
		this.gradebook = gradebook;
		this.tagging = tagging;
		this.jdbc = jdbc;
		this.access = access;
		this.queries = queries;
		this.files = files;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
	}

	private static Timestamp ts(Instant instant) {
		return (instant == null) ? null : Timestamp.from(instant);
	}

	// --- create --------------------------------------------------------------------------------

	@Transactional
	public AssignmentView create(CurrentUser user, UUID schoolId, AssignmentRequest r) {
		this.access.requireSchool(user, schoolId);
		ClassRef cls = this.access.viewableClass(user, schoolId, r.classId());
		if (!this.access.mayCreate(user, r.classId(), r.subjectId())) {
			throw ApiException.forbidden("assignments.not_allowed");
		}
		this.limiter.consume("assignment-create", user.userId().toString(), PER_DAY, Duration.ofDays(1), "assignments.rate_limited",
				RateLimiter.FailureMode.OPEN);
		requireSubject(r.classId(), r.subjectId());
		requirePeriod(cls, r.academicPeriodId());
		String title = title(r.title());
		String instructions = text(r.instructions());
		Set<SubmissionType> types = types(r.submissionTypes());
		boolean allowLate = (r.allowLate() == null) || r.allowLate();
		int attempts = attempts(r.maxAttempts());
		Instant now = this.clock.instant();
		requireDates(r.publishAt(), r.dueAt(), allowLate, r.lateUntil(), now, true);
		List<UUID> mediaIds = list(r.mediaIds());
		AssignmentFiles.validate(mediaIds);
		Set<UUID> targets = targets(r.classId(), r.targetStudentIds());
		boolean publish = r.mode() == AssignmentMode.PUBLISH;
		AssignmentStatus status = AssignmentStatus.DRAFT;
		if (publish) {
			status = (r.publishAt() != null && r.publishAt().isAfter(now)) ? AssignmentStatus.SCHEDULED : AssignmentStatus.PUBLISHED;
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into assignments (id, school_id, class_id, subject_id, academic_period_id, created_by, assignment_type, title, instructions,
				  submission_types, publish_at, due_at, allow_late, late_until, max_attempts, assigned_to_all, group_work, status, published_at)
				values (:id, :school, :class, :subject, :period, :user, :type, :title, :instructions, string_to_array(:types, ','),
				  :publishAt, :dueAt, :allowLate, :lateUntil, :attempts, :all, :groupWork, :status, :publishedAt)""")
			.param("groupWork", Boolean.TRUE.equals(r.groupWork()))
			.param("id", id)
			.param("school", schoolId)
			.param("class", r.classId())
			.param("subject", r.subjectId())
			.param("period", r.academicPeriodId())
			.param("user", user.userId())
			.param("type", r.assignmentType().name())
			.param("title", title)
			.param("instructions", instructions)
			.param("types", joined(types))
			.param("publishAt", ts(r.publishAt()))
			.param("dueAt", ts(r.dueAt()))
			.param("allowLate", allowLate)
			.param("lateUntil", ts(allowLate ? r.lateUntil() : null))
			.param("attempts", attempts)
			.param("all", targets.isEmpty())
			.param("status", status.name())
			.param("publishedAt", (status == AssignmentStatus.PUBLISHED) ? ts(now) : null)
			.update();
		insertTargets(id, schoolId, targets);
		this.files.attach(Owner.ASSIGNMENT, user, schoolId, id, mediaIds, AssignmentFiles.ANY);
		this.audit.record(AuditEntry.of("assignment.create", AuditOutcome.SUCCESS)
			.target("assignment", id)
			.school(schoolId)
			.metadata("classId", r.classId())
			.metadata("type", r.assignmentType().name())
			.metadata("status", status.name())
			.metadata("targets", targets.size())
			.metadata("files", mediaIds.size()));
		if (status == AssignmentStatus.PUBLISHED) {
			this.events.publishEvent(new AssignmentPublished(id, schoolId));
		}
		return this.queries.view(user, this.queries.raw(id).orElseThrow());
	}

	// --- update --------------------------------------------------------------------------------

	@Transactional
	public AssignmentView update(CurrentUser user, UUID schoolId, UUID assignmentId, AssignmentUpdateRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = lock(this.queries.requireReviewer(user, schoolId, assignmentId));
		if (a.status() == AssignmentStatus.ARCHIVED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		boolean open = a.status() == AssignmentStatus.DRAFT || a.status() == AssignmentStatus.SCHEDULED;
		boolean structural = r.assignmentType() != null || r.subjectId() != null || r.submissionTypes() != null || r.publishAt() != null
				|| r.targetStudentIds() != null || r.assignToAll() != null
				|| (r.groupWork() != null && r.groupWork() != a.groupWork());
		if (structural && !open) {
			throw ApiException.conflict("assignments.published_locked");
		}
		boolean groupWork = (r.groupWork() == null) ? a.groupWork() : r.groupWork();
		if (a.groupWork() && !groupWork && this.jdbc.sql("select exists (select 1 from assignment_groups where assignment_id = :id)")
			.param("id", a.id())
			.query(Boolean.class)
			.single()) {
			throw ApiException.conflict("assignments.groups_exist");
		}
		String title = (r.title() == null) ? a.title() : title(r.title());
		String instructions = (r.instructions() == null) ? a.instructions() : text(r.instructions());
		Set<SubmissionType> types = (r.submissionTypes() == null) ? a.submissionTypes() : types(r.submissionTypes());
		UUID subject = a.subjectId();
		if (r.subjectId() != null) {
			if (!this.access.mayCreate(user, a.classId(), r.subjectId()) || !this.access.mayCreate(user, a.classId(), a.subjectId())) {
				throw ApiException.forbidden("assignments.not_allowed");
			}
			requireSubject(a.classId(), r.subjectId());
			// the assessment in the gradebook has its subject: the assignment is taken out of the gradebook before the subject moves
			if (!r.subjectId().equals(a.subjectId()) && this.gradebook.counts(a.id())) {
				throw ApiException.conflict("assignments.gradebook_linked");
			}
			subject = r.subjectId();
		}
		Instant publishAt = (r.publishAt() != null) ? r.publishAt() : a.publishAt();
		Instant dueAt = Boolean.TRUE.equals(r.clearDueAt()) ? null : (r.dueAt() != null) ? r.dueAt() : a.dueAt();
		boolean allowLate = (r.allowLate() == null) ? a.allowLate() : r.allowLate();
		Instant lateUntil = Boolean.TRUE.equals(r.clearLateUntil()) ? null : (r.lateUntil() != null) ? r.lateUntil() : a.lateUntil();
		if (!allowLate && r.lateUntil() == null) {
			lateUntil = null; // switching late work off drops its end date
		}
		int attempts = a.maxAttempts();
		if (r.maxAttempts() != null) {
			attempts = attempts(r.maxAttempts());
			if (attempts < a.maxAttempts()) {
				throw ApiException.conflict("assignments.attempts_lower");
			}
		}
		Instant now = this.clock.instant();
		requireDates((r.publishAt() != null) ? r.publishAt() : null, (r.dueAt() != null) ? r.dueAt() : null, allowLate, lateUntil, now, false);
		if (dueAt != null && lateUntil != null && !lateUntil.isAfter(dueAt)) {
			throw ApiException.badRequest("assignments.late_policy_invalid");
		}
		if (dueAt != null && publishAt != null && open && !dueAt.isAfter(publishAt)) {
			throw ApiException.badRequest("assignments.due_before_publish");
		}
		if (a.status() == AssignmentStatus.SCHEDULED && r.publishAt() != null && !r.publishAt().isAfter(now)) {
			throw ApiException.badRequest("assignments.publish_in_past");
		}
		Set<UUID> targets = null;
		if (Boolean.TRUE.equals(r.assignToAll())) {
			targets = Set.of();
		}
		else if (r.targetStudentIds() != null) {
			targets = targets(a.classId(), r.targetStudentIds());
		}
		List<UUID> mediaIds = (r.mediaIds() == null) ? null : list(r.mediaIds());
		if (mediaIds != null) {
			AssignmentFiles.validate(mediaIds);
		}
		this.jdbc.sql("""
				update assignments set assignment_type = :type, subject_id = :subject, title = :title, instructions = :instructions,
				  submission_types = string_to_array(:types, ','), publish_at = :publishAt, due_at = :dueAt, allow_late = :allowLate,
				  late_until = :lateUntil, max_attempts = :attempts, assigned_to_all = :all, group_work = :groupWork, updated_at = now(), version = version + 1,
				  due_soon_notified_at = case when :dueChanged then null else due_soon_notified_at end
				where id = :id""")
			.param("id", a.id())
			.param("groupWork", groupWork)
			.param("dueChanged", !java.util.Objects.equals(dueAt, a.dueAt())) // a new deadline is reminded of again
			.param("type", (r.assignmentType() != null) ? r.assignmentType().name() : a.type().name())
			.param("subject", subject)
			.param("title", title)
			.param("instructions", instructions)
			.param("types", joined(types))
			.param("publishAt", ts(publishAt))
			.param("dueAt", ts(dueAt))
			.param("allowLate", allowLate)
			.param("lateUntil", ts(lateUntil))
			.param("attempts", attempts)
			.param("all", (targets == null) ? a.assignedToAll() : targets.isEmpty())
			.update();
		if (targets != null) {
			this.jdbc.sql("delete from assignment_targets where assignment_id = :id").param("id", a.id()).update();
			insertTargets(a.id(), a.schoolId(), targets);
			if (!targets.isEmpty()) {
				dropUnaddressedGroupMembers(a, user);
			}
		}
		if (!title.equals(a.title())) {
			this.gradebook.renamed(a.id(), title);
		}
		boolean filesChanged = false;
		if (mediaIds != null) {
			filesChanged = this.files.replace(Owner.ASSIGNMENT, user, schoolId, a.id(), mediaIds, AssignmentFiles.ANY);
		}
		this.audit.record(AuditEntry.of("assignment.update", AuditOutcome.SUCCESS)
			.target("assignment", a.id())
			.school(schoolId)
			.metadata("status", a.status().name())
			.metadata("filesChanged", filesChanged)
			.metadata("targetsChanged", targets != null));
		return this.queries.view(user, this.queries.raw(a.id()).orElseThrow());
	}

	/** Students an assignment no longer addresses (changed while a draft or scheduled) leave their groups, and the history says so. */
	private void dropUnaddressedGroupMembers(AssignmentRow a, CurrentUser user) {
		String gone = " from assignment_group_members m where m.assignment_id = :id and not exists (select 1 from assignment_targets t"
				+ " where t.assignment_id = m.assignment_id and t.student_id = m.student_id)";
		this.jdbc.sql("insert into assignment_group_history (assignment_id, school_id, group_id, student_id, action, actor_id)"
				+ " select m.assignment_id, m.school_id, m.group_id, m.student_id, 'MEMBER_REMOVED', :actor" + gone)
			.param("id", a.id())
			.param("actor", user.userId())
			.update();
		this.jdbc.sql("delete" + gone).param("id", a.id()).update();
	}

	// --- status moves --------------------------------------------------------------------------

	/** DRAFT or SCHEDULED to PUBLISHED (now), or to SCHEDULED when {@code publishAt} (or the one stored) is in the future. */
	@Transactional
	public AssignmentView publish(CurrentUser user, UUID schoolId, UUID assignmentId, AssignmentPublishRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = lock(this.queries.requireReviewer(user, schoolId, assignmentId));
		if (a.status() != AssignmentStatus.DRAFT && a.status() != AssignmentStatus.SCHEDULED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		Instant now = this.clock.instant();
		Instant at = (r != null && r.publishAt() != null) ? r.publishAt() : a.publishAt();
		if (a.dueAt() != null && !a.dueAt().isAfter(now)) {
			throw ApiException.badRequest("assignments.due_in_past");
		}
		if (at != null && a.dueAt() != null && !a.dueAt().isAfter(at)) {
			throw ApiException.badRequest("assignments.due_before_publish");
		}
		boolean later = at != null && at.isAfter(now);
		if (later) {
			move(a, AssignmentStatus.SCHEDULED, at, null);
		}
		else {
			move(a, AssignmentStatus.PUBLISHED, (at != null && at.isBefore(now)) ? at : null, now);
			this.events.publishEvent(new AssignmentPublished(a.id(), a.schoolId()));
		}
		audit("assignment.publish", a, later ? "SCHEDULED" : "PUBLISHED");
		return this.queries.view(user, this.queries.raw(a.id()).orElseThrow());
	}

	@Transactional
	public AssignmentView close(CurrentUser user, UUID schoolId, UUID assignmentId) {
		return transition(user, schoolId, assignmentId, Set.of(AssignmentStatus.PUBLISHED), AssignmentStatus.CLOSED, "assignment.close");
	}

	@Transactional
	public AssignmentView reopen(CurrentUser user, UUID schoolId, UUID assignmentId) {
		return transition(user, schoolId, assignmentId, Set.of(AssignmentStatus.CLOSED), AssignmentStatus.PUBLISHED, "assignment.reopen");
	}

	@Transactional
	public AssignmentView archive(CurrentUser user, UUID schoolId, UUID assignmentId) {
		return transition(user, schoolId, assignmentId, Set.of(AssignmentStatus.PUBLISHED, AssignmentStatus.CLOSED), AssignmentStatus.ARCHIVED,
				"assignment.archive");
	}

	private AssignmentView transition(CurrentUser user, UUID schoolId, UUID assignmentId, Set<AssignmentStatus> from, AssignmentStatus to,
			String action) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = lock(this.queries.requireReviewer(user, schoolId, assignmentId));
		if (!from.contains(a.status())) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		move(a, to, null, null);
		audit(action, a, to.name());
		return this.queries.view(user, this.queries.raw(a.id()).orElseThrow());
	}

	/** Only an assignment nobody has seen yet (DRAFT or SCHEDULED) is deleted; a published one is closed or archived. */
	@Transactional
	public void delete(CurrentUser user, UUID schoolId, UUID assignmentId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = lock(this.queries.requireReviewer(user, schoolId, assignmentId));
		if (a.status() != AssignmentStatus.DRAFT && a.status() != AssignmentStatus.SCHEDULED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
		this.files.discardAll(Owner.ASSIGNMENT, a.id());
		this.tagging.removeAllTags(CurriculumTargetType.ASSIGNMENT, a.id());
		this.gradebook.deleting(a.id());
		this.jdbc.sql("delete from assignments where id = :id").param("id", a.id()).update();
		audit("assignment.delete", a, a.status().name());
	}

	/** Publishes the SCHEDULED assignments whose time has come (the scheduled job); idempotent. Returns how many. */
	@Transactional
	public Integer publishDue() {
		Instant now = this.clock.instant();
		List<AssignmentRow> due = this.jdbc.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS
				+ " from assignments a where a.status = 'SCHEDULED' and a.publish_at <= :now order by a.publish_at limit 200 for update skip locked")
			.param("now", Timestamp.from(now))
			.query(AssignmentRows::assignment)
			.list();
		for (AssignmentRow a : due) {
			// if the deadline passed before it was published, the late policy decides what is accepted
			move(a, AssignmentStatus.PUBLISHED, null, now);
			this.events.publishEvent(new AssignmentPublished(a.id(), a.schoolId()));
			this.audit.record(AuditEntry.of("assignment.publish", AuditOutcome.SUCCESS)
				.actor(null) // the scheduled job, not a person
				.target("assignment", a.id())
				.school(a.schoolId())
				.metadata("classId", a.classId())
				.metadata("status", "PUBLISHED")
				.metadata("scheduled", true));
		}
		return due.size();
	}

	/** How long before the deadline the reminder is sent. */
	static final Duration DUE_SOON = Duration.ofHours(24);

	/**
	 * Marks the PUBLISHED assignments due within a day as reminded and publishes {@link AssignmentDueSoon} for each (the scheduled
	 * job); once per assignment, whatever the number of runs. An assignment published less than a day before its deadline is not
	 * reminded: the students were told when it was published. Returns how many.
	 */
	@Transactional
	public Integer dueSoon() {
		Instant now = this.clock.instant();
		List<AssignmentRow> soon = this.jdbc.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS
				+ " from assignments a where a.status = 'PUBLISHED' and a.due_soon_notified_at is null and a.due_at > :now and a.due_at <= :soon"
				+ " and a.published_at <= a.due_at - interval '24 hours' order by a.due_at limit 200 for update skip locked")
			.param("now", Timestamp.from(now))
			.param("soon", Timestamp.from(now.plus(DUE_SOON)))
			.query(AssignmentRows::assignment)
			.list();
		for (AssignmentRow a : soon) {
			this.jdbc.sql("update assignments set due_soon_notified_at = :now where id = :id")
				.param("now", Timestamp.from(now))
				.param("id", a.id())
				.update();
			this.events.publishEvent(new AssignmentDueSoon(a.id(), a.schoolId()));
		}
		return soon.size() + extensionsDueSoon(now);
	}

	/**
	 * The same reminder for the extended deadlines (M17c): an extension that really extends (the effective due date, through the one
	 * definition) falls within a day, was set at least a day before it, and has not been reminded of. The students who were not
	 * extended are reminded by the assignment's own pass above, and are not told about anybody else's date.
	 */
	private int extensionsDueSoon(Instant now) {
		record Due(UUID id, UUID assignmentId, UUID schoolId) {
		}
		List<Due> due = this.jdbc.sql("""
				select x.id, x.assignment_id, x.school_id from assignment_extensions x join assignments a on a.id = x.assignment_id
				join schools sc on sc.id = a.school_id and sc.status = 'ACTIVE'
				where a.status = 'PUBLISHED' and x.due_soon_notified_at is null and x.due_at > a.due_at
				  and assignment_due_with(a.id, x.id) > :now and assignment_due_with(a.id, x.id) <= :soon
				  and x.updated_at <= assignment_due_with(a.id, x.id) - interval '24 hours'
				order by x.due_at limit 200 for update of x skip locked""")
			.param("now", Timestamp.from(now))
			.param("soon", Timestamp.from(now.plus(DUE_SOON)))
			.query((rs, i) -> new Due(Rows.uuid(rs, "id"), Rows.uuid(rs, "assignment_id"), Rows.uuid(rs, "school_id")))
			.list();
		for (Due d : due) {
			this.jdbc.sql("update assignment_extensions set due_soon_notified_at = :now where id = :id")
				.param("now", Timestamp.from(now))
				.param("id", d.id())
				.update();
			this.events.publishEvent(new AssignmentExtensionDueSoon(d.id(), d.assignmentId(), d.schoolId()));
		}
		return due.size();
	}

	private void move(AssignmentRow a, AssignmentStatus to, Instant publishAt, Instant publishedAt) {
		this.jdbc.sql("""
				update assignments set status = :status, publish_at = coalesce(:publishAt, publish_at),
				  published_at = coalesce(:publishedAt, published_at),
				  closed_at = case when :status = 'CLOSED' then now() when :status = 'PUBLISHED' then null else closed_at end,
				  updated_at = now(), version = version + 1
				where id = :id""")
			.param("id", a.id())
			.param("status", to.name())
			.param("publishAt", ts(publishAt))
			.param("publishedAt", ts(publishedAt))
			.update();
	}

	private void audit(String action, AssignmentRow a, String status) {
		this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS)
			.target("assignment", a.id())
			.school(a.schoolId())
			.metadata("classId", a.classId())
			.metadata("status", status));
	}

	/** Locks the row for the rest of the transaction and re-reads it (the status checks must see the latest state). */
	private AssignmentRow lock(AssignmentRow seen) {
		return this.jdbc.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS + " from assignments a where a.id = :id for update")
			.param("id", seen.id())
			.query(AssignmentRows::assignment)
			.single();
	}

	// --- validation ----------------------------------------------------------------------------

	private static String title(String raw) {
		String title = PlainText.clean(raw);
		if (title.isBlank() || PlainText.length(title) > 200) {
			throw ApiException.badRequest("assignments.title_invalid");
		}
		return title;
	}

	private static String text(String raw) {
		if (raw == null) {
			return null;
		}
		String text = PlainText.clean(raw);
		return text.isEmpty() ? null : text;
	}

	private static Set<SubmissionType> types(List<SubmissionType> requested) {
		if (requested == null || requested.isEmpty()) {
			return EnumSet.allOf(SubmissionType.class);
		}
		return EnumSet.copyOf(requested);
	}

	private static String joined(Set<SubmissionType> types) {
		return types.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
	}

	private static int attempts(Integer requested) {
		int n = (requested == null) ? 1 : requested;
		if (n < 1 || n > 10) {
			throw ApiException.badRequest("assignments.attempts_invalid");
		}
		return n;
	}

	private static <T> List<T> list(List<T> list) {
		return (list == null) ? List.of() : list;
	}

	/**
	 * The dates of a request. {@code create}: all the given dates are checked; otherwise only what the request changed (the caller
	 * passes null for what it does not change).
	 */
	private static void requireDates(Instant publishAt, Instant dueAt, boolean allowLate, Instant lateUntil, Instant now, boolean create) {
		if (dueAt != null && !dueAt.isAfter(now)) {
			throw ApiException.badRequest("assignments.due_in_past");
		}
		if (create && publishAt != null && dueAt != null && !dueAt.isAfter(publishAt)) {
			throw ApiException.badRequest("assignments.due_before_publish");
		}
		if (lateUntil != null && (!allowLate || (create && dueAt == null) || (dueAt != null && !lateUntil.isAfter(dueAt)))) {
			throw ApiException.badRequest("assignments.late_policy_invalid");
		}
	}

	private void requireSubject(UUID classId, UUID subjectId) {
		if (subjectId == null) {
			return;
		}
		boolean ok = this.jdbc.sql("select exists (select 1 from class_subjects where class_id = :class and subject_id = :subject)")
			.param("class", classId)
			.param("subject", subjectId)
			.query(Boolean.class)
			.single();
		if (!ok) {
			throw ApiException.badRequest("assignments.subject_invalid");
		}
	}

	private void requirePeriod(ClassRef cls, UUID periodId) {
		if (periodId == null) {
			return;
		}
		boolean ok = this.jdbc.sql("select exists (select 1 from academic_periods where id = :id and school_id = :school and academic_year_id = :year)")
			.param("id", periodId)
			.param("school", cls.schoolId())
			.param("year", cls.academicYearId())
			.query(Boolean.class)
			.single();
		if (!ok) {
			throw ApiException.badRequest("assignments.period_invalid");
		}
	}

	/** Every named student must be ACTIVE in the class. */
	private Set<UUID> targets(UUID classId, List<UUID> requested) {
		Set<UUID> ids = new LinkedHashSet<>(list(requested));
		if (ids.isEmpty()) {
			return ids;
		}
		List<UUID> found = this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE' and student_id in (:ids)")
			.param("class", classId)
			.param("ids", new ArrayList<>(ids))
			.query(UUID.class)
			.list();
		if (found.size() != ids.size()) {
			throw ApiException.badRequest("assignments.target_invalid");
		}
		return ids;
	}

	private void insertTargets(UUID assignmentId, UUID schoolId, Set<UUID> targets) {
		for (UUID student : targets) {
			this.jdbc.sql("insert into assignment_targets (assignment_id, student_id, school_id) values (:a, :s, :school)")
				.param("a", assignmentId)
				.param("s", student)
				.param("school", schoolId)
				.update();
		}
	}

}
