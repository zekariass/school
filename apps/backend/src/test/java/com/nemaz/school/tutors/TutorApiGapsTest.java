package com.nemaz.school.tutors;

import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * M44, the API gaps of the web lane: grades per subject and the days with a weekly window on a card, the caller's `saved` flag, the
 * lesson lengths in the capabilities, the closed reason code beside `canBook`, the declared members of the price-floor problem and
 * `Idempotency-Key` on every create (a linked learner answered with ids only).
 */
@IntegrationTest
class TutorApiGapsTest extends TutorServicesTestSupport {

	private static final String REQUIREMENT = "/api/v1/platform/tutors/requirements/ET/POLICE_CLEARANCE";

	@AfterEach
	void requirementBack() throws Exception {
		call(HttpMethod.PATCH, REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", true), 200);
	}

	private JsonNode card(Persona family, Persona tutor, String q) throws Exception {
		return call(HttpMethod.GET, DIR + "/search?q=" + q, family, null, 200).get("items").valueStream()
			.filter((c) -> c.get("tutorId").asString().equals(tutor.userId().toString()))
			.findFirst()
			.orElseThrow();
	}

	// --- cards: grades per subject, days, saved ------------------------------------------------------------------------------

	@Test
	void aCardCarriesTheLevelRangeOfEachSubjectTheDaysWithAWindowAndTheCallersSavedFlag() throws Exception {
		String tag = "gap" + Long.toHexString(System.nanoTime());
		Persona family = family("gap-family");
		Persona other = family("gap-other-family");
		Persona tutor = listedTutor("gap-tutor", tag + " maths", tag + " physics");
		// a curriculum with three levels, and the first subject linked to levels 1 to 2
		String code = "s" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
		UUID system = Ids.newId();
		UUID version = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, 'System')", system, COUNTRY, "SYS_" + code.toUpperCase());
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, 'V', ?, '2020-01-01', 'ACTIVE')", version,
				system, code);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, ?, '{\"en\": \"Maths\"}'::jsonb)", subject, version, "M-" + code);
		UUID l1 = Ids.newId();
		UUID l2 = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\": \"Grade 1\"}'::jsonb, 1)", l1, version);
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L2', '{\"en\": \"Grade 2\"}'::jsonb, 2)", l2, version);
		JsonNode me = call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200);
		UUID maths = me.get("subjects").valueStream().filter((s) -> s.get("subjectName").asString().endsWith("maths")).map((s) -> id(s, "id")).findFirst().orElseThrow();
		call(HttpMethod.PATCH, TUTORS + "/me/subjects/" + maths, tutor, map("curriculumSubjectId", subject, "levelFromId", l1, "levelToId", l2), 200);
		// weekly windows: Monday and Wednesday active, Friday switched off
		call(HttpMethod.PUT, TUTORS + "/me/availability", tutor, map("slots", List.of(map("dayOfWeek", 3, "startTime", "09:00", "endTime", "10:00"),
				map("dayOfWeek", 1, "startTime", "09:00", "endTime", "10:00"), map("dayOfWeek", 1, "startTime", "11:00", "endTime", "12:00"),
				map("dayOfWeek", 5, "startTime", "09:00", "endTime", "10:00", "active", false))), 200);

		JsonNode card = card(family, tutor, tag);
		assertThat(card.get("availableDays").valueStream().map(JsonNode::asInt).toList()).containsExactly(1, 3);
		JsonNode linked = card.get("subjectLevels").valueStream().filter((s) -> s.get("name").asString().endsWith("maths")).findFirst().orElseThrow();
		assertThat(linked.get("levelFrom").get("id").asString()).isEqualTo(l1.toString());
		assertThat(linked.get("levelFrom").get("name").get("en").asString()).isEqualTo("Grade 1");
		assertThat(linked.get("levelTo").get("id").asString()).isEqualTo(l2.toString());
		assertThat(linked.get("curriculumSubject").get("id").asString()).isEqualTo(subject.toString());
		// a subject without a link is listed with no levels; the names are the card's own list
		JsonNode plain = card.get("subjectLevels").valueStream().filter((s) -> s.get("name").asString().endsWith("physics")).findFirst().orElseThrow();
		assertThat(absent(plain, "levelFrom")).isTrue();
		assertThat(card.get("subjectLevels")).hasSize(2);
		// the same as the profile says
		JsonNode profile = call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200);
		assertThat(profile.get("subjects").valueStream().filter((s) -> s.get("name").asString().endsWith("maths")).findFirst().orElseThrow().get("levelFrom").get("id").asString())
			.isEqualTo(l1.toString());

		// saved: the caller's own flag on the card, the profile and the saved list, never another person's
		assertThat(card.get("saved").asBoolean()).isFalse();
		assertThat(profile.get("saved").asBoolean()).isFalse();
		call(HttpMethod.PUT, "/api/v1/tutoring/saved-tutors/" + tutor.userId(), family, null, 204);
		assertThat(card(family, tutor, tag).get("saved").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200).get("saved").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, "/api/v1/tutoring/saved-tutors", family, null, 200).get("items").get(0).get("saved").asBoolean()).isTrue();
		assertThat(card(other, tutor, tag).get("saved").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), other, null, 200).get("saved").asBoolean()).isFalse();
		call(HttpMethod.DELETE, "/api/v1/tutoring/saved-tutors/" + tutor.userId(), family, null, 204);
		assertThat(card(family, tutor, tag).get("saved").asBoolean()).isFalse();
	}

	// --- capabilities ---------------------------------------------------------------------------------------------------

	@Test
	void theCapabilitiesSayWhichLessonLengthsThePlatformAllows() throws Exception {
		Persona family = family("gap-capabilities-family");
		assertThat(call(HttpMethod.GET, DIR + "/capabilities", family, null, 200).get("lessonDurations").valueStream().map(JsonNode::asInt).toList()).containsExactly(30, 45, 60, 90);
		set("tutoring.durations", List.of(60, 20));
		assertThat(call(HttpMethod.GET, DIR + "/capabilities", family, null, 200).get("lessonDurations").valueStream().map(JsonNode::asInt).toList()).containsExactly(20, 60);
		// the country's value wins, like for the tutor's own list
		this.settings.set("tutoring.durations", SettingScope.country(COUNTRY), this.json.valueToTree(List.of(15, 30)), this.personas.platformAdmin().userId());
		assertThat(call(HttpMethod.GET, DIR + "/capabilities", family, null, 200).get("lessonDurations").valueStream().map(JsonNode::asInt).toList()).containsExactly(15, 30);
	}

	// --- why a service cannot be booked -----------------------------------------------------------------------------------------

	@Test
	void whenCanBookIsFalseACodeSaysWhyAndNeverMoreThanTheCode() throws Exception {
		noCommission();
		Persona family = family("gap-reason-family");
		Persona tutor = listedTutor("gap-reason-tutor", "Maths");
		call(HttpMethod.PATCH, REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", true), 200);
		UUID service = id(createService(tutor, online(subjectIds(tutor), "VIDEO", price(60, 1000)), 201), "id");
		JsonNode off = call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200).get("services").get(0);
		assertThat(off.get("canBook").asBoolean()).isFalse();
		assertThat(off.get("bookingUnavailableReason").asString()).isEqualTo("MARKETPLACE_OFF");
		marketplaceOn();
		JsonNode minors = call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200).get("services").get(0);
		assertThat(minors.get("canBook").asBoolean()).isFalse();
		assertThat(minors.get("bookingUnavailableReason").asString()).isEqualTo("MINORS_REQUIREMENTS_MISSING");
		// nothing else about the requirement or the tutor's documents is in the answer
		assertThat(minors.toString()).doesNotContain("POLICE").doesNotContain("document").doesNotContain("clearance");
		// adults only: bookable, and no code
		call(HttpMethod.PATCH, SERVICES + "/" + service, tutor, map("ageGroups", List.of("ADULT")), 200);
		JsonNode ok = call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200).get("services").get(0);
		assertThat(ok.get("canBook").asBoolean()).isTrue();
		assertThat(absent(ok, "bookingUnavailableReason")).isTrue();
	}

	// --- the declared problem members ---------------------------------------------------------------------------------------------

	@Test
	void thePriceBelowFloorProblemDeclaresItsExtraMembersInTheOpenApiDocument() throws Exception {
		// the committed snapshot is what clients are generated from (OpenApiSpecTest keeps it equal to the served document)
		JsonNode doc = this.json.readTree(java.nio.file.Files.readString(java.nio.file.Path.of("../../packages/api-client/openapi/openapi.json")));
		JsonNode schema = doc.get("components").get("schemas").get("TutoringPriceBelowFloorProblem");
		assertThat(schema).isNotNull();
		assertThat(schema.get("properties").propertyNames()).contains("floorMinor", "durationMinutes", "currencyCode", "code", "detail");
		assertThat(doc.get("paths").get("/api/v1/tutors/me/services").get("post").get("responses").get("422").toString()).contains("TutoringPriceBelowFloorProblem");
		assertThat(doc.get("paths").get("/api/v1/tutors/me/services/{serviceId}").get("patch").get("responses").get("422").toString()).contains("TutoringPriceBelowFloorProblem");
		assertThat(doc.get("paths").get("/api/v1/tutors/me/services/{serviceId}/resume").get("post").get("responses").get("422").toString())
			.contains("TutoringPriceBelowFloorProblem");
	}

	// --- Idempotency-Key on the creates ----------------------------------------------------------------------------------------------

	private MvcResult postWithKey(String url, Persona as, Object body, String key) throws Exception {
		return this.mvc.perform(post(url).with(as.bearer()).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body))).andReturn();
	}

	@Test
	void everyCreateReplaysTheSameAnswerForTheSameKeyAndLinkedLearnersAreAnsweredWithIdsOnly() throws Exception {
		noCommission();
		Persona tutor = tutor("gap-idem-tutor");
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of("Maths")), 200);
		// a service
		Object body = online(subjectIds(tutor), "VIDEO", price(60, 1000));
		MvcResult a = postWithKey(SERVICES, tutor, body, "svc-same");
		MvcResult b = postWithKey(SERVICES, tutor, body, "svc-same");
		assertThat(a.getResponse().getStatus()).isEqualTo(201);
		assertThat(b.getResponse().getStatus()).isEqualTo(201);
		assertThat(b.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
		assertThat(this.json.readTree(b.getResponse().getContentAsString())).isEqualTo(this.json.readTree(a.getResponse().getContentAsString()));
		assertThat(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services")).hasSize(1);
		// a day off
		String day = LocalDate.now(ZoneOffset.UTC).plusDays(4).toString();
		MvcResult d1 = postWithKey(TUTORS + "/me/availability/exceptions", tutor, map("startsOn", day, "endsOn", day), "off-same");
		MvcResult d2 = postWithKey(TUTORS + "/me/availability/exceptions", tutor, map("startsOn", day, "endsOn", day), "off-same");
		assertThat(d2.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
		assertThat(this.json.readTree(d2.getResponse().getContentAsString())).isEqualTo(this.json.readTree(d1.getResponse().getContentAsString()));
		assertThat(call(HttpMethod.GET, TUTORS + "/me/availability/exceptions", tutor, null, 200).get("items")).hasSize(1);
		// learners: an added child is replayed; a linked child is answered with ids only, so the stored answer has no name
		Persona guardian = family("gap-idem-guardian");
		this.settings.set("tutoring.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		Object own = map("kind", "OWN", "firstName", "Idem", "birthYear", 2015, "birthMonth", 3);
		MvcResult o1 = postWithKey("/api/v1/tutoring/learners", guardian, own, "own-same");
		MvcResult o2 = postWithKey("/api/v1/tutoring/learners", guardian, own, "own-same");
		assertThat(o1.getResponse().getStatus()).isEqualTo(201);
		assertThat(o2.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
		UUID school = this.personas.newSchool("tutor-gap-" + UUID.randomUUID().toString().substring(0, 8));
		UUID child = this.personas.newStudent(school, "IdemChildName");
		this.personas.linkGuardian(child, guardian.userId(), "ACTIVE", false);
		MvcResult l1 = postWithKey("/api/v1/tutoring/learners", guardian, map("kind", "LINKED", "studentId", child), "linked-same");
		MvcResult l2 = postWithKey("/api/v1/tutoring/learners", guardian, map("kind", "LINKED", "studentId", child), "linked-same");
		assertThat(l1.getResponse().getStatus()).isEqualTo(201);
		assertThat(l2.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
		JsonNode linked = this.json.readTree(l1.getResponse().getContentAsString());
		assertThat(linked.propertyNames()).doesNotContain("firstName", "gradeLabel", "ageYears");
		assertThat(this.jdbc.queryForList("select response_body::text from idempotency_keys where user_id = ? and key = 'linked-same'", String.class, guardian.userId()))
			.allSatisfy((stored) -> assertThat(stored).doesNotContain("IdemChildName"));
		this.settings.clear("tutoring.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
	}

}
