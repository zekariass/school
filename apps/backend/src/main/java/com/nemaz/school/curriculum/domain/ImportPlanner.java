package com.nemaz.school.curriculum.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.nemaz.school.curriculum.domain.ImportRows.Action;
import com.nemaz.school.curriculum.domain.ImportRows.CsvRow;
import com.nemaz.school.curriculum.domain.ImportRows.Existing;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingLevel;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingObjective;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingSubject;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingTopic;
import com.nemaz.school.curriculum.domain.ImportRows.LevelOp;
import com.nemaz.school.curriculum.domain.ImportRows.ObjectiveOp;
import com.nemaz.school.curriculum.domain.ImportRows.Plan;
import com.nemaz.school.curriculum.domain.ImportRows.RowProblem;
import com.nemaz.school.curriculum.domain.ImportRows.RowType;
import com.nemaz.school.curriculum.domain.ImportRows.SubjectOp;
import com.nemaz.school.curriculum.domain.ImportRows.TopicOp;

/**
 * Turns the rows of a file into what committing it would do to a draft version (pure, no database). Every row names things by
 * code, in any order: a code found in the file or already in the version resolves; anything else is a problem of that row. A row
 * whose code the version already holds updates that row (or is unchanged), a new code creates one; nothing absent from the file is
 * ever deleted (the editor deletes). Topics keep one subject and one level through their whole branch, and the hierarchy is at
 * most {@link #MAX_DEPTH} deep.
 */
public final class ImportPlanner {

	public static final int MAX_DEPTH = 8;

	private ImportPlanner() {
	}

	/** The plan, or null when {@code problems} is not empty (nothing may be written then). */
	public record Result(Plan plan, List<RowProblem> problems, int problemCount) {
	}

	public static Result plan(List<CsvRow> rows, Existing existing, Supplier<UUID> ids) {
		Collector problems = new Collector();
		Map<String, ExistingLevel> existingLevels = new HashMap<>();
		existing.levels().forEach((l) -> existingLevels.put(l.code(), l));
		Map<String, ExistingSubject> existingSubjects = new HashMap<>();
		existing.subjects().forEach((s) -> existingSubjects.put(s.code(), s));
		Map<String, ExistingTopic> existingTopics = new HashMap<>();
		existing.topics().stream().filter((t) -> t.code() != null).forEach((t) -> existingTopics.put(t.code(), t));
		Map<String, ExistingObjective> existingObjectives = new HashMap<>();
		existing.objectives().stream().filter((o) -> o.code() != null).forEach((o) -> existingObjectives.put(o.code(), o));

		// ids of everything a code can name: the file's rows first (they may reuse an existing id), then what the version holds
		Map<String, UUID> levelIds = new HashMap<>();
		Map<String, UUID> subjectIds = new HashMap<>();
		Map<String, UUID> topicIds = new HashMap<>();
		existingLevels.forEach((code, l) -> levelIds.put(code, l.id()));
		existingSubjects.forEach((code, s) -> subjectIds.put(code, s.id()));
		existingTopics.forEach((code, t) -> topicIds.put(code, t.id()));
		for (CsvRow row : rows) {
			switch (row.type()) {
				case LEVEL -> levelIds.computeIfAbsent(row.code(), (c) -> ids.get());
				case SUBJECT -> subjectIds.computeIfAbsent(row.code(), (c) -> ids.get());
				case TOPIC -> topicIds.computeIfAbsent(row.code(), (c) -> ids.get());
				case OBJECTIVE -> {
				}
			}
		}

		// the subject, level and parent of every topic, from the file or from the version
		record Scope(UUID subject, UUID level, UUID parent) {
		}
		Map<UUID, Scope> scopes = new HashMap<>();
		for (ExistingTopic t : existing.topics()) {
			scopes.put(t.id(), new Scope(t.subjectId(), t.levelId(), t.parentId()));
		}
		Map<String, CsvRow> topicRows = new HashMap<>();
		for (CsvRow row : rows) {
			if (row.type() != RowType.TOPIC) {
				continue;
			}
			topicRows.put(row.code(), row);
			UUID subject = subjectIds.get(row.subjectCode());
			UUID level = levelIds.get(row.levelCode());
			boolean ok = true;
			if (subject == null) {
				problems.add(new RowProblem(row.line(), "subject_code", "subject_unknown", List.of(row.subjectCode())));
				ok = false;
			}
			if (level == null) {
				problems.add(new RowProblem(row.line(), "level_code", "level_unknown", List.of(row.levelCode())));
				ok = false;
			}
			UUID parent = null;
			if (row.parentCode() != null) {
				parent = topicIds.get(row.parentCode());
				if (parent == null) {
					problems.add(new RowProblem(row.line(), "parent_code", "parent_unknown", List.of(row.parentCode())));
					ok = false;
				}
				else if (row.parentCode().equals(row.code())) {
					problems.add(new RowProblem(row.line(), "parent_code", "parent_cycle"));
					ok = false;
				}
			}
			ExistingTopic old = existingTopics.get(row.code());
			if (ok && old != null && (!old.subjectId().equals(subject) || !old.levelId().equals(level))) {
				problems.add(new RowProblem(row.line(), "code", "topic_scope_changed"));
				ok = false;
			}
			if (ok) {
				scopes.put(topicIds.get(row.code()), new Scope(subject, level, parent));
			}
		}
		// a parent must share its child's subject and level (a branch of the tree is one subject at one level)
		for (CsvRow row : rows) {
			if (row.type() != RowType.TOPIC || row.parentCode() == null) {
				continue;
			}
			Scope child = scopes.get(topicIds.get(row.code()));
			Scope parent = scopes.get(topicIds.get(row.parentCode()));
			if (child == null || parent == null || child.parent() == null) {
				continue;
			}
			if (!Objects.equals(child.subject(), parent.subject()) || !Objects.equals(child.level(), parent.level())) {
				problems.add(new RowProblem(row.line(), "parent_code", "parent_scope_mismatch", List.of(row.parentCode())));
			}
		}
		// cycles and depth, over the merged tree
		Map<UUID, Integer> depth = new HashMap<>();
		for (CsvRow row : rows) {
			if (row.type() != RowType.TOPIC) {
				continue;
			}
			UUID id = topicIds.get(row.code());
			if (!scopes.containsKey(id)) {
				continue;
			}
			int d = 1;
			Set<UUID> seen = new HashSet<>();
			seen.add(id);
			UUID at = scopes.get(id).parent();
			String failure = null;
			while (at != null) {
				if (!seen.add(at)) {
					failure = "parent_cycle";
					break;
				}
				d++;
				if (d > MAX_DEPTH) {
					failure = "hierarchy_too_deep";
					break;
				}
				Scope next = scopes.get(at);
				at = (next != null) ? next.parent() : null;
			}
			if (failure != null) {
				problems.add(new RowProblem(row.line(), "parent_code", failure, List.of(String.valueOf(MAX_DEPTH))));
			}
			else {
				depth.put(id, d);
			}
		}

		// the operations
		Map<String, Integer> position = new HashMap<>();
		List<LevelOp> levelOps = new ArrayList<>();
		List<SubjectOp> subjectOps = new ArrayList<>();
		List<TopicOp> topicOps = new ArrayList<>();
		List<ObjectiveOp> objectiveOps = new ArrayList<>();
		for (CsvRow row : rows) {
			switch (row.type()) {
				case LEVEL -> {
					int sequence = sequenceOf(row, position, "L");
					ExistingLevel old = existingLevels.get(row.code());
					boolean same = old != null && old.labels().equals(row.labels()) && old.sequence() == sequence
							&& Objects.equals(old.ageMin(), row.ageMin()) && Objects.equals(old.ageMax(), row.ageMax());
					levelOps.add(new LevelOp(action(old != null, same), levelIds.get(row.code()),
							withSequence(row, sequence)));
				}
				case SUBJECT -> {
					ExistingSubject old = existingSubjects.get(row.code());
					boolean same = old != null && old.labels().equals(row.labels());
					subjectOps.add(new SubjectOp(action(old != null, same), subjectIds.get(row.code()), row));
				}
				case TOPIC -> {
					UUID id = topicIds.get(row.code());
					Scope scope = scopes.get(id);
					if (scope == null || !depth.containsKey(id)) {
						continue;
					}
					int sequence = sequenceOf(row, position, "T" + scope.subject() + scope.level() + scope.parent());
					ExistingTopic old = existingTopics.get(row.code());
					boolean same = old != null && old.labels().equals(row.labels()) && old.sequence() == sequence
							&& Objects.equals(old.parentId(), scope.parent());
					topicOps.add(new TopicOp(action(old != null, same), id, scope.subject(), scope.level(), scope.parent(), row,
							sequence));
				}
				case OBJECTIVE -> {
					UUID topic = topicIds.get(row.parentCode());
					if (topic == null || !topicRows.containsKey(row.parentCode()) && !existingTopics.containsKey(row.parentCode())) {
						problems.add(new RowProblem(row.line(), "parent_code", "parent_unknown", List.of(String.valueOf(row.parentCode()))));
						continue;
					}
					int sequence = sequenceOf(row, position, "O" + topic);
					ExistingObjective old = existingObjectives.get(row.code());
					boolean same = old != null && old.labels().equals(row.labels()) && old.sequence() == sequence
							&& old.topicId().equals(topic) && old.objectiveType().equals(row.objectiveType())
							&& Objects.equals(old.standardReference(), row.standardReference());
					UUID id = (old != null) ? old.id() : ids.get();
					objectiveOps.add(new ObjectiveOp(action(old != null, same), id, topic, row, sequence));
				}
			}
		}
		if (problems.count() > 0) {
			return new Result(null, problems.list(), problems.count());
		}
		// parents are written before their children
		topicOps.sort(Comparator.comparingInt((TopicOp t) -> depth.get(t.id())));
		return new Result(new Plan(levelOps, subjectOps, topicOps, objectiveOps), List.of(), 0);
	}

	private static Action action(boolean exists, boolean same) {
		if (!exists) {
			return Action.CREATE;
		}
		return same ? Action.UNCHANGED : Action.UPDATE;
	}

	private static int sequenceOf(CsvRow row, Map<String, Integer> position, String group) {
		int next = position.merge(group, 1, Integer::sum);
		return (row.sequence() != null) ? row.sequence() : Math.min(next, 32767);
	}

	private static CsvRow withSequence(CsvRow row, int sequence) {
		return new CsvRow(row.line(), row.type(), row.code(), row.parentCode(), row.subjectCode(), row.levelCode(), sequence, row.labels(),
				row.objectiveType(), row.standardReference(), row.ageMin(), row.ageMax());
	}

	private static final class Collector {

		private final List<RowProblem> kept = new ArrayList<>();

		private int count;

		void add(RowProblem problem) {
			this.count++;
			if (this.kept.size() < CsvReader.MAX_PROBLEMS) {
				this.kept.add(problem);
			}
		}

		int count() {
			return this.count;
		}

		List<RowProblem> list() {
			return this.kept.stream().sorted(Comparator.comparingInt(RowProblem::line)).toList();
		}

	}

}
