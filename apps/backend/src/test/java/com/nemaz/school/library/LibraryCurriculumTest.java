package com.nemaz.school.library;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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

/**
 * Browse by curriculum objective (M16a port): the library's policy bean answers for LIBRARY_RESOURCE with the one predicate, so a
 * tag is never readable without its resource, only the people who may edit a resource tag it, the tags go with the resource, and a
 * school without the curriculum feature sees and writes none.
 */
@IntegrationTest
class LibraryCurriculumTest extends LibraryTestSupport {

	@AfterEach
	void removeCurriculumOverrides() {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum'");
		this.caches.getCache("school-configuration").clear();
	}

	private void curriculum(UUID school, boolean on) {
		this.configuration.setFeatureOverride("curriculum", SettingScope.school(school), on, null, this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	/** An ACTIVE international version with one topic and two objectives: returns [first, second]. */
	private List<UUID> objectives() {
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, null, ?, 'Test system')", system, "LIB_" + System.nanoTime() % 1_000_000);
		UUID version = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status)
				values (?, ?, 'Test curriculum', 'v1', ?, 'ACTIVE')""", version, system, java.sql.Date.valueOf(LocalDate.now().minusYears(1)));
		UUID level = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\":\"Level\"}'::jsonb, 1)", level, version);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S1', '{\"en\":\"Subject\"}'::jsonb)", subject, version);
		UUID topic = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, title_i18n, sequence)
				values (?, ?, ?, ?, '{"en":"Counting"}'::jsonb, 1)""", topic, version, subject, level);
		UUID first = Ids.newId();
		UUID second = Ids.newId();
		int sequence = 1;
		for (UUID o : List.of(first, second)) {
			this.jdbc.update("""
					insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence)
					values (?, ?, ?, ?, '{"en":"Count"}'::jsonb, ?)""", o, version, topic, "OBJ-" + sequence, sequence);
			sequence++;
		}
		return List.of(first, second);
	}

	@Test
	void tagsFollowTheResourceAndNeverWidenAccess() throws Exception {
		Lib l = lib("cur-tags");
		curriculum(l.schoolId(), true);
		List<UUID> objectives = objectives();
		UUID forFive = shared(l, l.teacher5(), "Counting to ten", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		UUID forSix = shared(l, l.teacher6(), "Counting to twenty", rule("GRADE_LEVEL", "gradeLevelId", l.grade6()));
		JsonNode tagged = call(HttpMethod.PUT, l.base() + "/resources/" + forFive + "/objectives", l.teacher5(), Map.of("objectiveIds", List.of(objectives.get(0))), 200);
		assertThat(tagged.size()).isEqualTo(1);
		assertThat(tagged.get(0).get("objective").get("id").asString()).isEqualTo(objectives.get(0).toString());
		call(HttpMethod.PUT, l.base() + "/resources/" + forSix + "/objectives", l.teacher6(), Map.of("objectiveIds", List.of(objectives.get(0), objectives.get(1))), 200);
		// reading the tags is reading the resource
		assertThat(get(l.base() + "/resources/" + forFive + "/objectives", l.s5A()).size()).isEqualTo(1);
		assertThat(get(l.base() + "/resources/" + forFive, l.s5A()).get("objectives").size()).isEqualTo(1);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + forFive + "/objectives", l.s6A(), null)).isEqualTo(404);
		// browse by objective returns only what the caller can read
		assertThat(browse(l, l.s5A(), "objectiveId=" + objectives.get(0))).containsExactly(forFive);
		assertThat(browse(l, l.s6A(), "objectiveId=" + objectives.get(0))).containsExactly(forSix);
		assertThat(browse(l, l.admin(), "objectiveId=" + objectives.get(0))).containsExactlyInAnyOrder(forFive, forSix);
		assertThat(browse(l, l.s5A(), "objectiveId=" + objectives.get(1))).isEmpty();
		// only those who may edit tag: readers and other teachers cannot
		for (Persona who : List.of(l.s5A(), l.g5A(), l.teacher6(), l.staffOnly())) {
			int status = statusOf(HttpMethod.PUT, l.base() + "/resources/" + forFive + "/objectives", who, Map.of("objectiveIds", List.of()));
			assertThat(status).as(who.name()).isIn(403, 404);
		}
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + forFive + "/objectives", l.s5A(), Map.of("objectiveIds", List.of()), 403)).isEqualTo("curriculum.tag_denied");
		// a manager may; a hidden resource's tags are not readable by its audience
		call(HttpMethod.PUT, l.base() + "/resources/" + forFive + "/objectives", l.admin(), Map.of("objectiveIds", List.of(objectives.get(0), objectives.get(1))), 200);
		call(HttpMethod.POST, l.base() + "/resources/" + forFive + "/takedown", l.admin(), Map.of("reason", "Check it"), 200);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + forFive + "/objectives", l.s5A(), null)).isEqualTo(404);
		assertThat(browse(l, l.s5A(), "objectiveId=" + objectives.get(0))).isEmpty();
		// the tags go with the resource
		call(HttpMethod.DELETE, l.base() + "/resources/" + forSix, l.teacher6(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_type = 'LIBRARY_RESOURCE' and target_id = ?", Integer.class, forSix)).isZero();
	}

	@Test
	void aSchoolWithoutTheCurriculumFeatureSeesAndWritesNoTags() throws Exception {
		Lib l = lib("cur-off");
		List<UUID> objectives = objectives();
		UUID r = shared(l, l.teacher5(), "Untagged", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/objectives", l.teacher5(), Map.of("objectiveIds", List.of(objectives.get(0))), 403)).isEqualTo("curriculum.feature_disabled");
		assertThat(get(l.base() + "/resources/" + r + "/objectives", l.teacher5()).size()).isZero();
		curriculum(l.schoolId(), true);
		call(HttpMethod.PUT, l.base() + "/resources/" + r + "/objectives", l.teacher5(), Map.of("objectiveIds", List.of(objectives.get(0))), 200);
		curriculum(l.schoolId(), false);
		assertThat(get(l.base() + "/resources/" + r + "/objectives", l.s5A()).size()).isZero();
		assertThat(browse(l, l.s5A(), "objectiveId=" + objectives.get(0))).isEmpty();
		// an unknown objective is refused
		curriculum(l.schoolId(), true);
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/objectives", l.teacher5(), Map.of("objectiveIds", List.of(UUID.randomUUID())), 422)).isEqualTo("curriculum.objective_unavailable");
	}

}
