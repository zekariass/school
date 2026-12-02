package com.nemaz.school.curriculum;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The objective picker (M16a): who may browse, which versions a school is offered (its own system, else international or its
 * country; never a draft), the dates a version is in force, the topic tree, the objectives and the search. Who may call each
 * endpoint across every persona is also in {@code AuthorizationMatrixTest}.
 */
@IntegrationTest
class CurriculumPickerApiTest extends CurriculumTestSupport {

	@Autowired
	MockMvc mvc;

	@Autowired
	JsonMapper json;

	private record Call(int status, JsonNode body) {

		String code() {
			return this.body.path("code").asString("");
		}

	}

	private Call call(String url, Persona who) throws Exception {
		MvcResult result = this.mvc.perform(get(url).with(who.bearer())).andReturn();
		String text = result.getResponse().getContentAsString();
		return new Call(result.getResponse().getStatus(), text.isBlank() ? this.json.createObjectNode() : this.json.readTree(text));
	}

	private static String api(UUID school) {
		return "/api/v1/schools/" + school + "/curriculum";
	}

	private Persona teacher(UUID school, String label) {
		return this.personas.personaFor(label, this.personas.newTeacher(school, label));
	}

	/** The school gets an education system of its own, so lists in a test are not changed by other tests' data. */
	private UUID ownSystem(UUID school) {
		UUID system = system(countryOf(school));
		this.jdbc.update("update schools set education_system_id = ? where id = ?", system, school);
		return system;
	}

	private static List<String> ids(JsonNode array) {
		List<String> ids = new ArrayList<>();
		array.forEach((n) -> ids.add(n.get("id").asString()));
		return ids;
	}

	@Test
	void onlyStaffOfASchoolWithTheFeatureOnMayBrowse() throws Exception {
		UUID school = curriculumSchool("pick-who");
		UUID system = ownSystem(school);
		UUID version = version(system, "ACTIVE", LocalDate.now().minusYears(1), null);
		Persona teacher = teacher(school, "pick-who-teacher");
		Persona support = this.personas.personaFor("pick-who-support", this.personas.newStaff(school, "pick-who-support", "SUPPORT_STAFF"));
		Persona admin = this.personas.schoolAdmin(school, "pick-who-admin");
		Persona student = this.personas.personaFor("pick-who-student", this.personas.newStudent(school, "pick-who-student"));
		UUID childId = this.personas.newStudent(school, "pick-who-child");
		Persona guardian = this.personas.newUser("pick-who-guardian");
		this.personas.linkGuardian(childId, guardian.userId(), "ACTIVE", false);
		UUID otherSchool = curriculumSchool("pick-who-other");
		Persona otherAdmin = this.personas.schoolAdmin(otherSchool, "pick-who-other-admin");

		for (Persona staff : List.of(teacher, support, admin)) {
			Call versions = call(api(school) + "/versions", staff);
			assertThat(versions.status()).as(staff.name()).isEqualTo(200);
			assertThat(ids(versions.body())).contains(version.toString());
		}
		// a member who is not staff has seen the school, so it is a 403; an outsider is told the school does not exist
		assertThat(call(api(school) + "/versions", student).status()).isEqualTo(403);
		assertThat(call(api(school) + "/versions", student).code()).isEqualTo("curriculum.staff_only");
		assertThat(call(api(school) + "/versions", guardian).status()).isEqualTo(404);
		assertThat(call(api(school) + "/versions", otherAdmin).status()).isEqualTo(404);
		assertThat(call(api(school) + "/versions", otherAdmin).code()).isEqualTo("school.not_found");

		JsonNode caps = call(api(school) + "/capabilities", teacher).body();
		assertThat(caps.get("enabled").asBoolean()).isTrue();
		assertThat(caps.get("canBrowse").asBoolean()).isTrue();
		assertThat(caps.get("canManage").asBoolean()).isFalse();
		assertThat(call(api(school) + "/capabilities", admin).body().get("canManage").asBoolean()).isTrue();
		assertThat(call(api(school) + "/capabilities", student).body().get("canBrowse").asBoolean()).isFalse();
		assertThat(call(api(school) + "/capabilities", guardian).status()).isEqualTo(404);
	}

	@Test
	void aSchoolWithTheFeatureOffSeesNothing() throws Exception {
		UUID school = curriculumSchool("pick-off");
		UUID system = ownSystem(school);
		Tree data = fixture(system);
		Persona teacher = teacher(school, "pick-off-teacher");
		setFeature(school, false);
		Persona stranger = this.personas.newUser("pick-off-stranger");

		for (String path : List.of("/versions", "/versions/" + data.version + "/levels", "/versions/" + data.version + "/subjects",
				"/versions/" + data.version + "/topics", "/versions/" + data.version + "/objectives?topicId=" + data.topic,
				"/objectives/search?q=count")) {
			Call off = call(api(school) + path, teacher);
			assertThat(off.status()).as(path).isEqualTo(403);
			assertThat(off.code()).as(path).isEqualTo("curriculum.feature_disabled");
			// somebody who cannot see the school is told nothing about the switch
			assertThat(call(api(school) + path, stranger).status()).as(path).isEqualTo(404);
		}
		JsonNode caps = call(api(school) + "/capabilities", teacher).body();
		assertThat(caps.get("enabled").asBoolean()).isFalse();
		assertThat(caps.get("canBrowse").asBoolean()).isFalse();
		assertThat(caps.get("canManage").asBoolean()).isFalse();
	}

	@Test
	void theFeatureIsOffForEveryNewSchool() {
		UUID school = this.personas.newSchool("pick-default-off");
		assertThat(this.jdbc.queryForObject("select default_enabled from feature_definitions where key = 'curriculum'", Boolean.class))
			.isFalse();
		// even with a paid plan, no override: off
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", school);
		assertThat(this.jdbc.queryForObject("select count(*) from feature_overrides where feature_key = 'curriculum' and school_id = ?",
				Integer.class, school)).isZero();
		// and the free plan does not entitle it even when an override says on
		assertThat(this.jdbc.queryForObject("""
				select e.enabled from plan_entitlements e join subscription_plans p on p.id = e.plan_id
				where p.code = 'SCHOOL_FREE' and e.feature_key = 'curriculum'""", Boolean.class)).isFalse();
		assertThat(this.jdbc.queryForObject("""
				select e.enabled from plan_entitlements e join subscription_plans p on p.id = e.plan_id
				where p.code = 'SCHOOL_BASIC' and e.feature_key = 'curriculum'""", Boolean.class)).isTrue();
	}

	@Test
	void aSchoolIsOfferedOnlyTheVersionsItsEducationSystemsAllow() throws Exception {
		UUID school = curriculumSchool("pick-offer");
		Persona teacher = teacher(school, "pick-offer-teacher");
		String country = countryOf(school);
		String otherCountry = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class,
				country);
		LocalDate past = LocalDate.now().minusYears(1);
		UUID ofCountry = version(system(country), "ACTIVE", past, null);
		UUID international = version(system(null), "ACTIVE", past, null);
		UUID foreign = version(system(otherCountry), "ACTIVE", past, null);
		UUID draft = version(system(country), "DRAFT", past, null);
		UUID retired = version(system(country), "RETIRED", past, past.plusMonths(6));
		UUID inactiveSystem = system(country);
		this.jdbc.update("update education_systems set is_active = false where id = ?", inactiveSystem);
		UUID inactive = version(inactiveSystem, "ACTIVE", past, null);

		List<String> offered = ids(call(api(school) + "/versions", teacher).body());
		assertThat(offered).contains(ofCountry.toString(), international.toString())
			.doesNotContain(foreign.toString(), draft.toString(), retired.toString(), inactive.toString());
		assertThat(ids(call(api(school) + "/versions?includeRetired=true", teacher).body())).contains(ofCountry.toString(),
				retired.toString()).doesNotContain(draft.toString(), foreign.toString());

		// a school with its own education system is offered that system only
		UUID own = system(country);
		UUID ownVersion = version(own, "ACTIVE", past, null);
		this.jdbc.update("update schools set education_system_id = ? where id = ?", own, school);
		assertThat(ids(call(api(school) + "/versions", teacher).body())).containsExactly(ownVersion.toString());

		// a version outside the offer is not browsable: the same 404 as an unknown id
		for (UUID hidden : List.of(draft, foreign, ofCountry, UUID.randomUUID())) {
			Call levels = call(api(school) + "/versions/" + hidden + "/levels", teacher);
			assertThat(levels.status()).as(hidden.toString()).isEqualTo(404);
			assertThat(levels.code()).isEqualTo("curriculum.version_not_found");
		}
		assertThat(call(api(school) + "/versions/" + ownVersion + "/levels", teacher).status()).isEqualTo(200);
	}

	@Test
	void effectiveDatesDecideWhichVersionsAcceptNewTags() throws Exception {
		UUID school = curriculumSchool("pick-dates");
		UUID system = ownSystem(school);
		Persona teacher = teacher(school, "pick-dates-teacher");
		LocalDate today = LocalDate.now(ZoneId.of(this.jdbc.queryForObject("select timezone from schools where id = ?", String.class, school)));
		UUID current = version(system, "ACTIVE", today.minusMonths(1), today.plusMonths(1));
		UUID startsToday = version(system, "ACTIVE", today, null);
		UUID endsToday = version(system, "ACTIVE", today.minusMonths(1), today);
		UUID future = version(system, "ACTIVE", today.plusDays(1), null);
		UUID ended = version(system, "ACTIVE", today.minusMonths(2), today.minusDays(1));

		JsonNode versions = call(api(school) + "/versions", teacher).body();
		java.util.Map<String, Boolean> effective = new java.util.HashMap<>();
		versions.forEach((v) -> effective.put(v.get("id").asString(), v.get("effectiveToday").asBoolean()));
		assertThat(effective).containsEntry(current.toString(), true)
			.containsEntry(startsToday.toString(), true)
			.containsEntry(endsToday.toString(), true)
			.containsEntry(future.toString(), false)
			.containsEntry(ended.toString(), false);
	}

	/** Two levels, two subjects, a topic with a child topic and objectives, and a second topic. */
	private record Tree(UUID version, UUID level1, UUID level2, UUID maths, UUID science, UUID unit, UUID topic, UUID second, UUID o1,
			UUID o2, UUID o3) {
	}

	private Tree fixture(UUID system) {
		UUID version = version(system, "ACTIVE", LocalDate.now().minusYears(1), null);
		UUID level1 = level(version, "G1", 1);
		UUID level2 = level(version, "G2", 2);
		UUID maths = subject(version, "MATH");
		UUID science = subject(version, "SCI");
		UUID unit = topic(version, maths, level1, null, "Numbers", 1);
		UUID topic = topic(version, maths, level1, unit, "Counting", 1);
		UUID second = topic(version, science, level2, null, "Plants", 2);
		UUID o1 = objective(version, topic, "M1.1", "Count to ten", 1);
		UUID o2 = objective(version, topic, "M1.2", "Add 50% more_than one", 2);
		UUID o3 = objective(version, second, "S2.1", "Name the parts of a plant", 1);
		return new Tree(version, level1, level2, maths, science, unit, topic, second, o1, o2, o3);
	}

	@Test
	void theTreeCanBeBrowsedLevelsSubjectsTopicsAndObjectives() throws Exception {
		UUID school = curriculumSchool("pick-tree");
		UUID system = ownSystem(school);
		Tree m = fixture(system);
		Persona teacher = teacher(school, "pick-tree-teacher");
		String base = api(school) + "/versions/" + m.version;

		JsonNode levels = call(base + "/levels", teacher).body();
		assertThat(ids(levels)).containsExactly(m.level1.toString(), m.level2.toString());
		assertThat(levels.get(0).get("name").get("en").asString()).isEqualTo("Level G1");
		assertThat(ids(call(base + "/subjects", teacher).body())).containsExactlyInAnyOrder(m.maths.toString(), m.science.toString());

		// the top level, then the children of a topic
		JsonNode top = call(base + "/topics", teacher).body();
		assertThat(ids(top.get("items"))).containsExactly(m.unit.toString(), m.second.toString());
		JsonNode unit = top.get("items").get(0);
		assertThat(unit.get("hasChildren").asBoolean()).isTrue();
		assertThat(unit.get("objectiveCount").asLong()).isZero();
		assertThat(top.get("items").get(1).get("hasChildren").asBoolean()).isFalse();
		assertThat(top.get("items").get(1).get("objectiveCount").asLong()).isEqualTo(1);
		assertThat(ids(call(base + "/topics?parentTopicId=" + m.unit, teacher).body().get("items"))).containsExactly(m.topic.toString());
		assertThat(ids(call(base + "/topics?subjectId=" + m.science, teacher).body().get("items"))).containsExactly(m.second.toString());
		assertThat(ids(call(base + "/topics?levelId=" + m.level2, teacher).body().get("items"))).containsExactly(m.second.toString());
		// ids of another version match nothing
		assertThat(call(base + "/topics?subjectId=" + UUID.randomUUID(), teacher).body().get("items")).isEmpty();

		// paging by keyset
		JsonNode first = call(base + "/topics?limit=1", teacher).body();
		assertThat(ids(first.get("items"))).containsExactly(m.unit.toString());
		String cursor = first.get("nextCursor").asString();
		JsonNode next = call(base + "/topics?limit=1&cursor=" + cursor, teacher).body();
		assertThat(ids(next.get("items"))).containsExactly(m.second.toString());
		assertThat(next.has("nextCursor") && !next.get("nextCursor").isNull()).isFalse();
		assertThat(call(base + "/topics?cursor=not-a-cursor", teacher).status()).isEqualTo(400);

		JsonNode objectives = call(base + "/objectives?topicId=" + m.topic + "&limit=1", teacher).body();
		assertThat(ids(objectives.get("items"))).containsExactly(m.o1.toString());
		JsonNode o = objectives.get("items").get(0);
		assertThat(o.get("code").asString()).isEqualTo("M1.1");
		assertThat(o.get("description").get("en").asString()).isEqualTo("Count to ten");
		assertThat(o.get("topicTitle").get("en").asString()).isEqualTo("Counting");
		assertThat(o.get("subjectId").asString()).isEqualTo(m.maths.toString());
		assertThat(o.get("levelId").asString()).isEqualTo(m.level1.toString());
		JsonNode more = call(base + "/objectives?topicId=" + m.topic + "&limit=1&cursor=" + objectives.get("nextCursor").asString(), teacher)
			.body();
		assertThat(ids(more.get("items"))).containsExactly(m.o2.toString());
		assertThat(call(base + "/objectives", teacher).status()).isEqualTo(400);
	}

	@Test
	void searchFindsObjectivesInVersionsInForceAndTreatsWildcardsAsText() throws Exception {
		UUID school = curriculumSchool("pick-search");
		UUID system = ownSystem(school);
		Tree m = fixture(system);
		LocalDate today = LocalDate.now();
		// a version that is ACTIVE but not yet in force, and a retired one: their objectives cannot be tagged, so they are not found
		Tree notYet = fixture(system);
		this.jdbc.update("update curriculum_versions set effective_from = ? where id = ?", java.sql.Date.valueOf(today.plusDays(3)), notYet.version);
		Tree retired = fixture(system);
		this.jdbc.update("update curriculum_versions set status = 'RETIRED' where id = ?", retired.version);
		Persona teacher = teacher(school, "pick-search-teacher");
		String search = api(school) + "/objectives/search";

		assertThat(ids(call(search + "?q=count", teacher).body().get("items"))).containsExactly(m.o1.toString());
		// the code, in another case, and the standard reference
		assertThat(ids(call(search + "?q=m1.1", teacher).body().get("items"))).containsExactly(m.o1.toString());
		this.jdbc.update("update learning_objectives set standard_reference = 'CCSS.MATH.1.OA' where id = ?", m.o3);
		assertThat(ids(call(search + "?q=ccss.math", teacher).body().get("items"))).containsExactly(m.o3.toString());
		// narrowing
		assertThat(ids(call(search + "?q=plant&subjectId=" + m.science, teacher).body().get("items"))).containsExactly(m.o3.toString());
		assertThat(call(search + "?q=plant&subjectId=" + m.maths, teacher).body().get("items")).isEmpty();
		// the search is ordered by id; two ids made in the same millisecond are ordered by their random bits, so compute the order
		List<String> m1ByIdOrder = java.util.stream.Stream.of(m.o1, m.o2).map(UUID::toString).sorted().toList();
		assertThat(ids(call(search + "?q=m1&levelId=" + m.level1 + "&versionId=" + m.version, teacher).body().get("items")))
			.containsExactlyElementsOf(m1ByIdOrder);
		assertThat(call(search + "?q=count&versionId=" + notYet.version, teacher).body().get("items")).isEmpty();
		assertThat(call(search + "?q=count&versionId=" + retired.version, teacher).body().get("items")).isEmpty();
		// % and _ are plain characters
		assertThat(ids(call(search + "?q=50% more_than", teacher).body().get("items"))).containsExactly(m.o2.toString());
		assertThat(call(search + "?q=5%%", teacher).body().get("items")).isEmpty();
		assertThat(call(search + "?q=mo_e", teacher).body().get("items")).isEmpty();
		// paging
		JsonNode page = call(search + "?q=m1&limit=1", teacher).body();
		assertThat(page.get("items")).hasSize(1);
		assertThat(ids(page.get("items"))).containsExactly(m1ByIdOrder.get(0));
		assertThat(ids(call(search + "?q=m1&limit=1&cursor=" + page.get("nextCursor").asString(), teacher).body().get("items")))
			.containsExactly(m1ByIdOrder.get(1));
		// the query must have 2 to 100 characters
		assertThat(call(search + "?q=c", teacher).code()).isEqualTo("curriculum.search_invalid");
		assertThat(call(search + "?q=c", teacher).status()).isEqualTo(422);
		assertThat(call(search + "?q=" + "x".repeat(101), teacher).status()).isEqualTo(422);
		assertThat(call(search + "?q=   ", teacher).status()).isEqualTo(422);
	}

	@Test
	void anotherSchoolsEducationSystemIsNeverSearched() throws Exception {
		UUID school = curriculumSchool("pick-search-a");
		UUID other = curriculumSchool("pick-search-b");
		ownSystem(school);
		UUID otherSystem = ownSystem(other);
		Tree theirs = fixture(otherSystem);
		Persona teacher = teacher(school, "pick-search-a-teacher");
		assertThat(call(api(school) + "/objectives/search?q=count", teacher).body().get("items")).isEmpty();
		assertThat(call(api(school) + "/versions/" + theirs.version + "/levels", teacher).status()).isEqualTo(404);
	}

	@Test
	void thePlatformListShowsEveryVersionToPlatformAdministratorsOnly() throws Exception {
		UUID system = system(null);
		UUID draft = version(system, "DRAFT", LocalDate.now(), null);
		UUID active = version(system, "ACTIVE", LocalDate.now().minusYears(1), null);
		UUID level = level(active, "G1", 1);
		UUID subject = subject(active, "MATH");
		UUID topic = topic(active, subject, level, null, "Numbers", 1);
		objective(active, topic, "M1", "Count", 1);
		this.jdbc.update("update curriculum_versions set source = 'Test source', owner = 'Test owner', license = 'Test licence' where id = ?",
				active);
		Persona admin = this.personas.platformAdmin();

		Call all = call("/api/v1/platform/curriculum/versions?educationSystemId=" + system, admin);
		assertThat(all.status()).isEqualTo(200);
		// newest id first: two ids made in the same millisecond are ordered by their random bits, so compute the order the way
		// Postgres compares uuids (byte by byte, which is the order of their lower-case text)
		List<String> newestFirst = java.util.stream.Stream.of(active, draft)
			.map(UUID::toString)
			.sorted(java.util.Comparator.reverseOrder())
			.toList();
		assertThat(ids(all.body().get("items"))).containsExactlyElementsOf(newestFirst);
		JsonNode row = null;
		for (JsonNode item : all.body().get("items")) {
			if (item.get("id").asString().equals(active.toString())) {
				row = item;
			}
		}
		assertThat(row).isNotNull();
		assertThat(row.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(row.get("source").asString()).isEqualTo("Test source");
		assertThat(row.get("license").asString()).isEqualTo("Test licence");
		assertThat(row.get("levelCount").asLong()).isEqualTo(1);
		assertThat(row.get("topicCount").asLong()).isEqualTo(1);
		assertThat(row.get("objectiveCount").asLong()).isEqualTo(1);
		assertThat(ids(call("/api/v1/platform/curriculum/versions?educationSystemId=" + system + "&status=DRAFT", admin).body().get("items")))
			.containsExactly(draft.toString());
		assertThat(call("/api/v1/platform/curriculum/versions?status=NOPE", admin).status()).isEqualTo(400);
		JsonNode page = call("/api/v1/platform/curriculum/versions?educationSystemId=" + system + "&limit=1", admin).body();
		assertThat(page.get("items")).hasSize(1);
		assertThat(ids(call("/api/v1/platform/curriculum/versions?educationSystemId=" + system + "&limit=1&cursor="
				+ page.get("nextCursor").asString(), admin).body().get("items"))).containsExactly(newestFirst.get(1));

		UUID school = curriculumSchool("pick-platform");
		Persona schoolAdmin = this.personas.schoolAdmin(school, "pick-platform-admin");
		assertThat(call("/api/v1/platform/curriculum/versions", schoolAdmin).status()).isEqualTo(403);
	}

}
