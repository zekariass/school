package com.nemaz.school.assignments.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentGradeChange;
import com.nemaz.school.assignments.AssignmentGradebook;
import com.nemaz.school.assignments.AssignmentMarks;
import com.nemaz.school.assignments.AssignmentStudentMark;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Carries the changes of an assignment's grades to the gradebook ({@link AssignmentGradebook}), inside the change's own transaction:
 * a refusal there (published or finalised marks) rolls the whole change back.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class GradebookFlow {

	private final JdbcClient jdbc;

	private final AssignmentGradebook gradebook;

	private final AssignmentMarks marks;

	GradebookFlow(JdbcClient jdbc, AssignmentGradebook gradebook, AssignmentMarks marks) {
		this.jdbc = jdbc;
		this.gradebook = gradebook;
		this.marks = marks;
	}

	boolean counts(UUID assignmentId) {
		return this.gradebook.counts(assignmentId);
	}

	void changed(UUID actorId, UUID assignmentId, List<AssignmentGradeChange> changes) {
		if (changes.isEmpty()) {
			return;
		}
		// waits for a link that is being made, so that it cannot miss this change (see GradebookSourcePort)
		this.jdbc.sql("select 1 from assignments where id = :id for share").param("id", assignmentId).query(Integer.class).single();
		this.gradebook.gradesChanged(actorId, assignmentId, changes);
	}

	/** The per-student marks of the groups as they are now, to be compared after a change with {@link #groupsChanged}. */
	Map<UUID, BigDecimal> groupMarks(UUID assignmentId) {
		Map<UUID, BigDecimal> result = new LinkedHashMap<>();
		for (AssignmentStudentMark m : this.marks.studentMarks(assignmentId)) {
			result.put(m.studentId(), m.score());
		}
		return result;
	}

	/** Sends what differs between {@code before} and now: a new or changed score, or one that no longer applies. */
	void groupsChanged(UUID actorId, UUID assignmentId, Map<UUID, BigDecimal> before) {
		Map<UUID, BigDecimal> after = groupMarks(assignmentId);
		List<AssignmentGradeChange> changes = new ArrayList<>();
		after.forEach((student, score) -> {
			BigDecimal old = before.get(student);
			if (old == null || old.compareTo(score) != 0) {
				changes.add(AssignmentGradeChange.score(student, score));
			}
		});
		before.keySet()
			.stream()
			.filter((student) -> !after.containsKey(student))
			.forEach((student) -> changes.add(AssignmentGradeChange.of(student, AssignmentGradeChange.Kind.SCORE_REMOVED)));
		changed(actorId, assignmentId, changes);
	}

	void renamed(UUID assignmentId, String title) {
		this.gradebook.renamed(assignmentId, title);
	}

	void deleting(UUID assignmentId) {
		this.gradebook.deleting(assignmentId);
	}

}
