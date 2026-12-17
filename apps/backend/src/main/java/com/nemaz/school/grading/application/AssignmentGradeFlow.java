package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.assignments.AssignmentGradeChange;
import com.nemaz.school.assignments.AssignmentGradebook;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.ResultEntry;
import com.nemaz.school.grading.application.GradingModels.ResultOutcome;
import com.nemaz.school.grading.application.GradingModels.WriteOutcome;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The gradebook's side of an assignment that counts ({@link AssignmentGradebook}): the assignment's grades become results of its
 * assessment, one per student, through the one write of marks ({@link ResultService#apply}). They stay drafts: families see them
 * only when the gradebook publishes. Marks that are published, or finished in a marklist, are never changed from here: the change is
 * refused with a 409 and the assignment's own change is rolled back with it. A change the gradebook already holds is no change.
 * <p>
 * No access check here: the assignments module has authorized the reviewer, and the link was made by someone who may write the
 * subject's marks (the same people). This class depends on no bean of the assignments module.
 */
@Component
@Transactional
class AssignmentGradeFlow implements AssignmentGradebook {

	private final JdbcClient jdbc;

	private final AssessmentService assessments;

	private final ResultService results;

	private final ClassAccess classes;

	private final PlanQueries plans;

	AssignmentGradeFlow(JdbcClient jdbc, AssessmentService assessments, ResultService results, ClassAccess classes, PlanQueries plans) {
		this.plans = plans;
		this.jdbc = jdbc;
		this.assessments = assessments;
		this.results = results;
		this.classes = classes;
	}

	/** A stored mark as this class compares it. */
	private record Mark(int version, BigDecimal score, boolean absent, boolean excused) {
	}

	@Override
	@Transactional(readOnly = true)
	public boolean counts(UUID assignmentId) {
		return this.jdbc.sql("select exists (select 1 from assessments where assignment_id = :a)")
			.param("a", assignmentId)
			.query(Boolean.class)
			.single();
	}

	/** The assessment the assignment counts in, locked for the rest of the transaction. */
	Optional<Row> linked(UUID assignmentId, boolean lock) {
		return this.jdbc.sql("select " + AssessmentService.COLUMNS + " from assessments a where a.assignment_id = :a" + (lock ? " for update" : ""))
			.param("a", assignmentId)
			.query(AssessmentService::row)
			.optional();
	}

	@Override
	public void gradesChanged(UUID actorId, UUID assignmentId, List<AssignmentGradeChange> changes) {
		linked(assignmentId, true).ifPresent((row) -> write(actorId, row, changes));
	}

	/** Writes the grades into the assessment (locked by the caller). */
	void write(UUID actorId, Row row, List<AssignmentGradeChange> changes) {
		if (changes.isEmpty()) {
			return;
		}
		Map<UUID, Mark> stored = marks(row.id(), changes.stream().map(AssignmentGradeChange::studentId).collect(Collectors.toSet()));
		Set<UUID> active = activeStudents(row.classId());
		List<ResultEntry> entries = new ArrayList<>();
		for (AssignmentGradeChange change : changes) {
			if (active.contains(change.studentId())) {
				entry(change, stored.get(change.studentId())).ifPresent(entries::add);
			}
		}
		if (entries.isEmpty()) {
			return;
		}
		if (this.classes.find(row.classId()).orElseThrow().archived()) {
			throw ApiException.conflict("grading.class_archived");
		}
		ResultService.requireGradable(row);
		if (row.componentId() != null) {
			this.assessments.requireMarksOpen(row.id());
		}
		ResultService.Applied applied = this.results.apply(actorId, row, entries,
				entries.stream().map(ResultEntry::studentId).collect(Collectors.toSet()), true);
		for (ResultOutcome outcome : applied.outcomes()) {
			if (outcome.outcome() == WriteOutcome.CONFLICT) {
				throw ApiException.conflict(outcome.code());
			}
			if (outcome.outcome() == WriteOutcome.REJECTED) {
				throw ApiException.conflict("grading.score_out_of_range".equals(outcome.code()) ? "grading.assignment_mark_above_maximum"
						: "grading.assignment_not_linkable");
			}
		}
	}

	/** The entry that makes the stored mark match the change; empty when it already does. Feedback is never touched. */
	private static Optional<ResultEntry> entry(AssignmentGradeChange change, Mark mark) {
		Integer version = (mark != null) ? mark.version() : null;
		UUID student = change.studentId();
		return Optional.ofNullable(switch (change.kind()) {
			case SCORE -> (mark != null && mark.score() != null && mark.score().compareTo(change.score()) == 0) ? null
					: new ResultEntry(student, change.score(), false, false, null, null, version);
			case MISSING -> (mark != null && mark.absent()) ? null : new ResultEntry(student, null, true, false, null, null, version);
			case EXCUSED -> (mark != null && mark.excused()) ? null : new ResultEntry(student, null, false, true, null, null, version);
			case SCORE_REMOVED -> (mark == null || mark.score() == null) ? null
					: new ResultEntry(student, null, false, false, null, null, version);
			case EXEMPTION_REMOVED -> (mark == null || !(mark.absent() || mark.excused())) ? null
					: new ResultEntry(student, null, false, false, null, null, version);
		});
	}

	/** True when a stored mark says something else than the assignment does (used before an existing assessment is linked). */
	boolean contradicts(UUID assessmentId, List<AssignmentGradeChange> grades) {
		Map<UUID, Mark> stored = marks(assessmentId, grades.stream().map(AssignmentGradeChange::studentId).collect(Collectors.toSet()));
		return grades.stream().anyMatch((grade) -> {
			Mark mark = stored.get(grade.studentId());
			boolean marked = mark != null && (mark.score() != null || mark.absent() || mark.excused());
			return marked && entry(grade, mark).isPresent();
		});
	}

	private Map<UUID, Mark> marks(UUID assessmentId, Set<UUID> students) {
		Map<UUID, Mark> out = new HashMap<>();
		if (students.isEmpty()) {
			return out;
		}
		this.jdbc.sql("""
				select student_id, version, score, is_absent, is_excused from assessment_results
				where assessment_id = :id and student_id in (:students)""")
			.param("id", assessmentId)
			.param("students", students)
			.query((rs, i) -> out.put(Rows.uuid(rs, "student_id"),
					new Mark(rs.getInt("version"), rs.getBigDecimal("score"), rs.getBoolean("is_absent"), rs.getBoolean("is_excused"))))
			.list();
		return out;
	}

	private Set<UUID> activeStudents(UUID classId) {
		return this.jdbc.sql("select student_id from class_students where class_id = :class and status = 'ACTIVE'")
			.param("class", classId)
			.query(UUID.class)
			.set();
	}

	@Override
	public void renamed(UUID assignmentId, String title) {
		linked(assignmentId, true).filter((row) -> madeFromAssignment(row.id()) && open(row))
			.ifPresent((row) -> this.jdbc.sql("update assessments set title = :title, updated_at = now(), version = version + 1 where id = :id")
				.param("title", title)
				.param("id", row.id())
				.update());
	}

	@Override
	public void deleting(UUID assignmentId) {
		linked(assignmentId, true).ifPresent(this::release);
	}

	/**
	 * Ends a link. An assessment made from the assignment that holds no mark goes with it; any other one stays in the gradebook on
	 * its own, with its marks. Returns true when the assessment was removed.
	 */
	boolean release(Row row) {
		if (madeFromAssignment(row.id()) && open(row) && !this.assessments.hasMarks(row.id())) {
			this.assessments.remove(row.id());
			return true;
		}
		this.jdbc.sql("""
				update assessments set assignment_id = null, created_from_assignment = false, updated_at = now(), version = version + 1
				where id = :id""")
			.param("id", row.id())
			.update();
		return false;
	}

	private boolean madeFromAssignment(UUID assessmentId) {
		return this.jdbc.sql("select created_from_assignment from assessments where id = :id")
			.param("id", assessmentId)
			.query(Boolean.class)
			.single();
	}

	/** Not published and not finished in a marklist. */
	private boolean open(Row row) {
		if (row.status() == AssessmentStatus.PUBLISHED) {
			return false;
		}
		// asked, not required: catching the refusal of a transactional method would doom the transaction
		return row.componentId() == null || this.plans.linkOf(row.id()).map((link) -> !link.marksLocked()).orElse(true);
	}

}
