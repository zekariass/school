package com.nemaz.school.assignments.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentGradeChange;
import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentExtensionSummary;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupHistoryEntry;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupMarkAdjustment;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupMarkRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupMarkView;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupMemberView;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupUpdateRequest;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentGroupView;
import com.nemaz.school.assignments.application.AssignmentGroupModels.AssignmentStudentMarkView;
import com.nemaz.school.assignments.application.AssignmentGroupModels.ExtensionReason;
import com.nemaz.school.assignments.application.AssignmentGroupModels.GroupAction;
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
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The groups of a group assignment (plan M17c): the teacher forms them (the assignment's reviewing teachers only; students never
 * form or change a group), a student belongs to at most one group of an assignment, a group has at most the school's
 * {@code assignments.group.max_size} members (default 6), and every change to a group or its members is recorded in
 * {@code assignment_group_history} (ids and actions only), after the first hand-in too. A group that has a hand-in is never deleted.
 * One mark per group, adjustable per member, read only by the class's reviewing teachers and by the gradebook link
 * ({@code AssignmentMarks}).
 *
 * <p>
 * <b>What a caller reads of the groups:</b> a reviewing teacher every group with its members' names, its mark and its extension; a
 * student their own group with the members' names; a guardian the group of their own child with that child only, never the other
 * members, no mark and no extension; everybody else (assistants, managers, classmates) nothing. A group's label (at most 40
 * characters) and the members' names never reach the audit log, an event, a notification or a log; the audit rows carry ids and counts.
 */
@Service
public class AssignmentGroupService {

	static final int PER_DAY = 300;

	static final int MAX_GROUPS = 200;

	static final BigDecimal MAX_SCORE = new BigDecimal("99999.99");

	private final JdbcClient jdbc;

	private final AssignmentAccess access;

	private final AssignmentQueries assignments;

	private final AssignmentAudience audience;

	private final AssignmentGroupSettings settings;

	private final SchoolPeople people;

	private final AuditLog audit;

	private final RateLimiter limiter;

	private final Clock clock;

	private final GradebookFlow gradebook;

	AssignmentGroupService(JdbcClient jdbc, AssignmentAccess access, AssignmentQueries assignments, AssignmentAudience audience,
			AssignmentGroupSettings settings, SchoolPeople people, AuditLog audit, RateLimiter limiter, Clock clock, GradebookFlow gradebook) {
		this.gradebook = gradebook;
		this.jdbc = jdbc;
		this.access = access;
		this.assignments = assignments;
		this.audience = audience;
		this.settings = settings;
		this.people = people;
		this.audit = audit;
		this.limiter = limiter;
		this.clock = clock;
	}

	private record GroupRow(UUID id, UUID assignmentId, UUID schoolId, String name, Instant createdAt) {

		@Override
		public String toString() {
			return "GroupRow[" + this.id + "]";
		}

	}

	// --- writes ----------------------------------------------------------------------------------

	@Transactional
	public AssignmentGroupView create(CurrentUser user, UUID schoolId, UUID assignmentId, AssignmentGroupRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		requireOpenGroupWork(a);
		this.limiter.consume("assignment-group", user.userId().toString(), PER_DAY, Duration.ofDays(1), "assignments.rate_limited",
				RateLimiter.FailureMode.OPEN);
		AdvisoryLocks.acquire(this.jdbc, "assignment-groups:" + a.id());
		String name = name(r.name());
		int groups = this.jdbc.sql("select count(*) from assignment_groups where assignment_id = :a").param("a", a.id()).query(Integer.class).single();
		if (groups >= MAX_GROUPS) {
			throw ApiException.conflict("assignments.too_many_groups", MAX_GROUPS);
		}
		requireNameFree(a.id(), name, null);
		UUID id = Ids.newId();
		Set<UUID> members = members(a, id, r.memberIds(), Set.of());
		this.jdbc.sql("insert into assignment_groups (id, assignment_id, school_id, name, created_by) values (:id, :a, :school, :name, :user)")
			.param("id", id)
			.param("a", a.id())
			.param("school", schoolId)
			.param("name", name)
			.param("user", user.userId())
			.update();
		history(a, id, null, GroupAction.GROUP_CREATED, false, user);
		for (UUID member : members) {
			addMember(a, id, member, false, user);
		}
		this.audit.record(AuditEntry.of("assignment.group.create", AuditOutcome.SUCCESS)
			.target("assignment_group", id)
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("members", members.size()));
		return one(user, a, id);
	}

	@Transactional
	public AssignmentGroupView update(CurrentUser user, UUID schoolId, UUID assignmentId, UUID groupId, AssignmentGroupUpdateRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		requireOpenGroupWork(a);
		this.limiter.consume("assignment-group", user.userId().toString(), PER_DAY, Duration.ofDays(1), "assignments.rate_limited",
				RateLimiter.FailureMode.OPEN);
		AdvisoryLocks.acquire(this.jdbc, "assignment-groups:" + a.id());
		GroupRow group = requireGroup(a.id(), groupId);
		boolean renamed = false;
		if (r.name() != null) {
			String name = name(r.name());
			if (!name.equals(group.name())) {
				requireNameFree(a.id(), name, group.id());
				this.jdbc.sql("update assignment_groups set name = :name, updated_at = now(), version = version + 1 where id = :id")
					.param("id", group.id())
					.param("name", name)
					.update();
				history(a, group.id(), null, GroupAction.GROUP_RENAMED, handedIn(group.id()), user);
				renamed = true;
			}
		}
		int added = 0;
		int removed = 0;
		if (r.memberIds() != null) {
			Map<UUID, BigDecimal> marksBefore = this.gradebook.groupMarks(a.id());
			Set<UUID> current = new LinkedHashSet<>(memberIds(group.id()));
			Set<UUID> wanted = members(a, group.id(), r.memberIds(), current);
			boolean afterHandIn = handedIn(group.id());
			for (UUID member : current) {
				if (!wanted.contains(member)) {
					this.jdbc.sql("delete from assignment_group_members where group_id = :g and student_id = :s")
						.param("g", group.id())
						.param("s", member)
						.update();
					history(a, group.id(), member, GroupAction.MEMBER_REMOVED, afterHandIn, user);
					removed++;
				}
			}
			for (UUID member : wanted) {
				if (!current.contains(member)) {
					addMember(a, group.id(), member, afterHandIn, user);
					added++;
				}
			}
			this.gradebook.groupsChanged(user.userId(), a.id(), marksBefore);
		}
		this.audit.record(AuditEntry.of("assignment.group.update", AuditOutcome.SUCCESS)
			.target("assignment_group", group.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("renamed", renamed)
			.metadata("added", added)
			.metadata("removed", removed));
		return one(user, a, group.id());
	}

	/** A group that has a hand-in (even a draft) is never deleted: the children's work stays. */
	@Transactional
	public void delete(CurrentUser user, UUID schoolId, UUID assignmentId, UUID groupId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		requireOpenGroupWork(a);
		AdvisoryLocks.acquire(this.jdbc, "assignment-groups:" + a.id());
		GroupRow group = requireGroup(a.id(), groupId);
		if (handedIn(group.id())) {
			throw ApiException.conflict("assignments.group_has_work");
		}
		// an extension of the group goes with it, and says so in the history
		this.jdbc.sql("""
				insert into assignment_extension_history (assignment_id, school_id, group_id, action, old_due_at, old_late_until, reason_code, actor_id)
				select x.assignment_id, x.school_id, x.group_id, 'REMOVED', x.due_at, x.late_until, x.reason_code, :actor
				from assignment_extensions x where x.group_id = :g""")
			.param("g", group.id())
			.param("actor", user.userId())
			.update();
		int members = memberIds(group.id()).size();
		history(a, group.id(), null, GroupAction.GROUP_DELETED, false, user);
		Map<UUID, BigDecimal> marksBefore = this.gradebook.groupMarks(a.id());
		this.jdbc.sql("delete from assignment_groups where id = :id").param("id", group.id()).update();
		this.gradebook.groupsChanged(user.userId(), a.id(), marksBefore);
		this.audit.record(AuditEntry.of("assignment.group.delete", AuditOutcome.SUCCESS)
			.target("assignment_group", group.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("members", members));
	}

	/** Sets the mark of a group (replacing the previous one) with the members whose own score differs. */
	@Transactional
	public AssignmentGroupView putMark(CurrentUser user, UUID schoolId, UUID assignmentId, UUID groupId, AssignmentGroupMarkRequest r) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		requireMarkable(a);
		this.limiter.consume("assignment-group", user.userId().toString(), PER_DAY, Duration.ofDays(1), "assignments.rate_limited",
				RateLimiter.FailureMode.OPEN);
		AdvisoryLocks.acquire(this.jdbc, "assignment-groups:" + a.id());
		GroupRow group = requireGroup(a.id(), groupId);
		BigDecimal score = score(r.score());
		Map<UUID, BigDecimal> adjustments = new LinkedHashMap<>();
		Set<UUID> members = new HashSet<>(memberIds(group.id()));
		if (r.adjustments() != null) {
			for (AssignmentGroupMarkAdjustment adjustment : r.adjustments()) {
				if (adjustment.studentId() == null || !members.contains(adjustment.studentId())
						|| adjustments.put(adjustment.studentId(), score(adjustment.score())) != null) {
					throw ApiException.badRequest("assignments.mark_member_invalid");
				}
			}
		}
		this.jdbc.sql("""
				insert into assignment_group_marks (group_id, assignment_id, school_id, score, marked_by, marked_at)
				values (:g, :a, :school, :score, :user, :now)
				on conflict (group_id) do update set score = excluded.score, marked_by = excluded.marked_by, marked_at = excluded.marked_at""")
			.param("g", group.id())
			.param("a", a.id())
			.param("school", schoolId)
			.param("score", score)
			.param("user", user.userId())
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
		this.jdbc.sql("delete from assignment_group_mark_adjustments where group_id = :g").param("g", group.id()).update();
		for (Map.Entry<UUID, BigDecimal> adjustment : adjustments.entrySet()) {
			this.jdbc.sql("insert into assignment_group_mark_adjustments (group_id, student_id, score) values (:g, :s, :score)")
				.param("g", group.id())
				.param("s", adjustment.getKey())
				.param("score", adjustment.getValue())
				.update();
		}
		// every member, not only what changed: saving a group's mark again brings the gradebook back to it
		this.gradebook.changed(user.userId(), a.id(), members.stream()
			.sorted()
			.map((student) -> AssignmentGradeChange.score(student, adjustments.getOrDefault(student, score)))
			.toList());
		this.audit.record(AuditEntry.of("assignment.group.mark", AuditOutcome.SUCCESS)
			.target("assignment_group", group.id())
			.school(schoolId)
			.metadata("assignmentId", a.id())
			.metadata("adjustments", adjustments.size()));
		return one(user, a, group.id());
	}

	@Transactional
	public void deleteMark(CurrentUser user, UUID schoolId, UUID assignmentId, UUID groupId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		requireMarkable(a);
		AdvisoryLocks.acquire(this.jdbc, "assignment-groups:" + a.id());
		GroupRow group = requireGroup(a.id(), groupId);
		Map<UUID, BigDecimal> marksBefore = this.gradebook.groupMarks(a.id());
		int gone = this.jdbc.sql("delete from assignment_group_marks where group_id = :g").param("g", group.id()).update();
		if (gone == 0) {
			throw ApiException.notFound("assignments.mark_not_found");
		}
		this.gradebook.groupsChanged(user.userId(), a.id(), marksBefore);
		this.audit.record(AuditEntry.of("assignment.group.unmark", AuditOutcome.SUCCESS)
			.target("assignment_group", group.id())
			.school(schoolId)
			.metadata("assignmentId", a.id()));
	}

	// --- reads -----------------------------------------------------------------------------------

	/** The groups the caller may read (see the class comment): nothing readable is an empty list. */
	@Transactional(readOnly = true)
	public List<AssignmentGroupView> list(CurrentUser user, UUID schoolId, UUID assignmentId) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.require(user, schoolId, assignmentId);
		if (!a.groupWork()) {
			return List.of();
		}
		boolean reviewer = this.assignments.reviews(user, a.id());
		List<GroupRow> groups;
		Set<UUID> actors = Set.of();
		if (reviewer) {
			groups = this.jdbc.sql("select id, assignment_id, school_id, name, created_at from assignment_groups where assignment_id = :a order by lower(name), id")
				.param("a", a.id())
				.query(AssignmentGroupService::groupRow)
				.list();
		}
		else {
			actors = actors(user, a);
			if (actors.isEmpty()) {
				return List.of();
			}
			groups = this.jdbc.sql("""
					select g.id, g.assignment_id, g.school_id, g.name, g.created_at from assignment_groups g
					where g.assignment_id = :a and exists (select 1 from assignment_group_members m where m.group_id = g.id and m.student_id in (:actors))
					order by lower(g.name), g.id""")
				.param("a", a.id())
				.param("actors", new ArrayList<>(actors))
				.query(AssignmentGroupService::groupRow)
				.list();
		}
		return views(user, a, groups, reviewer, actors);
	}

	/** Who was added to and removed from the groups, newest first: the class's reviewing teachers only. */
	@Transactional(readOnly = true)
	public CursorPage<AssignmentGroupHistoryEntry> history(CurrentUser user, UUID schoolId, UUID assignmentId, String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		int size = Cursors.clampLimit(limit);
		String after = (cursor == null) ? null : Cursors.decode(cursor, 1).getFirst();
		List<AssignmentGroupHistoryEntry> rows = this.jdbc.sql("""
				select id, group_id, student_id, action, after_hand_in, actor_id, at from assignment_group_history
				where assignment_id = :a and (cast(:after as uuid) is null or id < cast(:after as uuid)) order by id desc limit :n""")
			.param("a", a.id())
			.param("after", after)
			.param("n", size + 1)
			.query((rs, i) -> new AssignmentGroupHistoryEntry(Rows.uuid(rs, "id"), Rows.uuid(rs, "group_id"), Rows.uuid(rs, "student_id"),
					GroupAction.valueOf(rs.getString("action")), rs.getBoolean("after_hand_in"), Rows.uuid(rs, "actor_id"), Rows.instant(rs, "at")))
			.list();
		return CursorPage.fromOverfetch(rows, size, (h) -> Cursors.encode(h.id().toString()));
	}

	// --- views -----------------------------------------------------------------------------------

	private AssignmentGroupView one(CurrentUser user, AssignmentRow a, UUID groupId) {
		GroupRow group = requireGroup(a.id(), groupId);
		return views(user, a, List.of(group), true, Set.of()).getFirst();
	}

	/** The students the caller acts for at the assignment (the caller as a student, their children as a guardian). */
	private Set<UUID> actors(CurrentUser user, AssignmentRow a) {
		return new HashSet<>(this.jdbc.sql("select x.student_id from assignments a cross join lateral (" + this.audience.actors("a")
				+ ") x where a.id = :id")
			.param("id", a.id())
			.param("au_user", user.userId())
			.query(UUID.class)
			.list());
	}

	private List<AssignmentGroupView> views(CurrentUser user, AssignmentRow a, List<GroupRow> groups, boolean reviewer, Set<UUID> actors) {
		if (groups.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = groups.stream().map(GroupRow::id).toList();
		Map<UUID, List<UUID>> membersOf = new LinkedHashMap<>();
		// a teacher sees every member; the children and families only those who are still in the class
		this.jdbc.sql("select m.group_id, m.student_id from assignment_group_members m where m.group_id in (:ids)" + (reviewer ? ""
				: " and exists (select 1 from class_students cs where cs.class_id = :class and cs.student_id = m.student_id and cs.status = 'ACTIVE')")
				+ " order by m.group_id, m.student_id")
			.param("ids", ids)
			.param("class", a.classId())
			.query((rs, i) -> {
				membersOf.computeIfAbsent(Rows.uuid(rs, "group_id"), (k) -> new ArrayList<>()).add(Rows.uuid(rs, "student_id"));
				return 0;
			})
			.list();
		// who is shown: a teacher every member, a member every member of their group, a guardian only their own children
		Map<UUID, List<UUID>> shown = new HashMap<>();
		Set<UUID> toName = new HashSet<>();
		for (GroupRow g : groups) {
			List<UUID> all = membersOf.getOrDefault(g.id(), List.of());
			List<UUID> visible = reviewer || all.contains(user.userId()) ? all : all.stream().filter(actors::contains).toList();
			shown.put(g.id(), visible);
			toName.addAll(visible);
		}
		Map<UUID, SchoolPeople.PersonCard> cards = this.people.cards(toName);
		// the latest hand-in of each group: a teacher never sees a draft
		Map<UUID, String> status = new HashMap<>();
		this.jdbc.sql("select distinct on (group_id) group_id, status from assignment_submissions where group_id in (:ids)"
				+ (reviewer ? " and status <> 'DRAFT'" : "") + " order by group_id, attempt_number desc")
			.param("ids", ids)
			.query((rs, i) -> {
				status.put(Rows.uuid(rs, "group_id"), rs.getString("status"));
				return 0;
			})
			.list();
		Map<UUID, AssignmentGroupMarkView> marks = reviewer ? marks(ids, membersOf) : Map.of();
		Map<UUID, AssignmentExtensionSummary> extensions = new HashMap<>();
		if (reviewer) {
			this.jdbc.sql("select id, group_id, due_at, late_until, reason_code from assignment_extensions where group_id in (:ids)")
				.param("ids", ids)
				.query((rs, i) -> {
					extensions.put(Rows.uuid(rs, "group_id"), new AssignmentExtensionSummary(Rows.uuid(rs, "id"), Rows.instant(rs, "due_at"),
							Rows.instant(rs, "late_until"), ExtensionReason.valueOf(rs.getString("reason_code"))));
					return 0;
				})
				.list();
		}
		List<AssignmentGroupView> views = new ArrayList<>();
		for (GroupRow g : groups) {
			List<AssignmentGroupMemberView> members = new ArrayList<>();
			for (UUID member : shown.get(g.id())) {
				SchoolPeople.PersonCard card = cards.get(member);
				members.add(new AssignmentGroupMemberView(member, (card == null) ? null : card.displayName()));
			}
			views.add(new AssignmentGroupView(g.id(), g.assignmentId(), g.name(), members, shown.get(g.id()).size(),
					status.getOrDefault(g.id(), "NOT_STARTED"), marks.get(g.id()), extensions.get(g.id()), g.createdAt()));
		}
		return views;
	}

	private Map<UUID, AssignmentGroupMarkView> marks(List<UUID> groupIds, Map<UUID, List<UUID>> membersOf) {
		record Mark(BigDecimal score, Instant at) {
		}
		Map<UUID, Mark> groupMarks = new HashMap<>();
		this.jdbc.sql("select group_id, score, marked_at from assignment_group_marks where group_id in (:ids)")
			.param("ids", groupIds)
			.query((rs, i) -> {
				groupMarks.put(Rows.uuid(rs, "group_id"), new Mark(rs.getBigDecimal("score"), Rows.instant(rs, "marked_at")));
				return 0;
			})
			.list();
		Map<UUID, Map<UUID, BigDecimal>> adjusted = new HashMap<>();
		if (!groupMarks.isEmpty()) {
			this.jdbc.sql("select group_id, student_id, score from assignment_group_mark_adjustments where group_id in (:ids) order by student_id")
				.param("ids", new ArrayList<>(groupMarks.keySet()))
				.query((rs, i) -> {
					adjusted.computeIfAbsent(Rows.uuid(rs, "group_id"), (k) -> new LinkedHashMap<>())
						.put(Rows.uuid(rs, "student_id"), rs.getBigDecimal("score"));
					return 0;
				})
				.list();
		}
		Map<UUID, AssignmentGroupMarkView> result = new HashMap<>();
		groupMarks.forEach((group, mark) -> {
			Map<UUID, BigDecimal> own = adjusted.getOrDefault(group, Map.of());
			List<AssignmentGroupMarkAdjustment> adjustments = own.entrySet().stream()
				.map((e) -> new AssignmentGroupMarkAdjustment(e.getKey(), e.getValue()))
				.toList();
			List<AssignmentStudentMarkView> perStudent = new ArrayList<>();
			for (UUID member : membersOf.getOrDefault(group, List.of())) {
				BigDecimal own1 = own.get(member);
				perStudent.add(new AssignmentStudentMarkView(member, (own1 != null) ? own1 : mark.score(), own1 != null));
			}
			result.put(group, new AssignmentGroupMarkView(mark.score(), adjustments, perStudent, mark.at()));
		});
		return result;
	}

	// --- rules -----------------------------------------------------------------------------------

	private static GroupRow groupRow(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new GroupRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "assignment_id"), Rows.uuid(rs, "school_id"), rs.getString("name"),
				Rows.instant(rs, "created_at"));
	}

	private GroupRow requireGroup(UUID assignmentId, UUID groupId) {
		return this.jdbc.sql("select id, assignment_id, school_id, name, created_at from assignment_groups where id = :g and assignment_id = :a")
			.param("g", groupId)
			.param("a", assignmentId)
			.query(AssignmentGroupService::groupRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("assignments.group_not_found"));
	}

	/** Groups are formed for a group assignment that is not ARCHIVED (before and after publishing). */
	private static void requireOpenGroupWork(AssignmentRow a) {
		if (!a.groupWork()) {
			throw ApiException.conflict("assignments.not_group_work");
		}
		if (a.status() == AssignmentStatus.ARCHIVED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
	}

	private static void requireMarkable(AssignmentRow a) {
		if (!a.groupWork()) {
			throw ApiException.conflict("assignments.not_group_work");
		}
		if (a.status() != AssignmentStatus.PUBLISHED && a.status() != AssignmentStatus.CLOSED) {
			throw ApiException.conflict("assignments.invalid_state");
		}
	}

	private static String name(String raw) {
		String name = PlainText.clean(raw);
		if (name.isBlank() || PlainText.length(name) > 40) {
			throw ApiException.badRequest("assignments.group_name_invalid");
		}
		return name;
	}

	private void requireNameFree(UUID assignmentId, String name, UUID exceptGroup) {
		boolean taken = this.jdbc.sql("""
				select exists (select 1 from assignment_groups where assignment_id = :a and lower(name) = lower(:name)
				  and (cast(:except as uuid) is null or id <> cast(:except as uuid)))""")
			.param("a", assignmentId)
			.param("name", name)
			.param("except", exceptGroup)
			.query(Boolean.class)
			.single();
		if (taken) {
			throw ApiException.conflict("assignments.group_name_taken");
		}
	}

	/**
	 * The members a request names, checked: at most the school's size, each an ACTIVE student of the class the assignment is addressed
	 * to, and none of them in another group of the assignment (a student is moved by taking them out of their group first). A member
	 * the group already has may stay listed even after they left the class (the list a teacher sends back is the one they were shown).
	 */
	private Set<UUID> members(AssignmentRow a, UUID groupId, List<UUID> requested, Set<UUID> current) {
		Set<UUID> ids = new LinkedHashSet<>((requested == null) ? List.<UUID>of() : requested);
		int max = this.settings.maxSize(a.schoolId());
		if (ids.size() > max) {
			throw ApiException.badRequest("assignments.group_too_large", max);
		}
		for (UUID id : ids) {
			if (id == null || (!current.contains(id) && (!this.access.addressedTo(a.id(), id) || !this.access.isSchoolStudent(a.schoolId(), id)))) {
				throw ApiException.badRequest("assignments.group_member_invalid");
			}
		}
		if (!ids.isEmpty()) {
			boolean elsewhere = this.jdbc.sql("""
					select exists (select 1 from assignment_group_members where assignment_id = :a and group_id <> :g and student_id in (:ids))""")
				.param("a", a.id())
				.param("g", groupId)
				.param("ids", new ArrayList<>(ids))
				.query(Boolean.class)
				.single();
			if (elsewhere) {
				throw ApiException.conflict("assignments.student_in_other_group");
			}
		}
		return ids;
	}

	private List<UUID> memberIds(UUID groupId) {
		return this.jdbc.sql("select student_id from assignment_group_members where group_id = :g order by student_id")
			.param("g", groupId)
			.query(UUID.class)
			.list();
	}

	private boolean handedIn(UUID groupId) {
		return this.jdbc.sql("select exists (select 1 from assignment_submissions where group_id = :g)")
			.param("g", groupId)
			.query(Boolean.class)
			.single();
	}

	private void addMember(AssignmentRow a, UUID groupId, UUID student, boolean afterHandIn, CurrentUser user) {
		this.jdbc.sql("insert into assignment_group_members (group_id, assignment_id, school_id, student_id, added_by) values (:g, :a, :school, :s, :user)")
			.param("g", groupId)
			.param("a", a.id())
			.param("school", a.schoolId())
			.param("s", student)
			.param("user", user.userId())
			.update();
		history(a, groupId, student, GroupAction.MEMBER_ADDED, afterHandIn, user);
	}

	private void history(AssignmentRow a, UUID groupId, UUID student, GroupAction action, boolean afterHandIn, CurrentUser user) {
		this.jdbc.sql("""
				insert into assignment_group_history (assignment_id, school_id, group_id, student_id, action, after_hand_in, actor_id)
				values (:a, :school, :g, :s, :action, :after, :user)""")
			.param("a", a.id())
			.param("school", a.schoolId())
			.param("g", groupId)
			.param("s", student)
			.param("action", action.name())
			.param("after", afterHandIn)
			.param("user", user.userId())
			.update();
	}

	/** A score: 0 to 99999.99 with at most two decimals. */
	private static BigDecimal score(BigDecimal raw) {
		if (raw == null || raw.signum() < 0 || raw.compareTo(MAX_SCORE) > 0 || raw.stripTrailingZeros().scale() > 2) {
			throw ApiException.badRequest("assignments.mark_invalid");
		}
		return raw.setScale(2, java.math.RoundingMode.UNNECESSARY);
	}

}
