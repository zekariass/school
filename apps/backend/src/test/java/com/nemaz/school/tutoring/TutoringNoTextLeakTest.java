package com.nemaz.school.tutoring;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the learners (M44, children's data): a child's first name exists in {@code tutoring_learners} and nowhere else, never in an
 * audit row, an event, a notification, a log line or an error. The same flows run with planted names, then every place that must stay
 * clean is searched.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TutoringNoTextLeakTest extends TutoringTestSupport {

	private static final String CANARY = "CANARYCHILD";

	@Test
	void aLearnersFirstNameStaysInItsOwnRow(CapturedOutput output) throws Exception {
		Persona family = adult("canary-family");
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		JsonNode created = own(family, CANARY + "One", today.getYear() - 8, 4);
		UUID id = id(created);
		call(HttpMethod.PATCH, LEARNERS + "/" + id, family, map("firstName", CANARY + "Two"), 200);
		// a refused name and a refused request go through the error path
		call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", CANARY + "x".repeat(40), "birthYear", 2015, "birthMonth", 3), 400);
		call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", CANARY + "Future", "birthYear", today.getYear() + 1, "birthMonth", 1), 400);
		UUID child = linkedChild(family, CANARY + "Linked");
		call(HttpMethod.POST, LEARNERS, family, map("kind", "LINKED", "studentId", child), 201);
		call(HttpMethod.POST, LEARNERS, family, map("kind", "SELF"), 201);
		call(HttpMethod.GET, LEARNERS, family, null, 200);
		call(HttpMethod.DELETE, LEARNERS + "/" + id, family, null, 204);
		JsonNode other = own(family, CANARY + "Three", today.getYear() - 7, 1);
		call(HttpMethod.GET, LEARNERS + "/" + id(other), family, null, 200);

		// the planted names exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learners where first_name like '" + CANARY + "%'", Integer.class)).isEqualTo(1);
		List<String> audit = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutoring.%'", String.class);
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(CANARY);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutoring.learner.%'", Integer.class)).isGreaterThanOrEqualTo(6);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(CANARY);
		assertThat(String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?",
				String.class, family.userId()))).doesNotContain(CANARY);
		// the application log, errors included, never carries the name
		assertThat(output.getAll()).doesNotContain(CANARY);
	}

}
