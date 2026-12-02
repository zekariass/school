package com.nemaz.school.curriculum.domain;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The value types of the CSV import of a curriculum version (pure data, no database): what a row says, what is wrong with it, and
 * what the version already holds under the same codes.
 */
public final class ImportRows {

	private ImportRows() {
	}

	/** The kind of a CSV row. */
	public enum RowType {

		LEVEL, SUBJECT, TOPIC, OBJECTIVE

	}

	/**
	 * One data row as read from the file (syntax checked, references not yet resolved). {@code line} is the record's line number in
	 * the file (the header is line 1), so a person can find it in a spreadsheet.
	 */
	public record CsvRow(int line, RowType type, String code, String parentCode, String subjectCode, String levelCode, Integer sequence,
			Map<String, String> labels, String objectiveType, String standardReference, Integer ageMin, Integer ageMax) {
	}

	/** What is wrong with a row ({@code line} 0 or 1: the file or its header); {@code code} is a key of {@code curriculum.import.row.*}. */
	public record RowProblem(int line, String column, String code, List<String> args) {

		public RowProblem(int line, String column, String code) {
			this(line, column, code, List.of());
		}

	}

	/** The result of reading a file: its rows and every syntax problem found (at most {@code MAX_PROBLEMS} are kept). */
	public record ParsedFile(List<CsvRow> rows, List<RowProblem> problems, int problemCount) {
	}

	public record ExistingLevel(UUID id, String code, Map<String, String> labels, int sequence, Integer ageMin, Integer ageMax) {
	}

	public record ExistingSubject(UUID id, String code, Map<String, String> labels) {
	}

	public record ExistingTopic(UUID id, String code, UUID subjectId, UUID levelId, UUID parentId, Map<String, String> labels, int sequence) {
	}

	public record ExistingObjective(UUID id, String code, UUID topicId, Map<String, String> labels, String objectiveType,
			String standardReference, int sequence) {
	}

	/** What a draft version holds before the import (rows without a code cannot be referenced and are left alone). */
	public record Existing(List<ExistingLevel> levels, List<ExistingSubject> subjects, List<ExistingTopic> topics,
			List<ExistingObjective> objectives) {
	}

	public enum Action {

		CREATE, UPDATE, UNCHANGED

	}

	public record LevelOp(Action action, UUID id, CsvRow row) {
	}

	public record SubjectOp(Action action, UUID id, CsvRow row) {
	}

	public record TopicOp(Action action, UUID id, UUID subjectId, UUID levelId, UUID parentId, CsvRow row, int sequence) {
	}

	public record ObjectiveOp(Action action, UUID id, UUID topicId, CsvRow row, int sequence) {
	}

	/** What committing the file would do, in the order it must be written (topics parents first). */
	public record Plan(List<LevelOp> levels, List<SubjectOp> subjects, List<TopicOp> topics, List<ObjectiveOp> objectives) {

		public Counts counts() {
			return new Counts(count(this.levels.stream().map(LevelOp::action).toList()),
					count(this.subjects.stream().map(SubjectOp::action).toList()),
					count(this.topics.stream().map(TopicOp::action).toList()),
					count(this.objectives.stream().map(ObjectiveOp::action).toList()));
		}

		private static Tally count(List<Action> actions) {
			int created = 0;
			int updated = 0;
			int unchanged = 0;
			for (Action a : actions) {
				switch (a) {
					case CREATE -> created++;
					case UPDATE -> updated++;
					case UNCHANGED -> unchanged++;
				}
			}
			return new Tally(created, updated, unchanged);
		}

	}

	public record Tally(int created, int updated, int unchanged) {
	}

	public record Counts(Tally levels, Tally subjects, Tally topics, Tally objectives) {
	}

}
