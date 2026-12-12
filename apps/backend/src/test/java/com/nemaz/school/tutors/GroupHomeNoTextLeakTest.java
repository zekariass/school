package com.nemaz.school.tutors;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/**
 * The canary of HOME group classes (M47d, a venue and a child's name): the venue and the child's first name are planted, every flow runs
 * (refused calls and the jobs included), and then every place that must stay clean is searched: audit rows, the event publication table,
 * notifications of every user, the idempotency store, the application log and the error answers. The venue exists only as an envelope in the
 * weekly time's own column, never in any other column of it, of a place or of a class; the child's name only in the learner row.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GroupHomeNoTextLeakTest extends GroupHomeTestSupport {

	private static final String VENUE_CANARY = "GROUPVENUECANARYXQZ";

	private static final String NAME_CANARY = "GROUPKIDCANARYXQZ";

	@Test
	void theVenueAndTheChildsNameStayInTheirOwnColumns(CapturedOutput output) throws Exception {
		World w = world("gcanary");
		UUID kid = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "OWN", "firstName", NAME_CANARY, "birthYear",
				java.time.LocalDate.now(java.time.ZoneOffset.UTC).getYear() - 8, "birthMonth", 2), 201), "id");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = draftSection(w, classId, 6, 2, null);
		// refused venues carry the canary through the error path
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", VENUE_CANARY + "y".repeat(400)), 400);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.family(), map("venue", VENUE_CANARY + " stranger"), 404);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", VENUE_CANARY + " first"), 200);
		call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/publish", w.tutor(), null, 200);
		String key = UUID.randomUUID().toString();
		var response = post(PLACES, w.family(), map("learnerId", kid, "sectionId", section), key).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		post(PLACES, w.family(), map("learnerId", kid, "sectionId", section), key).andReturn();
		UUID place = UUID.fromString(this.json.readTree(response.getContentAsString()).get("id").asString());
		JsonNode tutorView = call(HttpMethod.GET, TEACHING + "/group-sections/" + section, w.tutor(), null, 200);
		assertThat(tutorView.toString()).contains(NAME_CANARY).doesNotContain(VENUE_CANARY);   // the tutor reads the first name through the API only
		accept(w, place);
		call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 200);
		call(HttpMethod.GET, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), null, 200);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", VENUE_CANARY + " second"), 200);
		assertThat(perform(HttpMethod.GET, PLACES + "/" + place + "/venue", this.personas.platformAdmin(), null).andReturn().getResponse().getStatus()).isIn(403, 404);
		// a second family, an expired request and a cancelled time
		World b = withAnotherFamily(w, "gcanary-b");
		UUID other = request(b, section);
		call(HttpMethod.POST, TEACHING_PLACES + "/" + other + "/decline", w.tutor(), map("reasonCode", "NOT_A_FIT"), 200);
		UUID expiring = request(b, section);
		this.clock.advance(Duration.ofHours(80));
		this.groupJobs.sections();
		this.clock.reset();
		call(HttpMethod.POST, PLACES + "/" + place + "/cancel", w.family(), map("reasonCode", "OTHER"), 200);

		// planted again where it must exist: a live time with a venue and a request with the child's name
		World d = world("gcanary-d");
		UUID classD = homeClass(d, 1, 3, null);
		UUID sectionD = publishedSection(d, classD, 6, 2, null);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + sectionD + "/venue", d.tutor(), map("venue", VENUE_CANARY + " fourth"), 200);
		UUID placeD = request(d, sectionD);
		accept(d, placeD);
		assertThat(this.jdbc.queryForObject("select venue_envelope from tutoring_group_sections where id = ?", String.class, sectionD)).startsWith("v1.").doesNotContain("CANARYXQZ");
		for (String table : new String[] { "tutoring_group_sections", "tutoring_group_places", "tutoring_group_classes", "tutoring_group_sessions", "tutoring_learner_blocks" }) {
			assertThat(this.jdbc.queryForObject("select count(*) from " + table + " t where to_jsonb(t)::text like '%" + VENUE_CANARY + "%'", Integer.class))
				.as(table).isZero();
			assertThat(this.jdbc.queryForObject("select count(*) from " + table + " t where to_jsonb(t)::text like '%" + NAME_CANARY + "%'", Integer.class))
				.as(table).isZero();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learners where first_name = ?", Integer.class, NAME_CANARY)).isEqualTo(1);

		String audit = String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') || coalesce(target_type, '') from audit_logs",
				String.class));
		assertThat(audit).doesNotContain(VENUE_CANARY).doesNotContain(NAME_CANARY);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutoring.group_place.%' or action like 'tutoring.group_venue.%'", Integer.class))
			.isGreaterThanOrEqualTo(8);
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class));
		assertThat(events).doesNotContain(VENUE_CANARY).doesNotContain(NAME_CANARY);
		String notices = String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications", String.class));
		assertThat(notices).doesNotContain(VENUE_CANARY).doesNotContain(NAME_CANARY);
		String stored = String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys where user_id = ?", String.class, w.family().userId()));
		assertThat(stored).doesNotContain(VENUE_CANARY).doesNotContain(NAME_CANARY);
		assertThat(output.getAll()).doesNotContain(VENUE_CANARY).doesNotContain(NAME_CANARY);
		assertThat(expiring).isNotNull();
	}

}
