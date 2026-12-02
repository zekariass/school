package com.nemaz.school.curriculum;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The platform's curriculum editor (M16b): systems, the life of a version (DRAFT, ACTIVE, RETIRED), the rule that an ACTIVE
 * version's content is immutable (a new version is a clone), the content of a draft, who may use the editor, and that audit rows
 * carry ids and never the text. Every endpoint is also in {@code AuthorizationMatrixTest}.
 */
@IntegrationTest
class CurriculumEditorApiTest extends CurriculumApiSupport {

	private static int counter;

	/**
	 * The school's list of education systems it may choose from shows the first 200 active ones by name, and every test of this class
	 * makes some: switching them off afterwards keeps this class from filling that list for the tests that run after it (the
	 * adoption tests look for their own systems in it).
	 */
	@AfterEach
	void switchOffTheSystemsThisTestMade() {
		this.jdbc.update("update education_systems set is_active = false where name = 'Editor test system'");
	}

	private static synchronized String unique(String prefix) {
		return prefix + (++counter) + (System.nanoTime() % 100000);
	}

	private UUID newSystem(String country) throws Exception {
		Map<String, Object> body = new java.util.HashMap<>();
		body.put("code", "ED_" + unique("S"));
		body.put("name", "Editor test system");
		if (country != null) {
			body.put("countryCode", country);
		}
		Call created = post(PLATFORM + "/systems", admin(), body);
		assertThat(created.status()).isEqualTo(201);
		return UUID.fromString(created.id());
	}

	private UUID newDraft(UUID system) throws Exception {
		Call created = post(PLATFORM + "/versions", admin(), Map.of("educationSystemId", system, "name", "Test syllabus", "versionLabel",
				unique("v"), "effectiveFrom", "2026-01-01", "source", "An invented source", "owner", "Nobody", "license", "None"));
		assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
		assertThat(created.body().get("status").asString()).isEqualTo("DRAFT");
		return UUID.fromString(created.id());
	}

	private record Tree(UUID version, UUID level, UUID subject, UUID topic, UUID child, UUID objective) {
	}

	/** A draft with one level, one subject, a topic with a child topic and an objective under the child, built through the API. */
	private Tree draftWithContent() throws Exception {
		UUID version = newDraft(newSystem(null));
		String base = PLATFORM + "/versions/" + version;
		UUID level = UUID.fromString(post(base + "/levels", admin(), Map.of("code", "L1", "name", Map.of("en", "Level one"), "sequence", 1, "typicalAgeMin", 6, "typicalAgeMax", 7)).id());
		UUID subject = UUID.fromString(post(base + "/subjects", admin(), Map.of("code", "MATH", "name", Map.of("en", "Mathematics", "am", "ሂሳብ"))).id());
		UUID topic = UUID.fromString(post(base + "/topics", admin(), Map.of("subjectId", subject, "levelId", level, "code", "T1", "title", Map.of("en", "Numbers"), "sequence", 1)).id());
		UUID child = UUID.fromString(post(base + "/topics", admin(), Map.of("subjectId", subject, "levelId", level, "parentTopicId", topic, "title", Map.of("en", "Counting"), "sequence", 1)).id());
		UUID objective = UUID.fromString(post(base + "/objectives", admin(), Map.of("topicId", child, "code", "O1", "description", Map.of("en", "Count to ten"), "sequence", 1)).id());
		return new Tree(version, level, subject, topic, child, objective);
	}

	@Test
	void onlyPlatformAdministratorsMayUseTheEditor() throws Exception {
		UUID school = curriculumSchool("ed-who");
		Persona schoolAdmin = this.personas.schoolAdmin(school, "ed-who-admin");
		Persona teacher = this.personas.personaFor("ed-who-teacher", this.personas.newTeacher(school, "ed-who-teacher"));
		for (Persona who : List.of(schoolAdmin, teacher, this.personas.plainUser())) {
			assertThat(get(PLATFORM + "/systems", who).status()).as(who.name()).isEqualTo(403);
			assertThat(post(PLATFORM + "/systems", who, Map.of("code", "NOPE_X", "name", "x")).status()).as(who.name()).isEqualTo(403);
		}
		assertThat(get(PLATFORM + "/systems", admin()).status()).isEqualTo(200);
	}

	@Test
	void educationSystemsHaveAUniqueCodeADataCountryAndAnOptimisticLock() throws Exception {
		String country = this.jdbc.queryForObject("select code from countries order by code limit 1", String.class);
		UUID system = newSystem(country);
		Map<String, Object> same = Map.of("code", this.jdbc.queryForObject("select code from education_systems where id = ?", String.class, system), "name", "Again");
		assertThat(post(PLATFORM + "/systems", admin(), same).code()).isEqualTo("curriculum.system_code_taken");
		assertThat(post(PLATFORM + "/systems", admin(), Map.of("code", unique("NOCOUNTRY_"), "name", "x", "countryCode", "ZZ")).code())
			.isEqualTo("curriculum.country_unknown");
		assertThat(post(PLATFORM + "/systems", admin(), Map.of("code", "bad code", "name", "x")).status()).isEqualTo(400);

		Call changed = call(HttpMethod.PATCH, PLATFORM + "/systems/" + system, admin(), Map.of("name", "Renamed", "expectedVersion", 0));
		assertThat(changed.status()).isEqualTo(200);
		assertThat(changed.body().get("name").asString()).isEqualTo("Renamed");
		assertThat(changed.body().get("rowVersion").asInt()).isEqualTo(1);
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/systems/" + system, admin(), Map.of("name", "Stale", "expectedVersion", 0)).code())
			.isEqualTo("curriculum.version_conflict");
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/systems/" + UUID.randomUUID(), admin(), Map.of("name", "x")).status()).isEqualTo(404);
		// an inactive system takes no new version
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/systems/" + system, admin(), Map.of("active", false)).status()).isEqualTo(200);
		assertThat(post(PLATFORM + "/versions", admin(), Map.of("educationSystemId", system, "name", "x", "versionLabel", "v1", "effectiveFrom", "2026-01-01"))
			.code()).isEqualTo("curriculum.system_inactive");
		assertThat(get(PLATFORM + "/systems", admin()).body().get("items").size()).isGreaterThan(0);
	}

	@Test
	void aVersionIsCreatedAsADraftThatNoSchoolSeesAndCannotBeActivatedEmpty() throws Exception {
		UUID school = curriculumSchool("ed-draft");
		UUID system = newSystem(null);
		UUID version = newDraft(system);
		Persona teacher = this.personas.personaFor("ed-draft-teacher", this.personas.newTeacher(school, "ed-draft-teacher"));
		JsonNode offered = get("/api/v1/schools/" + school + "/curriculum/versions", teacher).body();
		offered.forEach((v) -> assertThat(v.get("id").asString()).isNotEqualTo(version.toString()));
		assertThat(get("/api/v1/schools/" + school + "/curriculum/versions/" + version + "/levels", teacher).status()).isEqualTo(404);

		Call label = post(PLATFORM + "/versions", admin(), Map.of("educationSystemId", system, "name", "Dup", "versionLabel",
				this.jdbc.queryForObject("select version_label from curriculum_versions where id = ?", String.class, version), "effectiveFrom", "2026-01-01"));
		assertThat(label.code()).isEqualTo("curriculum.version_label_taken");
		assertThat(post(PLATFORM + "/versions", admin(), Map.of("educationSystemId", system, "name", "x", "versionLabel", unique("d"), "effectiveFrom",
				"2026-02-01", "effectiveTo", "2026-01-01")).code()).isEqualTo("curriculum.dates_invalid");
		assertThat(post(PLATFORM + "/versions/" + version + "/activate", admin(), null).code()).isEqualTo("curriculum.version_empty");
		assertThat(post(PLATFORM + "/versions/" + version + "/retire", admin(), null).code()).isEqualTo("curriculum.version_not_active");
		Call detail = get(PLATFORM + "/versions/" + version, admin());
		assertThat(detail.body().get("source").asString()).isEqualTo("An invented source");
		assertThat(detail.body().get("levelCount").asInt()).isZero();
	}

	@Test
	void aDraftIsEditedThroughTheApiWithItsReferencesAndHierarchyChecked() throws Exception {
		Tree t = draftWithContent();
		String base = PLATFORM + "/versions/" + t.version;
		assertThat(get(base + "/levels", admin()).body().get(0).get("code").asString()).isEqualTo("L1");
		JsonNode topics = get(base + "/topics?subjectId=" + t.subject, admin()).body();
		assertThat(topics.get("items").get(0).get("hasChildren").asBoolean()).isTrue();
		assertThat(get(base + "/objectives?topicId=" + t.child, admin()).body().get("items").get(0).get("code").asString()).isEqualTo("O1");

		assertThat(post(base + "/levels", admin(), Map.of("code", "L1", "name", Map.of("en", "Again"), "sequence", 2)).code()).isEqualTo("curriculum.code_taken");
		assertThat(post(base + "/levels", admin(), Map.of("code", "L2", "name", Map.of("zz", "No such language"), "sequence", 2)).code())
			.isEqualTo("curriculum.language_unknown");
		assertThat(post(base + "/levels", admin(), Map.of("code", "L2", "name", Map.of("en", " "), "sequence", 2)).code()).isEqualTo("curriculum.labels_invalid");
		assertThat(post(base + "/levels", admin(), Map.of("code", "L3", "name", Map.of("en", "x"), "sequence", 99999)).code()).isEqualTo("curriculum.sequence_invalid");
		assertThat(post(base + "/levels", admin(), Map.of("code", "L3", "name", Map.of("en", "x"), "sequence", 3, "typicalAgeMin", 9, "typicalAgeMax", 5)).code())
			.isEqualTo("curriculum.age_invalid");
		// a topic of another version's subject, and a child of another level
		UUID otherLevel = UUID.fromString(post(base + "/levels", admin(), Map.of("code", "L2", "name", Map.of("en", "Level two"), "sequence", 2)).id());
		UUID elsewhere = newDraft(newSystem(null));
		UUID foreign = UUID.fromString(post(PLATFORM + "/versions/" + elsewhere + "/subjects", admin(), Map.of("code", "FOREIGN", "name", Map.of("en", "x"))).id());
		assertThat(post(base + "/topics", admin(), Map.of("subjectId", foreign, "levelId", t.level, "title", Map.of("en", "x"), "sequence", 1)).code())
			.isEqualTo("curriculum.reference_invalid");
		assertThat(post(base + "/topics", admin(), Map.of("subjectId", t.subject, "levelId", otherLevel, "parentTopicId", t.topic, "title", Map.of("en", "x"),
				"sequence", 1)).code()).isEqualTo("curriculum.reference_invalid");
		assertThat(post(base + "/topics", admin(), Map.of("subjectId", t.subject, "levelId", t.level, "code", "T1", "title", Map.of("en", "x"), "sequence", 1)).code())
			.isEqualTo("curriculum.code_taken");

		// updates, and what cannot change
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/topics/" + t.child, admin(), Map.of("title", Map.of("en", "Counting up"), "sequence", 5)).status()).isEqualTo(204);
		assertThat(this.jdbc.queryForObject("select title_i18n ->> 'en' from curriculum_topics where id = ?", String.class, t.child)).isEqualTo("Counting up");
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/levels/" + t.level, admin(), Map.of("clearAges", true)).status()).isEqualTo(204);
		assertThat(this.jdbc.queryForObject("select typical_age_min from academic_levels where id = ?", Integer.class, t.level)).isNull();
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/objectives/" + t.objective, admin(), Map.of("objectiveType", "COMPETENCY", "standardReference", "REF 7")).status())
			.isEqualTo(204);
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/objectives/" + UUID.randomUUID(), admin(), Map.of("sequence", 2)).code()).isEqualTo("curriculum.objective_not_found");

		// deleting what is still used is refused; deleting leaves first works
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/topics/" + t.topic, admin(), null).code()).isEqualTo("curriculum.in_use");
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/levels/" + t.level, admin(), null).code()).isEqualTo("curriculum.in_use");
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/subjects/" + t.subject, admin(), null).code()).isEqualTo("curriculum.in_use");
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/objectives/" + t.objective, admin(), null).status()).isEqualTo(204);
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/topics/" + t.child, admin(), null).status()).isEqualTo(204);
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/topics/" + t.topic, admin(), null).status()).isEqualTo(204);
	}

	@Test
	void anActiveVersionsContentIsImmutableAndANewVersionIsAClone() throws Exception {
		Tree t = draftWithContent();
		String base = PLATFORM + "/versions/" + t.version;
		Call activated = post(base + "/activate", admin(), null);
		assertThat(activated.status()).as(activated.body().toString()).isEqualTo(200);
		assertThat(activated.body().get("status").asString()).isEqualTo("ACTIVE");
		assertThat(activated.body().has("activatedAt")).isTrue();
		assertThat(post(base + "/activate", admin(), null).code()).isEqualTo("curriculum.version_not_draft");

		// every content edit is refused with the same code
		for (Call refused : List.of(post(base + "/levels", admin(), Map.of("code", "L9", "name", Map.of("en", "x"), "sequence", 9)),
				post(base + "/subjects", admin(), Map.of("code", "S9", "name", Map.of("en", "x"))),
				post(base + "/topics", admin(), Map.of("subjectId", t.subject, "levelId", t.level, "title", Map.of("en", "x"), "sequence", 9)),
				post(base + "/objectives", admin(), Map.of("topicId", t.child, "description", Map.of("en", "x"), "sequence", 9)),
				call(HttpMethod.PATCH, PLATFORM + "/levels/" + t.level, admin(), Map.of("sequence", 4)),
				call(HttpMethod.PATCH, PLATFORM + "/subjects/" + t.subject, admin(), Map.of("name", Map.of("en", "x"))),
				call(HttpMethod.PATCH, PLATFORM + "/topics/" + t.topic, admin(), Map.of("sequence", 4)),
				call(HttpMethod.PATCH, PLATFORM + "/objectives/" + t.objective, admin(), Map.of("sequence", 4)),
				call(HttpMethod.DELETE, PLATFORM + "/objectives/" + t.objective, admin(), null),
				call(HttpMethod.DELETE, base, admin(), null))) {
			assertThat(refused.status()).isEqualTo(409);
			assertThat(refused.code()).isEqualTo("curriculum.version_not_editable");
		}
		// the label and the start date are fixed, the description and the end are not
		assertThat(call(HttpMethod.PATCH, base, admin(), Map.of("versionLabel", "other")).code()).isEqualTo("curriculum.version_not_editable");
		assertThat(call(HttpMethod.PATCH, base, admin(), Map.of("effectiveFrom", "2026-03-01")).code()).isEqualTo("curriculum.version_not_editable");
		Call ended = call(HttpMethod.PATCH, base, admin(), Map.of("name", "Renamed syllabus", "effectiveTo", "2030-12-31", "license", "CC0"));
		assertThat(ended.status()).isEqualTo(200);
		assertThat(ended.body().get("effectiveTo").asString()).isEqualTo("2030-12-31");
		assertThat(call(HttpMethod.PATCH, base, admin(), Map.of("openEnded", true)).body().has("effectiveTo")).isFalse();

		// a clone is a new draft with its own ids and the same content
		Call clone = post(base + "/clone", admin(), Map.of("versionLabel", unique("c"), "effectiveFrom", "2027-01-01"));
		assertThat(clone.status()).as(clone.body().toString()).isEqualTo(201);
		UUID copy = UUID.fromString(clone.id());
		assertThat(copy).isNotEqualTo(t.version);
		assertThat(clone.body().get("status").asString()).isEqualTo("DRAFT");
		assertThat(clone.body().get("objectiveCount").asInt()).isEqualTo(1);
		assertThat(clone.body().get("topicCount").asInt()).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("""
				select count(*) from learning_objectives o join curriculum_topics t on t.id = o.curriculum_topic_id
				join curriculum_topics p on p.id = t.parent_topic_id where o.curriculum_version_id = ? and p.code = 'T1'
				  and p.curriculum_version_id = ?""", Integer.class, copy, copy)).as("the copy's hierarchy points inside the copy").isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from learning_objectives where id = ?", Integer.class, t.objective)).as("the original is untouched").isEqualTo(1);
		// the clone is edited and activated; the first version is retired and keeps its content
		String copyBase = PLATFORM + "/versions/" + copy;
		UUID copiedObjective = this.jdbc.queryForObject("select id from learning_objectives where curriculum_version_id = ?", UUID.class, copy);
		assertThat(call(HttpMethod.PATCH, PLATFORM + "/objectives/" + copiedObjective, admin(), Map.of("description", Map.of("en", "Count to twenty"))).status()).isEqualTo(204);
		assertThat(this.jdbc.queryForObject("select description_i18n ->> 'en' from learning_objectives where id = ?", String.class, t.objective)).isEqualTo("Count to ten");
		assertThat(post(copyBase + "/activate", admin(), null).status()).isEqualTo(200);

		Call retired = post(base + "/retire", admin(), Map.of("effectiveTo", "2028-06-30"));
		assertThat(retired.status()).isEqualTo(200);
		assertThat(retired.body().get("status").asString()).isEqualTo("RETIRED");
		assertThat(retired.body().get("effectiveTo").asString()).isEqualTo("2028-06-30");
		assertThat(call(HttpMethod.PATCH, base, admin(), Map.of("name", "Too late")).code()).isEqualTo("curriculum.version_not_editable");
		assertThat(post(base + "/retire", admin(), null).code()).isEqualTo("curriculum.version_not_active");
		assertThat(post(base + "/clone", admin(), Map.of("versionLabel", unique("r"), "effectiveFrom", "2029-01-01")).status()).as("a retired version can still be cloned").isEqualTo(201);
	}

	@Test
	void aDraftIsDeletedWithItsContentButNeverAnActiveOne() throws Exception {
		Tree t = draftWithContent();
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/versions/" + t.version, admin(), null).status()).isEqualTo(204);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_topics where curriculum_version_id = ?", Integer.class, t.version)).isZero();
		assertThat(get(PLATFORM + "/versions/" + t.version, admin()).status()).isEqualTo(404);
		assertThat(call(HttpMethod.DELETE, PLATFORM + "/versions/" + UUID.randomUUID(), admin(), null).status()).isEqualTo(404);
	}

	@Test
	void retiringWithoutADateEndsTheVersionTodayAndNeverBeforeItStarted() throws Exception {
		Tree t = draftWithContent();
		this.jdbc.update("update curriculum_versions set effective_from = ? where id = ?", java.sql.Date.valueOf(LocalDate.now().plusYears(1)), t.version);
		assertThat(post(PLATFORM + "/versions/" + t.version + "/activate", admin(), null).status()).isEqualTo(200);
		Call retired = post(PLATFORM + "/versions/" + t.version + "/retire", admin(), null);
		assertThat(retired.status()).isEqualTo(200);
		assertThat(retired.body().get("effectiveTo").asString()).as("not before the start").isEqualTo(retired.body().get("effectiveFrom").asString());
	}

	@Test
	void auditRowsCarryIdsAndCodesNeverTheTexts() throws Exception {
		Tree t = draftWithContent();
		post(PLATFORM + "/versions/" + t.version + "/activate", admin(), null);
		List<String> rows = this.jdbc.queryForList("""
				select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs
				where action like 'curriculum.%' and (target_id = ? or metadata::text like ?)""", String.class, t.version, "%" + t.version + "%");
		assertThat(rows).isNotEmpty();
		assertThat(String.join(" ", rows)).doesNotContain("Count to ten", "Mathematics", "Numbers", "An invented source");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action in ('curriculum.version.create', 'curriculum.version.activate', "
				+ "'curriculum.content.create') and target_id in (?, ?, ?)", Integer.class, t.version, t.level, t.objective)).isGreaterThanOrEqualTo(3);
	}

}
