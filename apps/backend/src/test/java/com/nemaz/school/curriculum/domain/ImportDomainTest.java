package com.nemaz.school.curriculum.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.curriculum.domain.ImportRows.Action;
import com.nemaz.school.curriculum.domain.ImportRows.CsvRow;
import com.nemaz.school.curriculum.domain.ImportRows.Existing;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingTopic;
import com.nemaz.school.curriculum.domain.ImportRows.ParsedFile;
import com.nemaz.school.curriculum.domain.ImportRows.RowProblem;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pure parts of the curriculum CSV import: the reader (syntax) and the planner (references, hierarchy, create or update). */
class ImportDomainTest {

	private static final Set<String> LANGUAGES = Set.of("en", "am");

	private static final String HEADER = "type,code,parent_code,subject_code,level_code,sequence,label_en,label_am,objective_type,standard_reference,age_min,age_max\n";

	private static ParsedFile parse(String text) {
		return CsvReader.parse(text.getBytes(StandardCharsets.UTF_8), LANGUAGES::contains);
	}

	private static List<String> codes(List<RowProblem> problems) {
		return problems.stream().map(RowProblem::code).toList();
	}

	private static final String GOOD = HEADER + """
			LEVEL,L1,,,,1,Level one,ደረጃ አንድ,,,6,7
			SUBJECT,MATH,,,,,Mathematics,,,,,
			TOPIC,T1,,MATH,L1,1,Numbers,,,,,
			TOPIC,T1A,T1,MATH,L1,2,Counting,,,,,
			OBJECTIVE,O1,T1A,,,1,Count to ten,,COMPETENCY,REF-1,,
			OBJECTIVE,O2,T1A,,,,Count to one hundred,,,,,
			""";

	@Test
	void readsAWellFormedFileInAnyColumnOrderAndKeepsEveryLanguage() {
		ParsedFile file = parse(GOOD);
		assertThat(file.problems()).isEmpty();
		assertThat(file.rows()).hasSize(6);
		CsvRow level = file.rows().getFirst();
		assertThat(level.labels()).containsEntry("en", "Level one").containsEntry("am", "ደረጃ አንድ");
		assertThat(level.ageMin()).isEqualTo(6);
		CsvRow objective = file.rows().get(4);
		assertThat(objective.objectiveType()).isEqualTo("COMPETENCY");
		assertThat(objective.standardReference()).isEqualTo("REF-1");
		assertThat(file.rows().get(5).objectiveType()).as("blank means OBJECTIVE").isEqualTo("OBJECTIVE");
		// reordered columns, a semicolon delimiter, a byte order mark and quoted text with the delimiter inside
		ParsedFile other = parse("﻿code;label_en;type\nL1;\"One; first\";level\n");
		assertThat(other.problems()).isEmpty();
		assertThat(other.rows().getFirst().labels()).containsEntry("en", "One; first");
	}

	@Test
	void everyKindOfSyntaxProblemIsACodeWithItsLine() {
		ParsedFile file = parse(HEADER + """
				LEVEL,,,,,,Level,,,,,
				LEVEL,L 1,,,,,Level,,,,,
				LEVEL,L2,,,,x,Level,,,,,
				LEVEL,L3,,,,1,,,,,,
				LEVEL,L4,,,,1,Level,,,,9,3
				GRADE,G1,,,,1,Level,,,,,
				TOPIC,T1,,,,1,Topic,,,,,
				OBJECTIVE,O1,,,,1,Text,,,,,
				OBJECTIVE,O2,T1,,,1,Text,,WISH,,,
				LEVEL,L5,,,,1,Level,,,,,
				LEVEL,L5,,,,1,Again,,,,,
				""");
		assertThat(file.problemCount()).isEqualTo(codes(file.problems()).size());
		assertThat(file.problems()).extracting(RowProblem::line, RowProblem::code)
			.contains(org.assertj.core.groups.Tuple.tuple(2, "code_required"), org.assertj.core.groups.Tuple.tuple(3, "code_invalid"),
					org.assertj.core.groups.Tuple.tuple(4, "sequence_invalid"), org.assertj.core.groups.Tuple.tuple(5, "label_required"),
					org.assertj.core.groups.Tuple.tuple(6, "age_invalid"), org.assertj.core.groups.Tuple.tuple(7, "type_invalid"),
					org.assertj.core.groups.Tuple.tuple(8, "subject_required"), org.assertj.core.groups.Tuple.tuple(8, "level_required"),
					org.assertj.core.groups.Tuple.tuple(9, "parent_required"), org.assertj.core.groups.Tuple.tuple(10, "objective_type_invalid"),
					org.assertj.core.groups.Tuple.tuple(12, "code_duplicate"));
	}

	@Test
	void theHeaderMustBeUsable() {
		assertThat(codes(parse("type,label_en\nLEVEL,x\n").problems())).contains("column_missing");
		assertThat(codes(parse("type,code\nLEVEL,L1\n").problems())).contains("label_column_missing");
		assertThat(codes(parse("type,code,label_en,colour\nLEVEL,L1,x,red\n").problems())).contains("column_unknown");
		assertThat(codes(parse("type,code,label_xx\nLEVEL,L1,x\n").problems())).as("a language that does not exist").contains("language_unknown");
		assertThat(codes(parse("type,code,code,label_en\nLEVEL,L1,L1,x\n").problems())).contains("column_duplicate");
		assertThat(codes(parse("").problems())).contains("file_empty");
		assertThat(CsvReader.parse(new byte[] { (byte) 0xC3, 0x28 }, LANGUAGES::contains).problems()).extracting(RowProblem::code)
			.containsExactly("encoding_unreadable");
		assertThat(codes(parse("type,code,label_en\nLEVEL,L1,\"never closed\n").problems())).isNotEmpty();
	}

	private static Existing nothing() {
		return new Existing(List.of(), List.of(), List.of(), List.of());
	}

	private static ImportPlanner.Result plan(String text, Existing existing) {
		ParsedFile file = parse(text);
		assertThat(file.problems()).isEmpty();
		return ImportPlanner.plan(file.rows(), existing, Ids::newId);
	}

	@Test
	void plansEverythingAsNewAndWritesParentsBeforeChildrenWhateverTheRowOrder() {
		// children listed before their parents, an objective before its topic
		ImportPlanner.Result result = plan(HEADER + """
				OBJECTIVE,O1,T1A,,,1,Count,,,,,
				TOPIC,T1A,T1,MATH,L1,2,Counting,,,,,
				TOPIC,T1,,MATH,L1,1,Numbers,,,,,
				SUBJECT,MATH,,,,,Mathematics,,,,,
				LEVEL,L1,,,,1,Level one,,,,,
				""", nothing());
		assertThat(result.problems()).isEmpty();
		var plan = result.plan();
		assertThat(plan.topics()).extracting((t) -> t.row().code()).containsExactly("T1", "T1A");
		assertThat(plan.topics().get(1).parentId()).isEqualTo(plan.topics().get(0).id());
		assertThat(plan.objectives().getFirst().topicId()).isEqualTo(plan.topics().get(1).id());
		assertThat(plan.counts().objectives().created()).isEqualTo(1);
		assertThat(plan.counts().levels().created()).isEqualTo(1);
		assertThat(plan.levels().getFirst().action()).isEqualTo(Action.CREATE);
	}

	@Test
	void aRowWhoseCodeExistsIsAnUpdateOrUnchangedAndTheDefaultSequenceIsThePosition() {
		UUID level = Ids.newId();
		UUID subject = Ids.newId();
		UUID topic = Ids.newId();
		Existing existing = new Existing(
				List.of(new ImportRows.ExistingLevel(level, "L1", Map.of("en", "Level one"), 1, null, null)),
				List.of(new ImportRows.ExistingSubject(subject, "MATH", Map.of("en", "Old name"))),
				List.of(new ExistingTopic(topic, "T1", subject, level, null, Map.of("en", "Numbers"), 1)),
				List.of(new ImportRows.ExistingObjective(Ids.newId(), "O1", topic, Map.of("en", "Count"), "OBJECTIVE", null, 1)));
		ImportPlanner.Result result = plan(HEADER + """
				LEVEL,L1,,,,,Level one,,,,,
				SUBJECT,MATH,,,,,New name,,,,,
				TOPIC,T1,,MATH,L1,,Numbers,,,,,
				OBJECTIVE,O1,T1,,,,Count,,,,,
				OBJECTIVE,O2,T1,,,,Add,,,,,
				""", existing);
		var plan = result.plan();
		assertThat(plan.levels().getFirst().action()).isEqualTo(Action.UNCHANGED);
		assertThat(plan.levels().getFirst().id()).isEqualTo(level);
		assertThat(plan.subjects().getFirst().action()).isEqualTo(Action.UPDATE);
		assertThat(plan.topics().getFirst().action()).isEqualTo(Action.UNCHANGED);
		assertThat(plan.objectives()).extracting((o) -> o.action(), (o) -> o.sequence()).containsExactly(
				org.assertj.core.groups.Tuple.tuple(Action.UNCHANGED, 1), org.assertj.core.groups.Tuple.tuple(Action.CREATE, 2));
	}

	@Test
	void everyUnresolvedReferenceCycleAndScopeMismatchIsAProblemAndNothingIsPlanned() {
		ImportPlanner.Result result = plan(HEADER + """
				LEVEL,L1,,,,1,One,,,,,
				LEVEL,L2,,,,2,Two,,,,,
				SUBJECT,MATH,,,,,Maths,,,,,
				SUBJECT,ENG,,,,,English,,,,,
				TOPIC,A,B,MATH,L1,1,A,,,,,
				TOPIC,B,A,MATH,L1,1,B,,,,,
				TOPIC,S,S,MATH,L1,1,Self,,,,,
				TOPIC,X,,NOPE,L1,1,Unknown subject,,,,,
				TOPIC,Y,,MATH,NOPE,1,Unknown level,,,,,
				TOPIC,Z,MISSING,MATH,L1,1,Unknown parent,,,,,
				TOPIC,P,,MATH,L1,1,Parent,,,,,
				TOPIC,C,P,ENG,L1,1,Child of another subject,,,,,
				TOPIC,D,P,MATH,L2,1,Child of another level,,,,,
				OBJECTIVE,O1,GHOST,,,1,No topic,,,,,
				""", nothing());
		assertThat(result.plan()).isNull();
		assertThat(codes(result.problems())).contains("parent_cycle", "subject_unknown", "level_unknown", "parent_unknown",
				"parent_scope_mismatch");
		assertThat(result.problemCount()).isEqualTo(result.problems().size());
	}

	@Test
	void aTopicKeepsItsSubjectAndLevelAndTheTreeIsAtMostEightDeep() {
		UUID level = Ids.newId();
		UUID otherLevel = Ids.newId();
		UUID subject = Ids.newId();
		Existing existing = new Existing(
				List.of(new ImportRows.ExistingLevel(level, "L1", Map.of("en", "One"), 1, null, null),
						new ImportRows.ExistingLevel(otherLevel, "L2", Map.of("en", "Two"), 2, null, null)),
				List.of(new ImportRows.ExistingSubject(subject, "MATH", Map.of("en", "Maths"))),
				List.of(new ExistingTopic(Ids.newId(), "T1", subject, level, null, Map.of("en", "Numbers"), 1)), List.of());
		assertThat(codes(plan(HEADER + "TOPIC,T1,,MATH,L2,1,Numbers,,,,,\n", existing).problems())).containsExactly("topic_scope_changed");

		StringBuilder deep = new StringBuilder(HEADER + "LEVEL,L1,,,,1,One,,,,,\nSUBJECT,MATH,,,,,Maths,,,,,\n");
		List<String> chain = new ArrayList<>();
		for (int i = 1; i <= 9; i++) {
			deep.append("TOPIC,D").append(i).append(',').append((i == 1) ? "" : "D" + (i - 1)).append(",MATH,L1,1,Depth ").append(i).append(",,,,,\n");
			chain.add("D" + i);
		}
		assertThat(codes(plan(deep.toString(), nothing()).problems())).contains("hierarchy_too_deep");
	}

}
