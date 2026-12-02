package com.nemaz.school.assignments;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** The learning objectives of an assignment (the M16a tagging port; the assignment module is the authority over its own tags). */
@IntegrationTest
class AssignmentObjectivesTest extends AssignmentTestSupport {

	@AfterEach
	void clearCurriculumOverrides() {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum'");
	}

	/** A one-objective ACTIVE curriculum of the school's own country that has been in force for a year. */
	private UUID objective(UUID school) {
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, school);
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, 'Test system')", system, country,
				"ASG_" + System.nanoTime());
		UUID version = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status)
				values (?, ?, 'Test curriculum', 'v1', ?, 'ACTIVE')""", version, system, Date.valueOf(LocalDate.now().minusYears(1)));
		UUID level = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\":\"L1\"}'::jsonb, 1)", level,
				version);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S1', '{\"en\":\"S1\"}'::jsonb)", subject, version);
		UUID topic = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, title_i18n, sequence)
				values (?, ?, ?, ?, '{"en":"Counting"}'::jsonb, 1)""", topic, version, subject, level);
		UUID objective = Ids.newId();
		this.jdbc.update("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence)
				values (?, ?, ?, 'OBJ-1', '{"en":"Count to ten"}'::jsonb, 1)""", objective, version, topic);
		return objective;
	}

	private String objectives(Pf p, UUID assignment) {
		return one(p, assignment) + "/objectives";
	}

	@Test
	void reviewingTeachersTagAndReadersReadAndNothingShowsWhileTheCurriculumIsOff() throws Exception {
		Pf p = fixture("obj1");
		UUID objective = objective(p.schoolId());
		UUID a = assignment(p, "subjectId", p.mathsId());
		// the curriculum is a feature of its own, off by default: nothing is shown, nothing is written
		assertThat(get(objectives(p, a), p.lead())).isEmpty();
		assertThat(code(call(HttpMethod.PUT, objectives(p, a), p.lead(), body("objectiveIds", List.of(objective)), 403))).isEqualTo("curriculum.feature_disabled");
		this.configuration.setFeatureOverride("curriculum", SettingScope.school(p.schoolId()), true, null, this.personas.platformAdmin().userId());

		JsonNode tagged = call(HttpMethod.PUT, objectives(p, a), p.mathsTeacher(), body("objectiveIds", List.of(objective)), 200);
		assertThat(tagged).hasSize(1);
		assertThat(tagged.get(0).get("objective").get("id").asString()).isEqualTo(objective.toString());
		// the readers of the assignment read the tags: the student, their guardian, the other teachers, the manager
		for (Persona reader : List.of(p.lead(), p.co(), p.mathsTeacher(), p.assistant(), p.artTeacher(), p.admin(), p.student1(), p.guardian1(), p.student2())) {
			assertThat(get(objectives(p, a), reader)).as(reader.name()).hasSize(1);
		}
		// only the reviewing teachers write them
		for (Persona reader : List.of(p.assistant(), p.artTeacher(), p.admin(), p.student1(), p.guardian1())) {
			assertThat(code(call(HttpMethod.PUT, objectives(p, a), reader, body("objectiveIds", List.of()), 403))).as(reader.name()).isEqualTo("curriculum.tag_denied");
		}
		// everybody else does not see the assignment at all
		for (Persona blind : List.of(p.restricted(), p.revoked(), p.otherTeacher(), p.otherStudent(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, objectives(p, a), blind, null)).as(blind.name()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.PUT, objectives(p, a), blind, body("objectiveIds", List.of()))).as(blind.name()).isEqualTo(404);
		}
		// an assignment for some students: its tags are theirs only
		UUID some = assignment(p, "targetStudentIds", List.of(p.s1()));
		call(HttpMethod.PUT, objectives(p, some), p.lead(), body("objectiveIds", List.of(objective)), 200);
		assertThat(statusOf(HttpMethod.GET, objectives(p, some), p.student2(), null)).isEqualTo(404);
		assertThat(get(objectives(p, some), p.student1())).hasSize(1);
		// the same call again changes nothing, an empty list removes the tags, an archived assignment is not retagged
		assertThat(call(HttpMethod.PUT, objectives(p, a), p.lead(), body("objectiveIds", List.of(objective)), 200)).hasSize(1);
		assertThat(call(HttpMethod.PUT, objectives(p, a), p.lead(), body("objectiveIds", List.of()), 200)).isEmpty();
		call(HttpMethod.POST, one(p, a) + "/archive", p.lead(), null, 200);
		assertThat(code(call(HttpMethod.PUT, objectives(p, a), p.lead(), body("objectiveIds", List.of(objective)), 403))).isEqualTo("curriculum.tag_denied");
		// the feature off again hides what was tagged
		this.configuration.setFeatureOverride("curriculum", SettingScope.school(p.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(get(objectives(p, some), p.student1())).isEmpty();
	}

	@Test
	void aDeletedAssignmentTakesItsTagsAlong() throws Exception {
		Pf p = fixture("obj2");
		UUID objective = objective(p.schoolId());
		this.configuration.setFeatureOverride("curriculum", SettingScope.school(p.schoolId()), true, null, this.personas.platformAdmin().userId());
		UUID draft = assignment(p, "mode", "DRAFT");
		call(HttpMethod.PUT, objectives(p, draft), p.lead(), body("objectiveIds", List.of(objective)), 200);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, draft)).isEqualTo(1);
		call(HttpMethod.DELETE, one(p, draft), p.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, draft)).isZero();
	}

}
