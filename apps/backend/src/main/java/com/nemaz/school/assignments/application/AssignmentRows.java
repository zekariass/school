package com.nemaz.school.assignments.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentType;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionStatus;
import com.nemaz.school.assignments.application.AssignmentModels.SubmissionType;
import com.nemaz.school.common.persistence.Rows;

/** The rows of {@code assignments} and {@code assignment_submissions} as the services read them. Text never reaches a log: the rows print their id only. */
final class AssignmentRows {

	private AssignmentRows() {
	}

	record AssignmentRow(UUID id, UUID schoolId, UUID classId, UUID subjectId, UUID academicPeriodId, UUID createdBy,
			AssignmentType type, String title, String instructions, Set<SubmissionType> submissionTypes, Instant publishAt, Instant dueAt,
			boolean allowLate, Instant lateUntil, int maxAttempts, boolean assignedToAll, boolean groupWork, AssignmentStatus status,
			Instant publishedAt, Instant closedAt, Instant createdAt, int version) {

		@Override
		public String toString() {
			return "AssignmentRow[" + this.id + "]";
		}

	}

	record SubmissionRow(UUID id, UUID assignmentId, UUID schoolId, UUID studentId, UUID groupId, int attemptNumber, SubmissionStatus status,
			boolean late, String textContent, UUID createdBy, UUID submittedBy, Instant submittedAt, Instant returnedAt, UUID returnedBy,
			String feedback, UUID markedBy, UUID clientOpId, Instant createdAt, int version) {

		@Override
		public String toString() {
			return "SubmissionRow[" + this.id + "]";
		}

	}

	static final String ASSIGNMENT_COLUMNS = """
			a.id, a.school_id, a.class_id, a.subject_id, a.academic_period_id, a.created_by, a.assignment_type, a.title, a.instructions,
			a.submission_types, a.publish_at, a.due_at, a.allow_late, a.late_until, a.max_attempts, a.assigned_to_all, a.group_work, a.status,
			a.published_at, a.closed_at, a.created_at, a.version""";

	static final String SUBMISSION_COLUMNS = """
			s.id, s.assignment_id, s.school_id, s.student_id, s.group_id, s.attempt_number, s.status, s.is_late, s.text_content, s.created_by,
			s.submitted_by, s.submitted_at, s.returned_at, s.returned_by, s.feedback, s.marked_by, s.client_op_id, s.created_at, s.version""";

	static AssignmentRow assignment(ResultSet rs, int row) throws SQLException {
		Set<SubmissionType> types = EnumSet.noneOf(SubmissionType.class);
		for (Object o : (Object[]) rs.getArray("submission_types").getArray()) {
			types.add(SubmissionType.valueOf((String) o));
		}
		return new AssignmentRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "created_by"), AssignmentType.valueOf(rs.getString("assignment_type")),
				rs.getString("title"), rs.getString("instructions"), types, Rows.instant(rs, "publish_at"), Rows.instant(rs, "due_at"),
				rs.getBoolean("allow_late"), Rows.instant(rs, "late_until"), rs.getInt("max_attempts"), rs.getBoolean("assigned_to_all"), rs.getBoolean("group_work"),
				AssignmentStatus.valueOf(rs.getString("status")), Rows.instant(rs, "published_at"), Rows.instant(rs, "closed_at"),
				Rows.instant(rs, "created_at"), rs.getInt("version"));
	}

	static SubmissionRow submission(ResultSet rs, int row) throws SQLException {
		return new SubmissionRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "assignment_id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "group_id"),
				rs.getInt("attempt_number"), SubmissionStatus.valueOf(rs.getString("status")), rs.getBoolean("is_late"),
				rs.getString("text_content"), Rows.uuid(rs, "created_by"), Rows.uuid(rs, "submitted_by"), Rows.instant(rs, "submitted_at"),
				Rows.instant(rs, "returned_at"), Rows.uuid(rs, "returned_by"), rs.getString("feedback"), Rows.uuid(rs, "marked_by"),
				Rows.uuid(rs, "client_op_id"), Rows.instant(rs, "created_at"), rs.getInt("version"));
	}

}
