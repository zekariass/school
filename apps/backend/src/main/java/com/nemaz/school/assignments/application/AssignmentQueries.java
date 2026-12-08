package com.nemaz.school.assignments.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.assignments.application.AssignmentAccess.Relation;
import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentDeadlineView;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentCapabilities;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentFileView;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentView;
import com.nemaz.school.assignments.application.AssignmentModels.StudentAssignmentEntry;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionStatus;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionView;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
import com.nemaz.school.assignments.application.AssignmentRows.SubmissionRow;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading assignments: the single read, the class list and a student's list, always through the one visibility predicate of
 * {@link AssignmentAudience}. An assignment the caller may not see is 404 {@code assignments.not_found}, exactly like an unknown id.
 */
@Service
@Transactional(readOnly = true)
public class AssignmentQueries {

	private final JdbcClient jdbc;

	private final AssignmentAudience audience;

	private final AssignmentAccess access;

	private final AssignmentFiles files;

	private final SubmissionQueries submissions;

	private final AssignmentGroupSettings groupSettings;

	private final Clock clock;

	AssignmentQueries(JdbcClient jdbc, AssignmentAudience audience, AssignmentAccess access, AssignmentFiles files,
			SubmissionQueries submissions, AssignmentGroupSettings groupSettings, Clock clock) {
		this.groupSettings = groupSettings;
		this.jdbc = jdbc;
		this.audience = audience;
		this.access = access;
		this.files = files;
		this.submissions = submissions;
		this.clock = clock;
	}

	// --- one assignment ------------------------------------------------------------------------

	/** The assignment whatever the caller may see (callers authorize). */
	Optional<AssignmentRow> raw(UUID assignmentId) {
		return this.jdbc.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS + " from assignments a where a.id = :id")
			.param("id", assignmentId)
			.query(AssignmentRows::assignment)
			.optional();
	}

	/** The assignment of the school if the caller may see it; empty otherwise (answer 404). */
	Optional<AssignmentRow> find(CurrentUser user, UUID schoolId, UUID assignmentId) {
		SqlFragment visible = this.audience.readable(user, "a");
		return this.jdbc
			.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS + " from assignments a where a.id = :id and a.school_id = :school and ("
					+ visible.sql() + ")")
			.param("id", assignmentId)
			.param("school", schoolId)
			.params(visible.params())
			.query(AssignmentRows::assignment)
			.optional();
	}

	AssignmentRow require(CurrentUser user, UUID schoolId, UUID assignmentId) {
		return find(user, schoolId, assignmentId).orElseThrow(() -> ApiException.notFound("assignments.not_found"));
	}

	/** The assignment, or 403 {@code assignments.not_allowed} when the caller sees it but does not review it (404 when they do not see it). */
	AssignmentRow requireReviewer(CurrentUser user, UUID schoolId, UUID assignmentId) {
		AssignmentRow row = require(user, schoolId, assignmentId);
		if (!reviews(user, row.id())) {
			throw ApiException.forbidden("assignments.not_allowed");
		}
		return row;
	}

	boolean reviews(CurrentUser user, UUID assignmentId) {
		SqlFragment reviewers = this.audience.reviewers(user, "a");
		return this.jdbc.sql("select exists (select 1 from assignments a where a.id = :id and (" + reviewers.sql() + "))")
			.param("id", assignmentId)
			.params(reviewers.params())
			.query(Boolean.class)
			.single();
	}

	public AssignmentView get(CurrentUser user, UUID schoolId, UUID assignmentId) {
		this.access.requireSchool(user, schoolId);
		return view(user, require(user, schoolId, assignmentId));
	}

	// --- lists ---------------------------------------------------------------------------------

	/** The assignments of a class the caller may see, newest first. A status filter is optional. */
	public CursorPage<AssignmentView> listClass(CurrentUser user, UUID schoolId, UUID classId, AssignmentStatus status, String cursor,
			Integer limit) {
		this.access.requireSchool(user, schoolId);
		this.access.viewableClass(user, schoolId, classId);
		int size = Cursors.clampLimit(limit);
		SqlFragment visible = this.audience.readable(user, "a");
		List<AssignmentRow> rows = this.jdbc.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS
				+ " from assignments a where a.class_id = :class and a.school_id = :school and (cast(:status as text) is null or a.status = cast(:status as text))"
				+ " and (cast(:after as uuid) is null or a.id < cast(:after as uuid)) and (" + visible.sql() + ") order by a.id desc limit :n")
			.param("class", classId)
			.param("school", schoolId)
			.param("status", (status == null) ? null : status.name())
			.param("after", after(cursor))
			.param("n", size + 1)
			.params(visible.params())
			.query(AssignmentRows::assignment)
			.list();
		CursorPage<AssignmentRow> page = CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(r.id().toString()));
		return new CursorPage<>(views(user, page.items()), page.nextCursor());
	}

	/**
	 * A student's assignments with the student's latest attempt of each: the student themself, or a guardian with an ACTIVE unrestricted
	 * link that allows academics (anybody else: 404 {@code assignments.student_not_found}). Only PUBLISHED and CLOSED assignments
	 * addressed to the student; newest first.
	 */
	public CursorPage<StudentAssignmentEntry> listForStudent(CurrentUser user, UUID schoolId, UUID studentId, AssignmentStatus status,
			String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		if (this.access.relationTo(user, schoolId, studentId) == Relation.NONE) {
			throw ApiException.notFound("assignments.student_not_found");
		}
		if (status != null && status != AssignmentStatus.PUBLISHED && status != AssignmentStatus.CLOSED) {
			throw ApiException.badRequest("assignments.status_invalid");
		}
		int size = Cursors.clampLimit(limit);
		SqlFragment visible = this.audience.readable(user, "a");
		List<AssignmentRow> rows = this.jdbc.sql("select " + AssignmentRows.ASSIGNMENT_COLUMNS + """
				 from assignments a
				where a.school_id = :school and a.status in ('PUBLISHED', 'CLOSED') and (cast(:status as text) is null or a.status = cast(:status as text))
				  and exists (select 1 from class_students cs where cs.class_id = a.class_id and cs.student_id = :student and cs.status = 'ACTIVE')
				  and (a.assigned_to_all or exists (select 1 from assignment_targets t where t.assignment_id = a.id and t.student_id = :student))
				  and (cast(:after as uuid) is null or a.id < cast(:after as uuid)) and (""" + visible.sql() + ") order by a.id desc limit :n")
			.param("school", schoolId)
			.param("student", studentId)
			.param("status", (status == null) ? null : status.name())
			.param("after", after(cursor))
			.param("n", size + 1)
			.params(visible.params())
			.query(AssignmentRows::assignment)
			.list();
		CursorPage<AssignmentRow> page = CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(r.id().toString()));
		List<AssignmentView> views = views(user, page.items());
		Map<UUID, List<SubmissionRow>> attempts = this.submissions.attemptsOf(studentId, page.items().stream().map(AssignmentRow::id).toList());
		List<StudentAssignmentEntry> entries = new ArrayList<>();
		for (int i = 0; i < views.size(); i++) {
			AssignmentRow row = page.items().get(i);
			List<SubmissionRow> mine = attempts.getOrDefault(row.id(), List.of());
			SubmissionRow latest = mine.isEmpty() ? null : mine.getLast();
			SubmissionView latestView = (latest == null) ? null : this.submissions.view(user, row, latest);
			// the student's own deadline (their extension or their group's) is the one the view carries for them
			// a group's work is started by the member themself, never by a guardian
			boolean acceptingForStudent = (!row.groupWork() || studentId.equals(user.userId())) && views.get(i).myDeadlines() != null
					&& views.get(i).myDeadlines().stream().anyMatch((d) -> d.studentId().equals(studentId) && d.accepting());
			entries.add(new StudentAssignmentEntry(views.get(i), latestView, mine.size(), canStartAttempt(row, acceptingForStudent, latest)));
		}
		return new CursorPage<>(entries, page.nextCursor());
	}

	private static String after(String cursor) {
		return (cursor == null) ? null : Cursors.decode(cursor, 1).getFirst();
	}

	// --- views ---------------------------------------------------------------------------------

	/** Whether the assignment takes work at {@code now} by its own deadline (what a reviewing teacher reads); a student's is {@link EffectiveDeadlines}. */
	static boolean accepting(AssignmentRow a, Instant now) {
		return EffectiveDeadlines.accepting(a, EffectiveDeadlines.ofAssignment(a), now);
	}

	/**
	 * Whether a new attempt can start: work is accepted for the student (their own deadline applies, and in a group assignment they
	 * have a group), and nothing started yet or the teacher asked for a resubmission and attempts are left.
	 */
	static boolean canStartAttempt(AssignmentRow a, boolean acceptingForStudent, SubmissionRow latest) {
		if (!acceptingForStudent) {
			return false;
		}
		return latest == null || (latest.status() == SubmissionStatus.RESUBMIT_REQUESTED && latest.attemptNumber() < a.maxAttempts());
	}

	AssignmentView view(CurrentUser user, AssignmentRow row) {
		return views(user, List.of(row)).getFirst();
	}

	List<AssignmentView> views(CurrentUser user, List<AssignmentRow> rows) {
		if (rows.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = rows.stream().map(AssignmentRow::id).toList();
		Map<UUID, String[]> names = new HashMap<>();
		this.jdbc.sql("""
				select a.id, c.name as class_name, sb.name as subject_name from assignments a join classes c on c.id = a.class_id
				left join subjects sb on sb.id = a.subject_id where a.id in (:ids)""")
			.param("ids", ids)
			.query((rs, i) -> {
				names.put(Rows.uuid(rs, "id"), new String[] { rs.getString("class_name"), rs.getString("subject_name") });
				return 0;
			})
			.list();
		Set<UUID> reviewing = idsWhere(ids, this.audience.reviewers(user, "a"));
		Set<UUID> addressed = idsWhere(ids, this.audience.addressed(user, "a"));
		Map<UUID, List<AssignmentFileView>> fileViews = this.files.viewsOf(Owner.ASSIGNMENT, ids);
		Map<UUID, List<UUID>> targets = new LinkedHashMap<>();
		if (!reviewing.isEmpty()) {
			this.jdbc.sql("select assignment_id, student_id from assignment_targets where assignment_id in (:ids) order by assignment_id, student_id")
				.param("ids", new ArrayList<>(reviewing))
				.query((rs, i) -> {
					targets.computeIfAbsent(Rows.uuid(rs, "assignment_id"), (k) -> new ArrayList<>()).add(Rows.uuid(rs, "student_id"));
					return 0;
				})
				.list();
		}
		Instant now = this.clock.instant();
		Map<UUID, List<AssignmentDeadlineView>> mine = deadlinesOfActors(user, rows, addressed, now);
		List<AssignmentView> views = new ArrayList<>();
		for (AssignmentRow a : rows) {
			boolean reviewer = reviewing.contains(a.id());
			// a student or guardian is told whether work is taken with THEIR child's deadline; everybody else by the assignment's own
			List<AssignmentDeadlineView> own = mine.get(a.id());
			boolean accepting = (own != null) ? own.stream().anyMatch(AssignmentDeadlineView::accepting) : accepting(a, now);
			AssignmentStatus s = a.status();
			// who may hand in: a child's own deadline must still take work, and in group work only the member themself writes
			boolean maySubmit = own != null && own.stream()
				.anyMatch((d) -> d.accepting() && (!a.groupWork() || d.studentId().equals(user.userId())));
			AssignmentCapabilities caps = new AssignmentCapabilities(reviewer && s != AssignmentStatus.ARCHIVED,
					reviewer && (s == AssignmentStatus.DRAFT || s == AssignmentStatus.SCHEDULED), reviewer && s == AssignmentStatus.PUBLISHED,
					reviewer && (s == AssignmentStatus.PUBLISHED || s == AssignmentStatus.CLOSED),
					reviewer && (s == AssignmentStatus.DRAFT || s == AssignmentStatus.SCHEDULED),
					reviewer && s != AssignmentStatus.DRAFT && s != AssignmentStatus.SCHEDULED, maySubmit);
			String[] n = names.getOrDefault(a.id(), new String[2]);
			views.add(new AssignmentView(a.id(), a.schoolId(), a.classId(), n[0], a.subjectId(), n[1], a.academicPeriodId(), a.type(),
					a.title(), a.instructions(), a.submissionTypes().stream().sorted().toList(), a.publishAt(), a.dueAt(), a.allowLate(),
					a.lateUntil(), a.maxAttempts(), a.assignedToAll(), a.status(), a.publishedAt(), a.closedAt(), a.createdBy(),
					a.createdAt(), fileViews.getOrDefault(a.id(), List.of()), reviewer ? targets.getOrDefault(a.id(), List.of()) : null,
					a.groupWork(), (reviewer && a.groupWork()) ? this.groupSettings.maxSize(a.schoolId()) : null, own, accepting, caps));
		}
		return views;
	}

	/**
	 * The deadline of each child the caller acts for (themself as a student, their children as a guardian) at each assignment that is
	 * addressed to them, through the one effective-deadline definition (the SQL functions): the assignment's own, or the extension
	 * of the child or their group. An assignment the caller has no child in is absent.
	 */
	private Map<UUID, List<AssignmentDeadlineView>> deadlinesOfActors(CurrentUser user, List<AssignmentRow> rows, Set<UUID> addressed,
			Instant now) {
		Map<UUID, List<AssignmentDeadlineView>> result = new HashMap<>();
		if (addressed.isEmpty()) {
			return result;
		}
		Map<UUID, AssignmentRow> byId = new HashMap<>();
		rows.forEach((r) -> byId.put(r.id(), r));
		this.jdbc.sql("select a.id as assignment_id, x.student_id, assignment_effective_due(a.id, x.student_id) as due,"
				+ " assignment_effective_late_until(a.id, x.student_id) as late, assignment_extension_id(a.id, x.student_id) is not null as ext,"
				+ " (not a.group_work or assignment_group_of(a.id, x.student_id) is not null) as has_group"
				+ " from assignments a cross join lateral (" + this.audience.actors("a") + ") x where a.id in (:ids) order by a.id, x.student_id")
			.param("ids", new ArrayList<>(addressed))
			.param("au_user", user.userId())
			.query((rs, i) -> {
				AssignmentRow a = byId.get(Rows.uuid(rs, "assignment_id"));
				EffectiveDeadlines.Deadline deadline = new EffectiveDeadlines.Deadline(Rows.instant(rs, "due"), Rows.instant(rs, "late"),
						rs.getBoolean("ext"));
				boolean accepting = rs.getBoolean("has_group") && EffectiveDeadlines.accepting(a, deadline, now);
				result.computeIfAbsent(a.id(), (k) -> new ArrayList<>())
					.add(new AssignmentDeadlineView(Rows.uuid(rs, "student_id"), deadline.dueAt(), deadline.lateUntil(), deadline.extended(),
							accepting));
				return 0;
			})
			.list();
		return result;
	}

	private Set<UUID> idsWhere(List<UUID> ids, SqlFragment fragment) {
		return new HashSet<>(this.jdbc.sql("select a.id from assignments a where a.id in (:ids) and (" + fragment.sql() + ")")
			.param("ids", ids)
			.params(fragment.params())
			.query(UUID.class)
			.list());
	}

}
