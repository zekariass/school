package com.nemaz.school.tutors;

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
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, data governance and the canary of the services: the export holds a tutor's services, prices and days off and a family's saved
 * tutors (their own, never another person's); erasure removes them (a family without a profile included) and is idempotent; and the
 * words of a service stay in {@code tutor_services} and in what a family is shown, never in an audit row, an event, a notification
 * or a log line.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TutorServicesGovernanceTest extends TutorServicesTestSupport {

	private static final String CANARY = "CANARY-SERVICE";

	@Autowired
	List<PersonalDataHook> hooks;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutors")).findFirst().orElseThrow();
	}

	private ErasureContext context(Persona p) {
		return new ErasureContext(Ids.newId(), p.userId(), p.userId(), Set.of());
	}

	@Test
	void theExportHoldsTheServicesPricesDaysOffAndSavedTutorsOfThePersonOnly() throws Exception {
		noCommission();
		Persona tutor = listedTutor("gov-svc-tutor", "Maths");
		Persona other = listedTutor("gov-svc-other", "Maths");
		Persona family = family("gov-svc-family");
		createService(tutor, map("deliveryMode", "ONLINE", "mediaFormat", "VIDEO", "subjectIds", subjectIds(tutor), "description", "Plain description.", "prices",
				List.of(price(60, 12_345))), 201);
		createService(other, online(subjectIds(other), "AUDIO", price(60, 22_222)), 201);
		call(HttpMethod.POST, TUTORS + "/me/availability/exceptions", tutor,
				map("startsOn", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(2).toString(), "endsOn", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(2).toString()),
				201);
		approveListing(tutor); // the description is reviewed words: the tutor is in the directory again once approved
		call(HttpMethod.PUT, "/api/v1/tutoring/saved-tutors/" + tutor.userId(), family, null, 204);
		String exported = hook().export(new DataSubject(tutor.userId())).data().toString();
		assertThat(exported).contains("Plain description.", "12345", "ONLINE", "timeOff").doesNotContain("22222").doesNotContain(other.userId().toString());
		// a family without a profile exports what it saved, and only that
		ExportSection familySection = hook().export(new DataSubject(family.userId()));
		assertThat(familySection.data().keySet()).containsExactly("savedTutors");
		assertThat(familySection.data().toString()).contains(tutor.userId().toString()).doesNotContain(other.userId().toString());
		// erasure: the family's saves go (no profile to erase), the tutor's services cascade with the profile; both are idempotent
		assertThat(hook().erase(context(family)).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_saves where user_id = ?", Integer.class, family.userId())).isZero();
		assertThat(hook().erase(context(family)).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		assertThat(hook().erase(context(tutor)).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		for (String table : List.of("tutor_services where tutor_id", "tutor_availability_exceptions where tutor_id", "tutor_saves where tutor_id")) {
			assertThat(this.jdbc.queryForObject("select count(*) from " + table + " = ?", Integer.class, tutor.userId())).as(table).isZero();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_service_prices p join tutor_services s on s.id = p.service_id where s.tutor_id = ?", Integer.class,
				tutor.userId())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_services where tutor_id = ?", Integer.class, other.userId())).isEqualTo(1);
	}

	@Test
	void theWordsOfAServiceNeverReachAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		noCommission();
		homeOn();
		Persona tutor = listedTutor("canary-svc-tutor", CANARY + "-subject");
		Persona family = family("canary-svc-family");
		Persona reviewer = reviewer("canary-svc-reviewer");
		UUID id = id(createService(tutor, map("deliveryMode", "ONLINE", "mediaFormat", "VIDEO", "subjectIds", subjectIds(tutor), "description", CANARY + "-description", "prices",
				List.of(price(60, 5_000))), 201), "id");
		approveListing(tutor);
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("description", CANARY + "-edited"), 200);
		approveListing(tutor);
		JsonNode placed = call(HttpMethod.PUT, TUTORS + "/me/locations", tutor,
				map("locations", List.of(map("areaId", area(CANARY + "-area"), "neighbourhood", CANARY + "-neighbourhood"))), 200);
		approveListing(tutor);
		UUID place = id(placed.get("locations").get(0), "id");
		UUID home = id(createService(tutor, home(subjectIds(tutor), List.of(place), price(60, 9_000)), 201), "id");
		call(HttpMethod.PATCH, SERVICES + "/" + home, tutor, map("travelDescription", CANARY + "-travel"), 200);
		call(HttpMethod.POST, SERVICES + "/" + id + "/pause", tutor, null, 200);
		call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 200);
		call(HttpMethod.POST, TUTORS + "/me/availability/exceptions", tutor,
				map("startsOn", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(3).toString(), "endsOn", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(3).toString()),
				201);
		approveListing(tutor);
		call(HttpMethod.PUT, "/api/v1/tutoring/saved-tutors/" + tutor.userId(), family, null, 204);
		call(HttpMethod.GET, DIR + "/search?q=" + CANARY, family, null, 200);
		call(HttpMethod.GET, REVIEW + "/listing-reviews", reviewer, null, 200);
		call(HttpMethod.DELETE, SERVICES + "/" + home, tutor, null, 204);

		// the words exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_services where description like '" + CANARY + "%'", Integer.class)).isEqualTo(1);
		List<String> audit = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutor.%' or action like 'tutoring.%'", String.class);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutor.service.%'", Integer.class)).isGreaterThanOrEqualTo(5);
		assertThat(String.join("\n", audit)).doesNotContain(CANARY);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(CANARY);
		assertThat(String.join("\n", this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?", String.class, tutor.userId())))
			.doesNotContain(CANARY);
		assertThat(output.getAll()).doesNotContain(CANARY);
		// a family reads the reviewed description, once approved (it is the point), and the profile has no hidden field for the paused text
		JsonNode profile = call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200);
		assertThat(profile.get("services").get(0).get("description").asString()).isEqualTo(CANARY + "-edited");
	}

}
