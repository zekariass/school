package com.nemaz.school.curriculum;

import java.time.LocalDate;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import org.junit.jupiter.api.Test;

import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The constraints of the curriculum tables (`…__curriculum_contract.sql`): versions with effective dates, one version per hierarchy, the label shapes. */
@IntegrationTest
class CurriculumSchemaTest extends CurriculumTestSupport {

	private void rejected(Runnable statement) {
		assertThatThrownBy(statement::run).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aVersionHasEffectiveDatesAndAStatus() {
		UUID system = system(null);
		LocalDate day = LocalDate.of(2027, 9, 1);
		version(system, "ACTIVE", day, day);
		version(system, "RETIRED", day, null);
		version(system, "DRAFT", day, day.plusYears(1));
		rejected(() -> version(system, "ACTIVE", day, day.minusDays(1)));
		rejected(() -> version(system, "PUBLISHED", day, null));
		// a label is unique within an education system
		UUID version = version(system, "DRAFT", day, null);
		String label = this.jdbc.queryForObject("select version_label from curriculum_versions where id = ?", String.class, version);
		rejected(() -> this.jdbc.update("insert into curriculum_versions (education_system_id, name, version_label, effective_from) values (?, 'x', ?, ?)",
				system, label, java.sql.Date.valueOf(day)));
	}

	@Test
	void anEducationSystemBelongsToACountryThroughDataOrToNone() {
		UUID international = system(null);
		assertThat(this.jdbc.queryForObject("select country_code from education_systems where id = ?", String.class, international)).isNull();
		rejected(() -> system("ZZ"));
		rejected(() -> this.jdbc.update("insert into education_systems (code, name) values ('lower', 'x')"));
	}

	@Test
	void everyTopicAndObjectiveBelongsToOneVersionThroughCompositeKeys() {
		UUID system = system(null);
		LocalDate day = LocalDate.of(2027, 9, 1);
		UUID v1 = version(system, "DRAFT", day, null);
		UUID v2 = version(system, "DRAFT", day, null);
		UUID level1 = level(v1, "G1", 1);
		UUID subject1 = subject(v1, "MATH");
		UUID level2 = level(v2, "G1", 1);
		UUID subject2 = subject(v2, "MATH");
		UUID topic1 = topic(v1, subject1, level1, null, "Numbers", 1);

		// codes are unique within a version, not across versions
		rejected(() -> level(v1, "G1", 2));
		rejected(() -> subject(v1, "MATH"));
		// a topic cannot take the subject, level or parent of another version
		rejected(() -> topic(v1, subject2, level1, null, "x", 1));
		rejected(() -> topic(v1, subject1, level2, null, "x", 1));
		UUID foreignTopic = topic(v2, subject2, level2, null, "Other", 1);
		rejected(() -> topic(v1, subject1, level1, foreignTopic, "x", 1));
		// ... nor can an objective take another version's topic
		rejected(() -> objective(v2, topic1, "A", "x", 1));
		UUID o = objective(v1, topic1, "A", "Count", 1);
		assertThat(o).isNotNull();
		// the objective code is unique within a version; objectives without a code are many
		rejected(() -> objective(v1, topic1, "A", "Again", 2));
		this.jdbc.update("""
				insert into learning_objectives (curriculum_version_id, curriculum_topic_id, description_i18n, sequence)
				values (?, ?, '{"en":"No code"}'::jsonb, 3), (?, ?, '{"en":"No code either"}'::jsonb, 4)""", v1, topic1, v1, topic1);
		objective(v2, foreignTopic, "A", "Same code, other version", 1);
	}

	@Test
	void labelsAreNonEmptyJsonObjects() {
		UUID version = version(system(null), "DRAFT", LocalDate.of(2027, 9, 1), null);
		for (String bad : new String[] { "{}", "[]", "\"text\"" }) {
			rejected(() -> this.jdbc.update("insert into academic_levels (curriculum_version_id, code, name_i18n, sequence) values (?, 'X', ?::jsonb, 1)",
					version, bad));
		}
	}

	@Test
	void tagsAreOnePerObjectiveAndTargetAndOnlyOfKnownTypes() {
		Mini mini = inForce(null);
		UUID target = Ids.newId();
		this.jdbc.update("insert into curriculum_mappings (learning_objective_id, target_type, target_id) values (?, 'ASSIGNMENT', ?)", mini.first(), target);
		rejected(() -> this.jdbc.update("insert into curriculum_mappings (learning_objective_id, target_type, target_id) values (?, 'ASSIGNMENT', ?)",
				mini.first(), target));
		this.jdbc.update("insert into curriculum_mappings (learning_objective_id, target_type, target_id) values (?, 'ASSESSMENT', ?)", mini.first(), target);
		rejected(() -> this.jdbc.update("insert into curriculum_mappings (learning_objective_id, target_type, target_id) values (?, 'COURSE', ?)",
				mini.first(), target));
	}

	@Test
	void evidenceIsOneRowPerSourceWithAScoreFromZeroToOne() {
		UUID school = curriculumSchool("schema-evidence");
		UUID student = this.personas.newStudent(school, "schema-evidence-student");
		Mini mini = inForce(null);
		UUID source = Ids.newId();
		String insert = "insert into learning_evidence (student_id, learning_objective_id, school_id, source_type, source_id, score_normalized, observed_at) "
				+ "values (?, ?, ?, ?, ?, ?, now())";
		this.jdbc.update(insert, student, mini.first(), school, "QUIZ_ATTEMPT", source, 0.5);
		rejected(() -> this.jdbc.update(insert, student, mini.first(), school, "QUIZ_ATTEMPT", source, 0.6));
		rejected(() -> this.jdbc.update(insert, student, mini.second(), school, "QUIZ_ATTEMPT", Ids.newId(), 1.5));
		rejected(() -> this.jdbc.update(insert, student, mini.second(), school, "GUESS", Ids.newId(), 0.5));
	}

	@Test
	void theColumnsOfOtherModulesPointAtTheCurriculum() {
		UUID school = curriculumSchool("schema-columns");
		Mini mini = inForce(null);
		this.jdbc.update("update schools set education_system_id = ? where id = ?", mini.system(), school);
		UUID grade = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, 'Grade 1', 1)", grade, school);
		this.jdbc.update("update grade_levels set academic_level_id = ? where id = ?", mini.level(), grade);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, 'Maths', 'M')", subject, school);
		this.jdbc.update("update subjects set curriculum_subject_id = ? where id = ?", mini.subject(), subject);
		rejected(() -> this.jdbc.update("update subjects set curriculum_subject_id = ? where id = ?", UUID.randomUUID(), subject));
		rejected(() -> this.jdbc.update("update schools set education_system_id = ? where id = ?", UUID.randomUUID(), school));
	}

}
