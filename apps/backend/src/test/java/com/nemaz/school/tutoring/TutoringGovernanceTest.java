package com.nemaz.school.tutoring;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a rules for the tutoring module (the learners of M44): the export holds only the person's own learners, a linked child only as
 * the child's id; erasure deletes them, also the learners that point at an erased child, and is idempotent. The module is not in the
 * list of modules without personal data.
 */
@IntegrationTest
class TutoringGovernanceTest extends TutoringTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
	}

	private ErasureContext context(UUID subject) {
		return new ErasureContext(Ids.newId(), subject, subject, Set.of());
	}

	@Test
	void theExportHoldsOnlyThePersonsOwnLearnersAndALinkedChildOnlyAsAnId() throws Exception {
		Persona family = adult("gov-family");
		Persona other = adult("gov-other");
		own(family, "GovAda", 2016, 2);
		own(other, "GovOtherChild", 2014, 7);
		UUID child = linkedChild(family, "GovLinkedName");
		call(HttpMethod.POST, LEARNERS, family, map("kind", "LINKED", "studentId", child), 201);
		call(HttpMethod.POST, LEARNERS, family, map("kind", "SELF"), 201);
		ExportSection section = hook().export(new DataSubject(family.userId()));
		String text = section.data().toString();
		assertThat(section.module()).isEqualTo("tutoring");
		assertThat(text).contains("GovAda", "2016", child.toString(), "SELF").doesNotContain("GovOtherChild").doesNotContain("GovLinkedName");
		assertThat(hook().export(new DataSubject(adult("gov-nobody").userId())).isEmpty()).isTrue();
	}

	@Test
	void erasureDeletesTheLearnersOfThePersonAndThoseThatPointAtAnErasedChildAndIsIdempotent() throws Exception {
		Persona family = adult("gov-erase-family");
		Persona sibling = adult("gov-erase-sibling");
		own(family, "EraseMe", 2016, 2);
		UUID child = linkedChild(family, "EraseChild");
		this.personas.linkGuardian(child, sibling.userId(), "ACTIVE", false);
		call(HttpMethod.POST, LEARNERS, family, map("kind", "LINKED", "studentId", child), 201);
		call(HttpMethod.POST, LEARNERS, sibling, map("kind", "LINKED", "studentId", child), 201);
		own(sibling, "SiblingOwn", 2012, 9);
		// the adult's own erasure leaves the other adult's learners alone
		assertThat(hook().erase(context(family.userId())).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learners where owner_user_id = ?", Integer.class, family.userId())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learners where owner_user_id = ?", Integer.class, sibling.userId())).isEqualTo(2);
		assertThat(hook().erase(context(family.userId())).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		// the erasure of the child removes every learner that points at it, whoever holds it, and nothing else
		assertThat(hook().erase(context(child)).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		JsonNode left = call(HttpMethod.GET, LEARNERS, sibling, null, 200);
		assertThat(names(left)).containsExactly("SiblingOwn");
	}

}
