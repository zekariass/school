package com.nemaz.school.reportcards.infrastructure;

import java.util.List;
import java.util.UUID;

/**
 * Everything a document prints, taken once from published results and stored as text with its hash. Marks, averages and ranks are
 * already formatted strings, so that a later re-rendering (preview, data-only print) shows exactly the same values. A child's
 * data: {@code toString} says nothing.
 */
public record DocumentSnapshot(int schema, String documentType, String templateCode, int templateVersion, String language, String calendar,
		List<String> authority, SchoolBlock school, StudentBlock student, String serialNo, String preparedOn, String preparedByName,
		List<YearBlock> years, Decision decision, boolean showRank, String homeroomComment, int markScale,
		int yearsPerPage, int minSubjectRows, boolean photoBox, boolean showTeacherComments) {

	/** The school's identification lines. {@code areas} are administrative areas (label key and name). */
	public record SchoolBlock(String name, List<Area> areas, String phone, String poBox, String fax) {
	}

	public record Area(String labelKey, String name) {
	}

	/** {@code sex} is a code (MALE, FEMALE, OTHER) or null. */
	public record StudentBlock(String name, String sex, String age, String studentNumber, String admissionYear, String leavingYear) {

		@Override
		public String toString() {
			return "StudentBlock[redacted]";
		}

	}

	/** One academic year: the columns are its periods and, when {@code averageColumn}, their average. */
	public record YearBlock(UUID academicYearId, String yearLabel, String gradeName, String className, List<String> periodNames,
			boolean averageColumn, List<SubjectRow> subjects, List<Summary> periodSummaries, Summary yearSummary, String conduct) {

		@Override
		public String toString() {
			return "YearBlock[year=" + this.academicYearId + "]";
		}

	}

	/** A course: {@code marks} aligned with the year's periods, null where there is none. */
	public record SubjectRow(UUID subjectId, String name, List<String> marks, String average, String comment) {

		@Override
		public String toString() {
			return "SubjectRow[subject=" + this.subjectId + "]";
		}

	}

	public record Summary(String total, String average, String rank) {

		@Override
		public String toString() {
			return "Summary[redacted]";
		}

	}

	/** The recorded year-end decision (NONE, PROMOTED, REPEAT, CONDITIONAL) and the grade it is about. */
	public record Decision(String code, String gradeName) {
	}

	/** The part that must still be true when a second person signs. */
	public Object results() {
		return java.util.Arrays.asList(this.years, this.decision, this.homeroomComment);
	}

	@Override
	public String toString() {
		return "DocumentSnapshot[type=" + this.documentType + "]";
	}

}
