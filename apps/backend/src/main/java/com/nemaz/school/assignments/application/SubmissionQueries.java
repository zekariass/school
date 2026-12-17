package com.nemaz.school.assignments.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.assignments.application.AssignmentAccess.Acting;
import com.nemaz.school.assignments.application.AssignmentAccess.Relation;
import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
import com.nemaz.school.assignments.application.AssignmentGroupModels.ContributionAction;
import com.nemaz.school.assignments.application.AssignmentGroupModels.SubmissionContributorView;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentFileView;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionCapabilities;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionRosterEntry;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionStatus;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionView;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
import com.nemaz.school.assignments.application.AssignmentRows.SubmissionRow;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading submissions, always through {@link AssignmentAudience#submissionReadable}: the student and their guardians (every attempt,
 * a DRAFT too), the members of a group (the group's shared hand-in; a member's guardian sees its state only, without text, files,
 * feedback or contributors), and the assignment's reviewers once an attempt is no longer a DRAFT. A teacher's roster shows each addressed student's latest attempt that is not a DRAFT (in a group
 * assignment: their group's), or NOT_STARTED.
 */
@Component
@Transactional(readOnly = true)
class SubmissionQueries {

	private final JdbcClient jdbc;

	private final AssignmentAudience audience;

	private final AssignmentAccess access;

	private final AssignmentFiles files;

	private final SchoolPeople people;

	private final EffectiveDeadlines deadlines;

	private final Clock clock;

	SubmissionQueries(JdbcClient jdbc, AssignmentAudience audience, AssignmentAccess access, AssignmentFiles files, SchoolPeople people,
			EffectiveDeadlines deadlines, Clock clock) {
		this.jdbc = jdbc;
		this.audience = audience;
		this.access = access;
		this.files = files;
		this.people = people;
		this.deadlines = deadlines;
		this.clock = clock;
	}

	/**
	 * Every attempt of the student at the assignments, oldest first: their own, and the shared hand-ins of the groups they belong to
	 * (callers authorize: this is not a visibility check).
	 */
	Map<UUID, List<SubmissionRow>> attemptsOf(UUID studentId, List<UUID> assignmentIds) {
		Map<UUID, List<SubmissionRow>> result = new LinkedHashMap<>();
		if (assignmentIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s where s.assignment_id in (:ids)"
				+ " and (s.student_id = :student or s.group_id = assignment_group_of(s.assignment_id, :student))"
				+ " order by s.assignment_id, s.attempt_number")
			.param("student", studentId)
			.param("ids", assignmentIds)
			.query(AssignmentRows::submission)
			.list()
			.forEach((s) -> result.computeIfAbsent(s.assignmentId(), (k) -> new ArrayList<>()).add(s));
		return result;
	}

	Optional<SubmissionRow> raw(UUID submissionId) {
		return this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s where s.id = :id")
			.param("id", submissionId)
			.query(AssignmentRows::submission)
			.optional();
	}

	/** One submission of the assignment if the caller may read it. */
	Optional<SubmissionRow> find(CurrentUser user, AssignmentRow assignment, UUID submissionId) {
		SqlFragment visible = this.audience.submissionReadable(user, "a", "s");
		return this.jdbc
			.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s join assignments a on a.id = s.assignment_id"
					+ " where s.id = :id and s.assignment_id = :a and (" + visible.sql() + ")")
			.param("id", submissionId)
			.param("a", assignment.id())
			.params(visible.params())
			.query(AssignmentRows::submission)
			.optional();
	}

	boolean reviewer(CurrentUser user, AssignmentRow a) {
		SqlFragment reviewers = this.audience.reviewers(user, "a");
		return this.jdbc.sql("select exists (select 1 from assignments a where a.id = :id and (" + reviewers.sql() + "))")
			.param("id", a.id())
			.params(reviewers.params())
			.query(Boolean.class)
			.single();
	}

	/**
	 * The attempts of one student at the assignment that the caller may read, oldest first: the student's own, and in a group assignment
	 * the shared hand-in of their group. Somebody who is not a reviewer and has no standing towards the student (a guardian of a
	 * teammate, a classmate) reads nothing of the student's group through this call.
	 */
	List<SubmissionRow> attemptsReadable(CurrentUser user, AssignmentRow assignment, UUID studentId) {
		if (assignment.groupWork() && !reviewer(user, assignment)
				&& this.access.relationTo(user, assignment.schoolId(), studentId) == Relation.NONE) {
			return List.of();
		}
		SqlFragment visible = this.audience.submissionReadable(user, "a", "s");
		return this.jdbc
			.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s join assignments a on a.id = s.assignment_id"
					+ " where s.assignment_id = :a and (s.student_id = :student or s.group_id = assignment_group_of(s.assignment_id, :student))"
					+ " and (" + visible.sql() + ") order by s.attempt_number")
			.param("a", assignment.id())
			.param("student", studentId)
			.params(visible.params())
			.query(AssignmentRows::submission)
			.list();
	}

	/** The latest attempt, whatever its state (a write path under a lock; callers authorize). */
	Optional<SubmissionRow> latest(UUID assignmentId, UUID studentId) {
		return this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS
				+ " from assignment_submissions s where s.assignment_id = :a and s.student_id = :student order by s.attempt_number desc limit 1")
			.param("a", assignmentId)
			.param("student", studentId)
			.query(AssignmentRows::submission)
			.optional();
	}

	/** The latest attempt of a group's shared hand-in, whatever its state (a write path under a lock; callers authorize). */
	Optional<SubmissionRow> latestOfGroup(UUID assignmentId, UUID groupId) {
		return this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS
				+ " from assignment_submissions s where s.assignment_id = :a and s.group_id = :g order by s.attempt_number desc limit 1")
			.param("a", assignmentId)
			.param("g", groupId)
			.query(AssignmentRows::submission)
			.optional();
	}

	Optional<SubmissionRow> byOp(UUID assignmentId, UUID studentId, UUID clientOpId) {
		return this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS
				+ " from assignment_submissions s where s.assignment_id = :a and s.student_id = :student and s.client_op_id = :op")
			.param("a", assignmentId)
			.param("student", studentId)
			.param("op", clientOpId)
			.query(AssignmentRows::submission)
			.optional();
	}

	Optional<SubmissionRow> byOpOfGroup(UUID assignmentId, UUID groupId, UUID clientOpId) {
		return this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS
				+ " from assignment_submissions s where s.assignment_id = :a and s.group_id = :g and s.client_op_id = :op")
			.param("a", assignmentId)
			.param("g", groupId)
			.param("op", clientOpId)
			.query(AssignmentRows::submission)
			.optional();
	}

	// --- the teacher's roster ------------------------------------------------------------------

	CursorPage<SubmissionRosterEntry> roster(CurrentUser user, AssignmentRow a, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		String after = (cursor == null) ? null : Cursors.decode(cursor, 1).getFirst();
		List<UUID> students = this.jdbc.sql("""
				select cs.student_id from class_students cs
				join school_students ss on ss.student_id = cs.student_id and ss.school_id = :school and ss.status = 'ACTIVE'
				where cs.class_id = :class and cs.status = 'ACTIVE'
				  and (:all or exists (select 1 from assignment_targets t where t.assignment_id = :a and t.student_id = cs.student_id))
				  and (cast(:after as uuid) is null or cs.student_id > cast(:after as uuid))
				order by cs.student_id limit :n""")
			.param("school", a.schoolId())
			.param("class", a.classId())
			.param("all", a.assignedToAll())
			.param("a", a.id())
			.param("after", after)
			.param("n", size + 1)
			.query(UUID.class)
			.list();
		CursorPage<UUID> page = CursorPage.fromOverfetch(students, size, (id) -> Cursors.encode(id.toString()));
		if (page.items().isEmpty()) {
			return new CursorPage<>(List.of(), null);
		}
		// the owner of each student's work: themself, or their group in a group assignment
		Map<UUID, UUID> groupOf = new HashMap<>();
		Map<UUID, String> groupNames = new HashMap<>();
		if (a.groupWork()) {
			this.jdbc.sql("select gm.student_id, gm.group_id, g.name from assignment_group_members gm join assignment_groups g on g.id = gm.group_id"
					+ " where gm.assignment_id = :a and gm.student_id in (:ids)")
				.param("a", a.id())
				.param("ids", page.items())
				.query((rs, i) -> {
					groupOf.put(Rows.uuid(rs, "student_id"), Rows.uuid(rs, "group_id"));
					groupNames.put(Rows.uuid(rs, "group_id"), rs.getString("name"));
					return 0;
				})
				.list();
		}
		Map<UUID, List<SubmissionRow>> byStudent = new LinkedHashMap<>();
		Map<UUID, List<SubmissionRow>> byGroup = new LinkedHashMap<>();
		this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s where s.assignment_id = :a"
				+ " and (s.student_id in (:ids) or s.group_id in (:groups)) and s.status <> 'DRAFT' order by s.attempt_number")
			.param("a", a.id())
			.param("ids", page.items())
			.param("groups", groupOf.isEmpty() ? List.of(UUID.randomUUID()) : List.copyOf(Set.copyOf(groupOf.values())))
			.query(AssignmentRows::submission)
			.list()
			.forEach((s) -> {
				if (s.groupId() != null) {
					byGroup.computeIfAbsent(s.groupId(), (k) -> new ArrayList<>()).add(s);
				}
				else {
					byStudent.computeIfAbsent(s.studentId(), (k) -> new ArrayList<>()).add(s);
				}
			});
		Map<UUID, SchoolPeople.PersonCard> cards = this.people.cards(page.items());
		Map<UUID, SubmissionRow> latest = new LinkedHashMap<>();
		Map<UUID, List<SubmissionRow>> mineOf = new HashMap<>();
		for (UUID id : page.items()) {
			UUID group = groupOf.get(id);
			List<SubmissionRow> mine = (group != null) ? byGroup.get(group) : byStudent.get(id);
			if (mine != null) {
				mineOf.put(id, mine);
				latest.put(mine.getLast().id(), mine.getLast());
			}
		}
		Map<UUID, SubmissionView> views = new HashMap<>();
		views(user, a, new ArrayList<>(latest.values())).forEach((v) -> views.put(v.id(), v));
		List<SubmissionRosterEntry> entries = new ArrayList<>();
		for (UUID id : page.items()) {
			List<SubmissionRow> mine = mineOf.get(id);
			SchoolPeople.PersonCard card = cards.get(id);
			UUID group = groupOf.get(id);
			entries.add(new SubmissionRosterEntry(id, (card == null) ? null : card.displayName(),
					(mine == null) ? "NOT_STARTED" : mine.getLast().status().name(), (mine == null) ? null : views.get(mine.getLast().id()),
					(mine == null) ? 0 : mine.size(), group, (group == null) ? null : groupNames.get(group)));
		}
		return new CursorPage<>(entries, page.nextCursor());
	}

	// --- views ---------------------------------------------------------------------------------

	SubmissionView view(CurrentUser user, AssignmentRow a, SubmissionRow s) {
		return views(user, a, List.of(s)).getFirst();
	}

	private record Contribution(UUID submissionId, UUID studentId, boolean onBehalf, ContributionAction action, int version, Instant at) {
	}

	List<SubmissionView> views(CurrentUser user, AssignmentRow a, List<SubmissionRow> rows) {
		if (rows.isEmpty()) {
			return List.of();
		}
		boolean reviewer = reviewer(user, a);
		Map<UUID, List<AssignmentFileView>> fileViews = this.files.viewsOf(Owner.SUBMISSION, rows.stream().map(SubmissionRow::id).toList());
		Map<UUID, Relation> relations = new HashMap<>();
		Map<UUID, Acting> acting = new HashMap<>();
		Map<UUID, String> groupNames = groupNames(rows);
		Map<UUID, List<Contribution>> contributions = new HashMap<>();
		List<UUID> groupRows = rows.stream().filter((s) -> s.groupId() != null).map(SubmissionRow::id).toList();
		if (!groupRows.isEmpty()) {
			this.jdbc.sql("select submission_id, student_id, on_behalf, action, version, at from submission_contributions"
					+ " where submission_id in (:ids) order by at, id")
				.param("ids", groupRows)
				.query((rs, i) -> {
					contributions.computeIfAbsent(Rows.uuid(rs, "submission_id"), (k) -> new ArrayList<>())
						.add(new Contribution(Rows.uuid(rs, "submission_id"), Rows.uuid(rs, "student_id"), rs.getBoolean("on_behalf"),
								ContributionAction.valueOf(rs.getString("action")), rs.getInt("version"), Rows.instant(rs, "at")));
					return 0;
				})
				.list();
		}
		Map<UUID, SchoolPeople.PersonCard> cards = new HashMap<>();
		if (!contributions.isEmpty()) {
			cards.putAll(this.people.cards(contributions.values().stream().flatMap(List::stream).map(Contribution::studentId).distinct().toList()));
		}
		Instant now = this.clock.instant();
		List<SubmissionView> views = new ArrayList<>();
		for (SubmissionRow s : rows) {
			UUID forStudent = s.studentId();
			Relation rel = Relation.NONE;
			if (!reviewer) {
				if (s.groupId() != null) {
					Acting act = acting.computeIfAbsent(s.groupId(), (g) -> this.access.actingFor(user, s.schoolId(), g).orElse(null));
					rel = (act == null) ? Relation.NONE : act.relation();
					forStudent = (act == null) ? null : act.studentId();
				}
				else {
					rel = relations.computeIfAbsent(s.studentId(), (id) -> this.access.relationTo(user, s.schoolId(), id));
				}
			}
			// A group's shared work (text, files, feedback, who contributed) is for its members and, once handed in, the reviewers.
			// Anybody else who sees the row (a member's guardian) gets its state only. The restrictive default: closed unless named here.
			boolean content = s.groupId() == null || rel == Relation.SELF || (reviewer && s.status() != SubmissionStatus.DRAFT);
			boolean writer = false;
			if (rel != Relation.NONE && (s.groupId() == null || rel == Relation.SELF) && s.status() == SubmissionStatus.DRAFT) {
				EffectiveDeadlines.Deadline deadline = (s.groupId() != null) ? this.deadlines.ofGroup(a.id(), s.groupId())
						: this.deadlines.of(a.id(), s.studentId());
				writer = EffectiveDeadlines.accepting(a, deadline, now);
			}
			SubmissionCapabilities caps = new SubmissionCapabilities(writer, writer,
					reviewer && s.status() == SubmissionStatus.SUBMITTED && a.status() != AssignmentStatus.DRAFT,
					reviewer && (s.status() == SubmissionStatus.MISSING || s.status() == SubmissionStatus.EXCUSED));
			String role = (s.submittedBy() == null) ? null : s.submittedBy().equals(s.studentId()) ? "STUDENT" : "GUARDIAN";
			UUID submittedBy = s.submittedBy();
			if (s.groupId() != null) {
				// who handed a group's work in: a member is a STUDENT, an adult acting for a member a GUARDIAN; a guardian only learns it when it was themself
				role = (s.submittedBy() == null) ? null : handedInOnBehalf(contributions.getOrDefault(s.id(), List.of())) ? "GUARDIAN" : "STUDENT";
				if (rel == Relation.GUARDIAN && s.submittedBy() != null && !s.submittedBy().equals(user.userId())
						&& !s.submittedBy().equals(forStudent)) {
					submittedBy = null;
				}
			}
			List<SubmissionContributorView> contributors = null;
			if (s.groupId() != null && content) {
				contributors = new ArrayList<>();
				for (Contribution c : contributions.getOrDefault(s.id(), List.of())) {
					SchoolPeople.PersonCard card = cards.get(c.studentId());
					contributors.add(new SubmissionContributorView(c.studentId(), (card == null) ? null : card.displayName(), c.onBehalf(),
							c.action(), c.version(), c.at()));
				}
			}
			views.add(new SubmissionView(s.id(), s.assignmentId(), s.studentId(), s.groupId(),
					(s.groupId() == null) ? null : groupNames.get(s.groupId()), s.attemptNumber(), s.status(), s.late(),
					content ? s.textContent() : null, submittedBy, role, s.submittedAt(), s.returnedAt(), content ? s.feedback() : null,
					s.createdAt(), content ? fileViews.getOrDefault(s.id(), List.of()) : List.of(), caps, s.version(), contributors));
		}
		return views;
	}

	/** The hand-in of a group was made by an adult for a member (the last SUBMIT contribution says so). */
	private static boolean handedInOnBehalf(List<Contribution> contributions) {
		for (int i = contributions.size() - 1; i >= 0; i--) {
			if (contributions.get(i).action() == ContributionAction.SUBMIT) {
				return contributions.get(i).onBehalf();
			}
		}
		return false;
	}

	private Map<UUID, String> groupNames(List<SubmissionRow> rows) {
		Map<UUID, String> names = new HashMap<>();
		List<UUID> ids = rows.stream().map(SubmissionRow::groupId).filter(java.util.Objects::nonNull).distinct().toList();
		if (!ids.isEmpty()) {
			this.jdbc.sql("select id, name from assignment_groups where id in (:ids)")
				.param("ids", ids)
				.query((rs, i) -> {
					names.put(Rows.uuid(rs, "id"), rs.getString("name"));
					return 0;
				})
				.list();
		}
		return names;
	}

}
