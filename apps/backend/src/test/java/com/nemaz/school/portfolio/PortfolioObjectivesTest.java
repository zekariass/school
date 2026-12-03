package com.nemaz.school.portfolio;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Rule book P12: learning-objective tags on items, through the curriculum port. */
@IntegrationTest
class PortfolioObjectivesTest extends PortfolioFullTestSupport {

	private UUID item(Pf p, String visibility) throws Exception {
		UUID id = id(create(p.student1(), p, textBody("counting", "one two three", "mode", "SUBMIT", "visibility", visibility, "subjectId", p.mathsId()), 201));
		post(p.item(id) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		return id;
	}

	private String objectives(Pf p, UUID item) {
		return p.item(item) + "/objectives";
	}

	@Test
	void reviewersTagAnItemAndWhoeverMayReadTheItemReadsItsTags() throws Exception {
		Pf p = pff("ob1");
		List<UUID> objectives = curriculum(p);
		UUID item = item(p, "GUARDIANS");
		JsonNode tagged = call(HttpMethod.PUT, objectives(p, item), p.mathsTeacher(), body("objectiveIds", objectives), 200);
		assertThat(tagged).hasSize(2);
		for (Persona reader : List.of(p.student1(), p.guardian1(), p.lead(), p.co(), p.admin())) {
			assertThat(get(objectives(p, item), reader)).as(reader.name()).hasSize(2);
		}
		// readers who may not tag
		for (Persona reader : List.of(p.student1(), p.guardian1())) {
			assertThat(code(call(HttpMethod.PUT, objectives(p, item), reader, body("objectiveIds", List.of()), 403))).as(reader.name()).isEqualTo("curriculum.tag_denied");
		}
		// people who cannot read the item cannot read its tags
		for (Persona nobody : List.of(p.student2(), p.guardian2(), p.artTeacher(), p.assistant(), p.otherTeacher(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, objectives(p, item), nobody, null)).as(nobody.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.GET, objectives(p, item), null, null)).isEqualTo(401);
		// the item's capabilities say who may tag
		assertThat(get(p.item(item), p.mathsTeacher()).get("capabilities").get("canTagObjectives").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.student1()).get("capabilities").get("canTagObjectives").asBoolean()).isFalse();
		call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", List.of(objectives.getFirst())), 200);
		assertThat(get(objectives(p, item), p.student1())).hasSize(1);
		call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", List.of()), 200);
		assertThat(get(objectives(p, item), p.student1())).isEmpty();
	}

	@Test
	void tagsFollowTheItemsVisibilityLive() throws Exception {
		Pf p = pff("ob2");
		List<UUID> objectives = curriculum(p);
		UUID item = item(p, "GUARDIANS");
		call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", objectives), 200);
		cap(p, "STUDENT_TEACHER");
		assertThat(statusOf(HttpMethod.GET, objectives(p, item), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(objectives(p, item), p.student1())).hasSize(2);
		cap(p, "GUARDIANS");
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ? and student_id = ?", p.guardian1().userId(), p.s1());
		assertThat(statusOf(HttpMethod.GET, objectives(p, item), p.guardian1(), null)).isEqualTo(404);
		// an archived item keeps its tags but nobody changes them
		post(p.item(item) + "/archive", p.lead(), body(), 200);
		assertThat(code(call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", List.of()), 403))).isEqualTo("curriculum.tag_denied");
		assertThat(get(objectives(p, item), p.student1())).hasSize(2);
	}

	@Test
	void objectivesNeedTheFullPortfolioAndTheCurriculumFeature() throws Exception {
		Pf p = pf("ob3");
		List<UUID> objectives = curriculum(p);
		UUID item = item(p, "GUARDIANS");
		assertThat(code(call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", objectives), 403))).isEqualTo("portfolio.full_disabled");
		assertThat(code(call(HttpMethod.GET, objectives(p, item), p.student1(), null, 403))).isEqualTo("portfolio.full_disabled");
		full(p, true);
		call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", objectives), 200);
		// the curriculum feature off: nothing is shown or written
		this.jdbc.update("update feature_overrides set enabled = false where feature_key = 'curriculum' and school_id = ?", p.schoolId());
		this.caches.getCache("school-configuration").clear();
		assertThat(code(call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", List.of()), 403))).isEqualTo("curriculum.feature_disabled");
		assertThat(get(objectives(p, item), p.student1())).isEmpty();
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canTagObjectives").asBoolean()).isFalse();
		// an objective of nowhere is refused
		this.jdbc.update("update feature_overrides set enabled = true where feature_key = 'curriculum' and school_id = ?", p.schoolId());
		this.caches.getCache("school-configuration").clear();
		assertThat(statusOf(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", List.of(newId())))).isGreaterThanOrEqualTo(400);
	}

	@Test
	void deletingTheItemRemovesItsTagsAndADraftIsNeverTagged() throws Exception {
		Pf p = pff("ob4");
		List<UUID> objectives = curriculum(p);
		UUID item = item(p, "GUARDIANS");
		call(HttpMethod.PUT, objectives(p, item), p.lead(), body("objectiveIds", objectives), 200);
		assertThat(count("select count(*) from curriculum_mappings where target_type = 'PORTFOLIO_ITEM' and target_id = ?", item)).isEqualTo(2);
		call(HttpMethod.DELETE, p.item(item), p.lead(), null, 204);
		assertThat(count("select count(*) from curriculum_mappings where target_type = 'PORTFOLIO_ITEM' and target_id = ?", item)).isZero();
		UUID draft = draft(p, p.student1(), "draft");
		assertThat(statusOf(HttpMethod.PUT, objectives(p, draft), p.lead(), body("objectiveIds", objectives))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PUT, objectives(p, draft), p.student1(), body("objectiveIds", objectives))).isEqualTo(403);
	}

}
