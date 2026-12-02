package com.nemaz.school.assignments.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.assignments.application.AssignmentAccess.Relation;
import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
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
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading submissions, always through {@link AssignmentAudience#submissionReadable}: the student and their guardians (every attempt,
 * a DRAFT too), and the assignment's reviewers once an attempt is no longer a DRAFT. A teacher's roster shows each addressed student's
 * latest attempt that is not a DRAFT, or NOT_STARTED.
 */
@Component
@Transactional(readOnly = true)
class SubmissionQueries {

	private final JdbcClient jdbc;

	private final AssignmentAudience audience;

	private final AssignmentAccess access;

	private final AssignmentFiles files;

	private final SchoolPeople people;

	private final Clock clock;

	SubmissionQueries(JdbcClient jdbc, AssignmentAudience audience, AssignmentAccess access, AssignmentFiles files, SchoolPeople people,
			Clock clock) {
		this.jdbc = jdbc;
		this.audience = audience;
		this.access = access;
		this.files = files;
		this.people = people;
		this.clock = clock;
	}

	/** Every attempt of the student at the assignments, oldest first (callers authorize: this is not a visibility check). */
	Map<UUID, List<SubmissionRow>> attemptsOf(UUID studentId, List<UUID> assignmentIds) {
		Map<UUID, List<SubmissionRow>> result = new LinkedHashMap<>();
		if (assignmentIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS
				+ " from assignment_submissions s where s.student_id = :student and s.assignment_id in (:ids) order by s.assignment_id, s.attempt_number")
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

	/** The attempts of one student at the assignment that the caller may read, oldest first. */
	List<SubmissionRow> attemptsReadable(CurrentUser user, AssignmentRow assignment, UUID studentId) {
		SqlFragment visible = this.audience.submissionReadable(user, "a", "s");
		return this.jdbc
			.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s join assignments a on a.id = s.assignment_id"
					+ " where s.assignment_id = :a and s.student_id = :student and (" + visible.sql() + ") order by s.attempt_number")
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

	Optional<SubmissionRow> byOp(UUID assignmentId, UUID studentId, UUID clientOpId) {
		return this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS
				+ " from assignment_submissions s where s.assignment_id = :a and s.student_id = :student and s.client_op_id = :op")
			.param("a", assignmentId)
			.param("student", studentId)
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
		Map<UUID, List<SubmissionRow>> attempts = new LinkedHashMap<>();
		this.jdbc.sql("select " + AssignmentRows.SUBMISSION_COLUMNS + " from assignment_submissions s where s.assignment_id = :a"
				+ " and s.student_id in (:ids) and s.status <> 'DRAFT' order by s.student_id, s.attempt_number")
			.param("a", a.id())
			.param("ids", page.items())
			.query(AssignmentRows::submission)
			.list()
			.forEach((s) -> attempts.computeIfAbsent(s.studentId(), (k) -> new ArrayList<>()).add(s));
		Map<UUID, SchoolPeople.PersonCard> cards = this.people.cards(page.items());
		List<SubmissionRow> latest = new ArrayList<>();
		page.items().forEach((id) -> {
			List<SubmissionRow> mine = attempts.get(id);
			if (mine != null) {
				latest.add(mine.getLast());
			}
		});
		Map<UUID, SubmissionView> views = new HashMap<>();
		views(user, a, latest).forEach((v) -> views.put(v.studentId(), v));
		List<SubmissionRosterEntry> entries = new ArrayList<>();
		for (UUID id : page.items()) {
			List<SubmissionRow> mine = attempts.get(id);
			SchoolPeople.PersonCard card = cards.get(id);
			entries.add(new SubmissionRosterEntry(id, (card == null) ? null : card.displayName(),
					(mine == null) ? "NOT_STARTED" : mine.getLast().status().name(), views.get(id), (mine == null) ? 0 : mine.size()));
		}
		return new CursorPage<>(entries, page.nextCursor());
	}

	// --- views ---------------------------------------------------------------------------------

	SubmissionView view(CurrentUser user, AssignmentRow a, SubmissionRow s) {
		return views(user, a, List.of(s)).getFirst();
	}

	List<SubmissionView> views(CurrentUser user, AssignmentRow a, List<SubmissionRow> rows) {
		if (rows.isEmpty()) {
			return List.of();
		}
		SqlFragment reviewers = this.audience.reviewers(user, "a");
		boolean reviewer = this.jdbc.sql("select exists (select 1 from assignments a where a.id = :id and (" + reviewers.sql() + "))")
			.param("id", a.id())
			.params(reviewers.params())
			.query(Boolean.class)
			.single();
		Map<UUID, List<AssignmentFileView>> fileViews = this.files.viewsOf(Owner.SUBMISSION, rows.stream().map(SubmissionRow::id).toList());
		Map<UUID, Relation> relations = new HashMap<>();
		Instant now = this.clock.instant();
		boolean accepting = AssignmentQueries.accepting(a, now);
		List<SubmissionView> views = new ArrayList<>();
		for (SubmissionRow s : rows) {
			Relation rel = reviewer ? Relation.NONE
					: relations.computeIfAbsent(s.studentId(), (id) -> this.access.relationTo(user, s.schoolId(), id));
			boolean writer = rel != Relation.NONE && s.status() == SubmissionStatus.DRAFT && accepting;
			SubmissionCapabilities caps = new SubmissionCapabilities(writer, writer,
					reviewer && s.status() == SubmissionStatus.SUBMITTED && a.status() != AssignmentStatus.DRAFT,
					reviewer && (s.status() == SubmissionStatus.MISSING || s.status() == SubmissionStatus.EXCUSED));
			String role = (s.submittedBy() == null) ? null : s.submittedBy().equals(s.studentId()) ? "STUDENT" : "GUARDIAN";
			views.add(new SubmissionView(s.id(), s.assignmentId(), s.studentId(), s.attemptNumber(), s.status(), s.late(), s.textContent(),
					s.submittedBy(), role, s.submittedAt(), s.returnedAt(), s.feedback(), s.createdAt(),
					fileViews.getOrDefault(s.id(), List.of()), caps));
		}
		return views;
	}

}
