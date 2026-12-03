package com.nemaz.school.lessonplans;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A format is data: the seeded samples (labelled as samples), a school's own format, and a format added later by the platform
 * that takes over as the default with no code change. Platform templates of these tests belong to education systems of their
 * own, so that no other test sees them.
 */
@IntegrationTest
class LessonPlanTemplateTest extends LessonPlanTestSupport {

	private static final String PLATFORM = "/api/v1/platform/lesson-plan-templates";

	private static List<String> keys(JsonNode template) {
		List<String> out = new ArrayList<>();
		template.get("fields").forEach((f) -> out.add(f.get("key").asString()));
		return out;
	}

	private JsonNode templates(World w, Persona as, String level) throws Exception {
		return call(HttpMethod.GET, w.base() + "/lesson-plan-templates?planLevel=" + level, as, null, 200);
	}

	private static JsonNode theDefault(JsonNode list) {
		JsonNode found = null;
		for (JsonNode t : list) {
			if (t.get("isDefault").asBoolean()) {
				assertThat(found).as("one default").isNull();
				found = t;
			}
		}
		return found;
	}

	private static Map<String, Object> field(String key, String type, boolean required) {
		return body("key", key, "type", type, "required", required, "label", body("en", "Section " + key));
	}

	@Test
	void theSeededFormatsAreSamplesAndSayThatTheyAreNotOfficial() throws Exception {
		World w = world("lp-sample");
		for (String level : List.of("ANNUAL", "TERM", "WEEKLY", "DAILY")) {
			JsonNode sample = null;
			for (JsonNode t : templates(w, w.lead(), level)) {
				if (t.get("code").asString().equals("SAMPLE_" + level)) {
					sample = t;
				}
			}
			assertThat(sample).as(level).isNotNull();
			assertThat(sample.get("sample").asBoolean()).isTrue();
			assertThat(sample.get("source").asString()).isEqualTo("PLATFORM");
			assertThat(sample.get("name").get("en").asString()).startsWith("Sample").contains("not an official format");
			assertThat(sample.get("name").has("am")).isTrue();
			assertThat(sample.has("countryCode") && !sample.get("countryCode").isNull()).isFalse();
		}
		JsonNode daily = theDefault(templates(w, w.lead(), "DAILY"));
		assertThat(keys(daily)).containsExactly("objectives", "lesson_content", "teaching_methods", "teaching_aids", "activities", "assessment",
				"homework", "reflection");
		assertThat(this.jdbc.queryForObject("select count(*) from lesson_plan_templates where source = 'MOE' and school_id is null and is_sample",
				Integer.class)).isZero();
	}

	@Test
	void aSchoolsOwnFormatBecomesItsDefaultAndANewVersionRetiresTheOld() throws Exception {
		World w = world("lp-school-format");
		String url = w.base() + "/lesson-plan-templates";
		Map<String, Object> request = body("code", "OUR_DAILY", "planLevel", "DAILY", "name", body("en", "Our daily plan"), "fields",
				List.of(field("goal", "TEXT", true), field("steps", "ACTIVITIES", false)));
		assertThat(failure(HttpMethod.POST, url, w.lead(), request, 403)).isEqualTo("lesson_plan.manage_denied");
		JsonNode first = call(HttpMethod.POST, url, w.admin(), request, 201);
		assertThat(first.get("source").asString()).isEqualTo("SCHOOL");
		assertThat(first.get("fields").get(0).get("maxLength").asInt()).isEqualTo(300);
		assertThat(theDefault(templates(w, w.lead(), "DAILY")).get("id").asString()).isEqualTo(first.get("id").asString());
		JsonNode plan = createPlan(w, w.lead(), daily(w, MONDAY, "content", body("goal", "Halves")));
		assertThat(plan.get("template").get("code").asString()).isEqualTo("OUR_DAILY");

		JsonNode second = call(HttpMethod.POST, url, w.admin(), request, 201);
		assertThat(second.get("templateVersion").asInt()).isEqualTo(2);
		List<String> ids = new ArrayList<>();
		templates(w, w.lead(), "DAILY").forEach((t) -> ids.add(t.get("id").asString()));
		assertThat(ids).contains(second.get("id").asString()).doesNotContain(first.get("id").asString());
		// the plan keeps the version it was written against and still validates against it
		JsonNode kept = plan(w, w.lead(), planId(plan));
		assertThat(kept.get("template").get("id").asString()).isEqualTo(first.get("id").asString());
		assertThat(failure(HttpMethod.PATCH, w.plans() + "/" + planId(plan), w.lead(), body("version", 0, "content", body("goal", "a\nb")), 400))
			.isEqualTo("lesson_plan.content_invalid");
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, MONDAY, "templateId", first.get("id").asString()), 400))
			.isEqualTo("lesson_plan.template_invalid");

		assertThat(failure(HttpMethod.POST, url, w.admin(), body("code", "OUR_DAILY", "planLevel", "WEEKLY", "name", body("en", "x"), "fields",
				List.of(field("goal", "TEXT", true))), 409)).isEqualTo("lesson_plan.template_level_conflict");
		JsonNode retired = call(HttpMethod.PUT, url + "/" + second.get("id").asString() + "/active", w.admin(), body("active", false), 200);
		assertThat(retired.get("active").asBoolean()).isFalse();
		assertThat(theDefault(templates(w, w.lead(), "DAILY")).get("source").asString()).isNotEqualTo("SCHOOL");

		// another school neither sees nor touches it
		String elsewhere = "/api/v1/schools/" + w.otherSchool() + "/lesson-plan-templates";
		call(HttpMethod.GET, elsewhere, w.otherTeacher(), null, 200).forEach((t) -> assertThat(t.get("code").asString()).isNotEqualTo("OUR_DAILY"));
		assertThat(failure(HttpMethod.PUT, elsewhere + "/" + first.get("id").asString() + "/active", w.otherAdmin(), body("active", true), 404))
			.isEqualTo("lesson_plan.template_not_found");
		// and a school cannot retire a platform template
		UUID sample = this.jdbc.queryForObject("select id from lesson_plan_templates where code = 'SAMPLE_DAILY' and school_id is null", UUID.class);
		assertThat(failure(HttpMethod.PUT, url + "/" + sample + "/active", w.admin(), body("active", false), 404))
			.isEqualTo("lesson_plan.template_not_found");
	}

	@Test
	void aFormatAddedByThePlatformTakesOverWithoutACodeChange() throws Exception {
		World w = world("lp-official");
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) select ?, country_code, ?, 'Test system' from schools where id = ?",
				system, "LPF_" + system.toString().replace("-", "").substring(14).toUpperCase(), w.school());
		this.jdbc.update("update schools set education_system_id = ? where id = ?", system, w.school());
		Persona platform = this.personas.platformAdmin();
		Map<String, Object> format = body("code", "FORMAT_" + system.toString().replace("-", "").substring(14).toUpperCase(), "planLevel", "DAILY",
				"name", body("en", "A ministry format of a test system"), "source", "MOE", "educationSystemId", system, "fields",
				List.of(field("competency", "LONG_TEXT", true)));
		assertThat(statusOf(HttpMethod.POST, PLATFORM, w.admin(), format)).isEqualTo(403);
		JsonNode created = call(HttpMethod.POST, PLATFORM, platform, format, 201);
		assertThat(created.get("sample").asBoolean()).isFalse();
		JsonNode daily = theDefault(templates(w, w.lead(), "DAILY"));
		assertThat(daily.get("id").asString()).isEqualTo(created.get("id").asString());
		assertThat(keys(createPlan(w, w.lead(), daily(w, MONDAY)).get("template"))).containsExactly("competency");
		// only that education system's schools get it
		call(HttpMethod.GET, "/api/v1/schools/" + w.otherSchool() + "/lesson-plan-templates", w.otherTeacher(), null, 200)
			.forEach((t) -> assertThat(t.get("id").asString()).isNotEqualTo(created.get("id").asString()));
		List<String> listed = new ArrayList<>();
		call(HttpMethod.GET, PLATFORM, platform, null, 200).forEach((t) -> listed.add(t.get("id").asString()));
		assertThat(listed).contains(created.get("id").asString());
		call(HttpMethod.PUT, PLATFORM + "/" + created.get("id").asString() + "/active", platform, body("active", false), 200);
		assertThat(theDefault(templates(w, w.lead(), "DAILY")).get("sample").asBoolean()).isTrue();

		assertThat(failure(HttpMethod.POST, PLATFORM, platform, with(format, "source", "SCHOOL"), 400)).isEqualTo("lesson_plan.template_source_invalid");
		assertThat(failure(HttpMethod.POST, PLATFORM, platform, with(format, "sample", true), 400)).isEqualTo("lesson_plan.template_source_invalid");
		assertThat(failure(HttpMethod.POST, PLATFORM, platform, with(format, "countryCode", "QQ"), 400)).isEqualTo("lesson_plan.country_unknown");
		assertThat(failure(HttpMethod.POST, PLATFORM, platform, with(format, "educationSystemId", Ids.newId()), 400))
			.isEqualTo("lesson_plan.education_system_unknown");
		assertThat(failure(HttpMethod.POST, PLATFORM, platform, with(format, "code", "lower"), 400)).isEqualTo("lesson_plan.template_code_invalid");
		assertThat(failure(HttpMethod.POST, PLATFORM, platform, with(format, "name", body("qq", "x")), 400)).isEqualTo("lesson_plan.labels_invalid");
		assertThat(failure(HttpMethod.POST, PLATFORM, platform,
				with(format, "fields", List.of(field("twice", "TEXT", false), field("twice", "TEXT", false))), 400))
			.isEqualTo("lesson_plan.template_fields_invalid");
	}

	@Test
	void aTemplatesContentIsImmutableInTheDatabase() {
		UUID sample = this.jdbc.queryForObject("select id from lesson_plan_templates where code = 'SAMPLE_DAILY' and school_id is null", UUID.class);
		assertThatThrownBy(() -> this.jdbc.update("update lesson_plan_templates set fields = '[1]'::jsonb where id = ?", sample))
			.hasMessageContaining("content is immutable");
		assertThatThrownBy(() -> this.jdbc.update("update lesson_plan_templates set is_sample = false where id = ?", sample))
			.hasMessageContaining("content is immutable");
	}

	private static Map<String, Object> with(Map<String, Object> map, String key, Object value) {
		Map<String, Object> copy = new java.util.LinkedHashMap<>(map);
		copy.put(key, value);
		return copy;
	}

	private int statusOf(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

}
