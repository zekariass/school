package com.nemaz.school.tutors;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.tutoring.application.HomeRequestMaintenance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the home tutorials (M48, a child's address): the address, the requirements text and the child's first name are planted, every
 * flow runs (including refused ones and the jobs), and then every place that must stay clean is searched: audit rows, the event publication
 * table, notifications of every user, the idempotency store, the application log and the error answers. The address exists only as an
 * envelope in its own column; the requirements text only in its own column; the child's name only in the learner row.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class HomeRequestsNoTextLeakTest extends HomeRequestTestSupport {

	private static final String ADDRESS_CANARY = "CANARYADDRESSXQZ";

	private static final String TEXT_CANARY = "CANARYREQUIREMENTSXQZ";

	private static final String NAME_CANARY = "CANARYKIDXQZ";

	@Autowired
	HomeRequestMaintenance maintenance;

	@Test
	void theAddressTheRequirementsAndTheChildsNameStayInTheirOwnColumns(CapturedOutput output) throws Exception {
		World w = world("canary");
		// the child's name is planted in a learner of this family
		UUID kid = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "OWN", "firstName", NAME_CANARY, "birthYear",
				java.time.LocalDate.now(java.time.ZoneOffset.UTC).getYear() - 8, "birthMonth", 2), 201), "id");
		var body = new java.util.LinkedHashMap<>(valid(w));
		body.put("learnerId", kid);
		body.put("requirements", TEXT_CANARY + " allergies");
		String key = UUID.randomUUID().toString();
		var response = post(HOME, w.family(), body, key).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		post(HOME, w.family(), body, key).andReturn();
		UUID id = UUID.fromString(this.json.readTree(response.getContentAsString()).get("id").asString());
		// refused calls go through the error path with the canary in the input
		var tooLong = new java.util.LinkedHashMap<>(valid(w));
		tooLong.put("requirements", TEXT_CANARY + "x".repeat(1100));
		call(HttpMethod.POST, HOME, w.family(), tooLong, 400);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS_CANARY), 409);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(7), 60), time(day(7), 60))), 400);
		JsonNode tutorView = call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200);
		assertThat(tutorView.toString()).contains(NAME_CANARY).contains(TEXT_CANARY);   // what the tutor may read: the name and the text, through the API only
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS_CANARY + " house 1"), 204);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "x"), 400);
		String refused = perform(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS_CANARY + "y".repeat(400))).andReturn().getResponse()
			.getContentAsString();
		assertThat(refused).doesNotContain(ADDRESS_CANARY);
		call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 200);
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 200);
		assertThat(perform(HttpMethod.GET, HOME + "/" + id + "/address", this.personas.platformAdmin(), null).andReturn().getResponse().getStatus()).isIn(403, 404);
		// a second family: decline, propose, expiry and the retention job
		World b = withAnotherFamily(w, "canary-b");
		var bBody = new java.util.LinkedHashMap<>(valid(b));
		bBody.put("requirements", TEXT_CANARY + " second");
		UUID second = id(call(HttpMethod.POST, HOME, b.family(), bBody, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(9), 60))), 200);
		call(HttpMethod.POST, HOME + "/" + second + "/accept-proposal", b.family(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + second + "/address", b.family(), map("address", ADDRESS_CANARY + " other"), 204);
		call(HttpMethod.POST, HOME + "/" + second + "/cancel", b.family(), null, 200);
		World c = withAnotherFamily(w, "canary-c");
		var cBody = new java.util.LinkedHashMap<>(valid(c));
		cBody.put("requirements", TEXT_CANARY + " third");
		call(HttpMethod.POST, HOME, c.family(), cBody, 201);
		this.clock.advance(Duration.ofDays(5));
		this.maintenance.expire();
		this.maintenance.retain();
		this.clock.advance(Duration.ofDays(60));
		this.maintenance.retain();
		this.clock.reset();

		// the canaries exist where they belong (the jobs above ended and erased the earlier ones: planted again)
		World d = world("canary-d");
		UUID fourth = id(call(HttpMethod.POST, HOME, d.family(), map("tutorId", d.tutor().userId(), "serviceId", d.serviceId(), "learnerId", d.learnerId(), "areaId",
				d.familyArea(), "preferredTimes", List.of(time(day(3), 60)), "requirements", TEXT_CANARY + " fourth"), 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + fourth + "/accept", d.tutor(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + fourth + "/address", d.family(), map("address", ADDRESS_CANARY + " fourth"), 204);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where requirements like '" + TEXT_CANARY + "%'", Integer.class)).isGreaterThanOrEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests r where (to_jsonb(r) - 'requirements')::text like '%CANARY%'", Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests r where to_jsonb(r)::text like '%" + ADDRESS_CANARY + "%'", Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_request_times t where to_jsonb(t)::text like '%CANARY%'", Integer.class)).isZero();

		String audit = String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') || coalesce(target_type, '') from audit_logs", String.class));
		assertThat(audit).doesNotContain(ADDRESS_CANARY).doesNotContain(TEXT_CANARY).doesNotContain(NAME_CANARY);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutoring.home_%'", Integer.class)).isGreaterThanOrEqualTo(8);
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class));
		assertThat(events).doesNotContain(ADDRESS_CANARY).doesNotContain(TEXT_CANARY).doesNotContain(NAME_CANARY);
		String notices = String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications", String.class));
		assertThat(notices).doesNotContain(ADDRESS_CANARY).doesNotContain(TEXT_CANARY).doesNotContain(NAME_CANARY);
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where type_code like 'TUTORING_HOME_%'", Integer.class)).isGreaterThanOrEqualTo(8);
		// the idempotency store keeps the answer of the create: ids and state, no text and no name
		String stored = String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys where user_id = ?", String.class, w.family().userId()));
		assertThat(stored).doesNotContain(ADDRESS_CANARY).doesNotContain(TEXT_CANARY).doesNotContain(NAME_CANARY);
		// the application log, errors included
		assertThat(output.getAll()).doesNotContain(ADDRESS_CANARY).doesNotContain(TEXT_CANARY).doesNotContain(NAME_CANARY);
	}

}
