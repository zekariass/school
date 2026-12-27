package com.nemaz.school.assignments;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.RecordingTranslationProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Translate" of assignments (proposed decision D76): a published assignment's title and instructions for those who see it (the
 * assignments' one visibility predicate), never a draft, off by default, the class's students' names masked.
 */
@IntegrationTest
class AssignmentTranslationTest extends AssignmentTestSupport {

	@Autowired
	RecordingTranslationProvider translator;

	@AfterEach
	void resetTranslator() {
		this.translator.reset();
	}

	private static String url(Pf p, UUID id) {
		return one(p, id) + "/translation?language=om";
	}

	@Test
	void publishedAssignmentsForTheirAudienceWithTheClassNamesMasked() throws Exception {
		Pf p = fixture("asg-tr");
		UUID id = assignment(p, "title", "Fractions", "instructions", "Abel and Bethlehem: do exercise 4 together");
		assertThat(code(post(url(p, id), p.guardian1(), null, 403))).isEqualTo("assignments.translation_disabled");
		setting(p.schoolId(), "assignments.translation.enabled", true);
		assertThat(code(post(url(p, id), p.guardian1(), null, 503))).isEqualTo("translation.unavailable");
		this.translator.available(true);
		for (Persona outsider : List.of(p.otherGuardian(), p.otherStudent(), p.restricted(), p.revoked(), p.adminB(), p.studentB())) {
			assertThat(statusOf(HttpMethod.POST, url(p, id), outsider, null)).as(outsider.name()).isIn(403, 404);
		}
		assertThat(this.translator.received()).isEmpty();
		JsonNode translated = post(url(p, id), p.guardian1(), null, 200);
		assertThat(translated.get("title").asString()).isEqualTo("[om] Fractions");
		assertThat(translated.get("body").asString()).isEqualTo("[om] Abel and Bethlehem: do exercise 4 together");
		assertThat(translated.get("machineTranslated").asBoolean()).isTrue();
		assertThat(this.translator.received()).hasSize(2);
		this.translator.received().forEach((r) -> assertThat(r.text()).doesNotContain("Abel").doesNotContain("Bethlehem"));
		assertThat(post(url(p, id), p.student1(), null, 200).get("cached").asBoolean()).isTrue();
		assertThat(this.translator.received()).hasSize(2);
	}

	@Test
	void draftsAreNeverTranslated() throws Exception {
		Pf p = fixture("asg-tr-draft");
		setting(p.schoolId(), "assignments.translation.enabled", true);
		this.translator.available(true);
		UUID draft = assignment(p, "mode", "DRAFT");
		assertThat(code(post(url(p, draft), p.lead(), null, 409))).isEqualTo("assignments.translation_not_published");
		assertThat(statusOf(HttpMethod.POST, url(p, draft), p.guardian1(), null)).isEqualTo(404);
		assertThat(this.translator.received()).isEmpty();
	}

}
