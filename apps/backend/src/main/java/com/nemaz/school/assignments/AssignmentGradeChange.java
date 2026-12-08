package com.nemaz.school.assignments;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One student's grade as an assignment holds it, or its removal. {@code score} only for {@link Kind#SCORE}; it has no scale here, the
 * gradebook's assessment decides its maximum.
 */
public record AssignmentGradeChange(UUID studentId, Kind kind, BigDecimal score) {

	public enum Kind {

		/** A group mark, or the member's adjusted score. */
		SCORE,
		/** The teacher marked the student MISSING. */
		MISSING,
		/** The teacher marked the student EXCUSED. */
		EXCUSED,
		/** The group mark no longer applies to the student. */
		SCORE_REMOVED,
		/** A MISSING or EXCUSED mark was taken back. */
		EXEMPTION_REMOVED

	}

	public static AssignmentGradeChange score(UUID studentId, BigDecimal score) {
		return new AssignmentGradeChange(studentId, Kind.SCORE, score);
	}

	public static AssignmentGradeChange of(UUID studentId, Kind kind) {
		return new AssignmentGradeChange(studentId, kind, null);
	}

	@Override
	public String toString() {
		return "AssignmentGradeChange[kind=" + this.kind + "]";
	}

}
