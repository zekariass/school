package com.nemaz.school.assignments.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The deadline of one student (or one group) at an assignment: <b>the one definition every reader uses</b> (plan M17c). The
 * formula lives in the database ({@code assignment_effective_due}, {@code assignment_effective_late_until},
 * {@code assignment_due_with}, {@code assignment_late_until_with}): the late rule at a hand-in, the "due" state of a student,
 * the calendar source, the reminders, the notifications and the guardian view either call those functions inside their SQL or
 * ask this component, which calls them. Nothing else computes a deadline.
 *
 * <p>
 * An extension only widens: the due date is the later of the assignment's and the extension's, and open-ended late work stays
 * open-ended. {@link #accepting} is the one rule "does the assignment take work at this moment with this deadline".
 */
@Component
@Transactional(readOnly = true)
class EffectiveDeadlines {

	/** The deadline that applies, and whether an extension is behind it. */
	record Deadline(Instant dueAt, Instant lateUntil, boolean extended) {
	}

	private final JdbcClient jdbc;

	EffectiveDeadlines(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The deadline of the student (their own extension, or their group's in a group assignment). */
	Deadline of(UUID assignmentId, UUID studentId) {
		return this.jdbc.sql("""
				select assignment_effective_due(:a, :s) as due, assignment_effective_late_until(:a, :s) as late,
				  assignment_extension_id(:a, :s) is not null as ext""")
			.param("a", assignmentId)
			.param("s", studentId)
			.query((rs, i) -> new Deadline(Rows.instant(rs, "due"), Rows.instant(rs, "late"), rs.getBoolean("ext")))
			.single();
	}

	/** The deadline of a group's shared hand-in (the group's extension, if any). */
	Deadline ofGroup(UUID assignmentId, UUID groupId) {
		Optional<UUID> extension = this.jdbc.sql("select id from assignment_extensions where assignment_id = :a and group_id = :g")
			.param("a", assignmentId)
			.param("g", groupId)
			.query(UUID.class)
			.optional();
		return this.jdbc.sql("select assignment_due_with(:a, cast(:x as uuid)) as due, assignment_late_until_with(:a, cast(:x as uuid)) as late")
			.param("a", assignmentId)
			.param("x", extension.orElse(null))
			.query((rs, i) -> new Deadline(Rows.instant(rs, "due"), Rows.instant(rs, "late"), extension.isPresent()))
			.single();
	}

	/** The assignment's own deadline (what a reviewing teacher reads), with no extension behind it. */
	static Deadline ofAssignment(AssignmentRows.AssignmentRow a) {
		return new Deadline(a.dueAt(), a.lateUntil(), false);
	}

	/**
	 * Whether work is taken at {@code now}: the assignment is PUBLISHED (not closed, a draft or archived) and it is before the due
	 * date, or after it while late work is allowed and the last day for it has not passed.
	 */
	static boolean accepting(boolean published, boolean allowLate, Deadline deadline, Instant now) {
		if (!published) {
			return false;
		}
		if (deadline.dueAt() == null || !now.isAfter(deadline.dueAt())) {
			return true;
		}
		return allowLate && (deadline.lateUntil() == null || !now.isAfter(deadline.lateUntil()));
	}

	static boolean accepting(AssignmentRows.AssignmentRow a, Deadline deadline, Instant now) {
		return accepting(a.status() == AssignmentModels.AssignmentStatus.PUBLISHED, a.allowLate(), deadline, now);
	}

}
