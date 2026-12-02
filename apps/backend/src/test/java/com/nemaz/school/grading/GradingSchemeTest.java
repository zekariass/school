package com.nemaz.school.grading;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Grading schemes: the templates of the school's country (data from the seed), the school's own schemes and their bands, the
 * default and its resolution, who may read and write, and the switch.
 */
@IntegrationTest
class GradingSchemeTest extends GradingTestSupport {

	private static final List<java.util.Map<String, Object>> LETTERS = List.of(map("label", "A", "minValue", 80, "maxValue", 100), map("label", "B", "minValue", 60, "maxValue", 79.99),
			map("label", "C", "minValue", 0, "maxValue", 59.99));

	private JsonNode schemes(G g, Persona as) throws Exception {
		return get(g.grading() + "/schemes", as);
	}

	@Test
	void membersReadTheSchemesOfTheirCountryAndTheSchoolsOwn() throws Exception {
		G g = g("sch1");
		JsonNode list = schemes(g, g.lead());
		assertThat(list).isNotEmpty();
		JsonNode template = list.get(0);
		assertThat(template.get("template").asBoolean()).isTrue();
		assertThat(template.get("defaultScheme").asBoolean()).isTrue();
		assertThat(template.get("bands").size()).isGreaterThan(2);
		// the highest band first
		assertThat(template.get("bands").get(0).get("sortOrder").asInt()).isEqualTo(1);
		// templates of another country are not offered
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, g.schoolId());
		for (JsonNode s : list) {
			assertThat(s.get("countryCode").asString()).isEqualTo(country);
		}
	}

	@Test
	void aSchoolWritesItsOwnSchemeAndMakesItTheDefault() throws Exception {
		G g = g("sch2");
		JsonNode created = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(),
				map("name", "Our letters", "schemeType", "LETTER", "bands", LETTERS, "makeDefault", true), 201);
		assertThat(created.get("template").asBoolean()).isFalse();
		assertThat(created.get("defaultScheme").asBoolean()).isTrue();
		assertThat(created.get("maxValue").asDouble()).isEqualTo(100.0);
		// highest first, whatever order they were sent in
		assertThat(created.get("bands").get(0).get("label").asString()).isEqualTo("A");
		assertThat(created.get("bands").get(2).get("label").asString()).isEqualTo("C");
		JsonNode list = schemes(g, g.admin());
		assertThat(list.get(0).get("name").asString()).isEqualTo("Our letters");
		// the same name twice is refused
		assertThat(failure(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "our LETTERS", "schemeType", "LETTER", "bands", LETTERS), 409))
			.isEqualTo("grading.scheme_name_taken");
		// a second scheme made the default takes the flag away from the first
		JsonNode second = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Pass or fail", "schemeType", "PASS_FAIL",
				"bands", List.of(map("label", "Pass", "minValue", 50, "maxValue", 100), map("label", "Fail", "minValue", 0, "maxValue", 49.99))), 201);
		call(HttpMethod.POST, g.grading() + "/schemes/" + id(second) + "/default", g.admin(), null, 200);
		assertThat(this.jdbc.queryForList("select name from grading_schemes where school_id = ? and is_default", String.class, g.schoolId()))
			.containsExactly("Pass or fail");
	}

	@Test
	void bandsMustNotOverlapAndMustLieOnTheScale() throws Exception {
		G g = g("sch3");
		assertThat(failure(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Overlap", "schemeType", "LETTER",
				"bands", List.of(map("label", "A", "minValue", 50, "maxValue", 100), map("label", "B", "minValue", 0, "maxValue", 50))), 400))
			.isEqualTo("grading.bands_overlap");
		assertThat(failure(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Backwards", "schemeType", "LETTER",
				"bands", List.of(map("label", "A", "minValue", 90, "maxValue", 80))), 400)).isEqualTo("grading.band_invalid");
		assertThat(failure(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Off the scale", "schemeType", "LETTER", "maxValue", 10,
				"bands", List.of(map("label", "A", "minValue", 5, "maxValue", 11))), 400)).isEqualTo("grading.band_invalid");
		// a scale other than 100: 4.0 points
		JsonNode ok = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Four point", "schemeType", "GPA", "maxValue", 4,
				"bands", List.of(map("label", "Good", "minValue", 3, "maxValue", 4, "gpaValue", 3.5), map("label", "Weak", "minValue", 0, "maxValue", 2.99))), 201);
		assertThat(ok.get("maxValue").asDouble()).isEqualTo(4.0);
	}

	@Test
	void aTemplateIsCopiedNeverChanged() throws Exception {
		G g = g("sch4");
		JsonNode template = schemes(g, g.admin()).get(0);
		UUID templateId = id(template);
		assertThat(failure(HttpMethod.PUT, g.grading() + "/schemes/" + templateId, g.admin(),
				map("name", "Changed", "schemeType", "LETTER", "bands", LETTERS), 409)).isEqualTo("grading.template_read_only");
		assertThat(failure(HttpMethod.DELETE, g.grading() + "/schemes/" + templateId, g.admin(), null, 409)).isEqualTo("grading.template_read_only");
		JsonNode copy = call(HttpMethod.POST, g.grading() + "/schemes/from-template/" + templateId, g.admin(), map("name", "Our copy"), 201);
		assertThat(copy.get("template").asBoolean()).isFalse();
		assertThat(copy.get("copiedFromId").asString()).isEqualTo(templateId.toString());
		assertThat(copy.get("bands").size()).isEqualTo(template.get("bands").size());
		// the copy is the school's to change; the template is untouched
		call(HttpMethod.PUT, g.grading() + "/schemes/" + id(copy), g.admin(), map("name", "Our copy", "schemeType", "LETTER", "bands", LETTERS), 200);
		assertThat(get(g.grading() + "/schemes/" + templateId, g.lead()).get("bands").size()).isEqualTo(template.get("bands").size());
		// a template of another country is not there for this school
		UUID foreign = this.jdbc.queryForObject("select id from grading_schemes where school_id is null and country_code <> "
				+ "(select country_code from schools where id = ?) limit 1", UUID.class, g.schoolId());
		assertThat(failure(HttpMethod.POST, g.grading() + "/schemes/from-template/" + foreign, g.admin(), null, 404)).isEqualTo("grading.scheme_not_found");
	}

	@Test
	void theLabelOfAMarkComesFromTheAssessmentsSchemeElseTheSchoolsDefaultElseTheCountrys() throws Exception {
		G g = g("sch5");
		// no scheme of the school: the country's default template labels the mark (the seed's top band)
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Mid", 40, 50.0, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 40));
		String topLabel = resultOf(g, g.class1A(), exam, g.a1(), g.lead()).get("gradeLabel").asString();
		assertThat(topLabel).isEqualTo(schemes(g, g.lead()).get(0).get("bands").get(0).get("label").asString());
		// the school's own default takes over
		call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Ours", "schemeType", "LETTER", "bands", LETTERS, "makeDefault", true), 201);
		UUID exam2 = assessment(g, g.class1A(), g.maths(), g.period1(), "Final", 40, 50.0, g.lead());
		enter(g, g.class1A(), exam2, g.lead(), mark(g.a1(), 34), mark(g.a2(), 20));
		assertThat(resultOf(g, g.class1A(), exam2, g.a1(), g.lead()).get("gradeLabel").asString()).isEqualTo("A"); // 34 of 40 is 85
		assertThat(resultOf(g, g.class1A(), exam2, g.a2(), g.lead()).get("gradeLabel").asString()).isEqualTo("C"); // 50
		// a scheme named by the assessment wins over the default
		JsonNode pass = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Pass or fail", "schemeType", "PASS_FAIL",
				"bands", List.of(map("label", "Pass", "minValue", 50, "maxValue", 100), map("label", "Fail", "minValue", 0, "maxValue", 49.99))), 201);
		UUID exam3 = id(call(HttpMethod.POST, g.assessments(), g.lead(),
				map("assessmentType", "EXAM", "title", "Quiz-like", "maxScore", 10, "subjectId", g.maths(), "gradingSchemeId", id(pass)), 201));
		enter(g, g.class1A(), exam3, g.lead(), mark(g.a1(), 4), mark(g.a2(), 5));
		assertThat(resultOf(g, g.class1A(), exam3, g.a1(), g.lead()).get("gradeLabel").asString()).isEqualTo("Fail");
		assertThat(resultOf(g, g.class1A(), exam3, g.a2(), g.lead()).get("gradeLabel").asString()).isEqualTo("Pass");
		// changing the scheme later does not rewrite a label already given
		call(HttpMethod.PUT, g.grading() + "/schemes/" + id(pass), g.admin(), map("name", "Pass or fail", "schemeType", "PASS_FAIL",
				"bands", List.of(map("label", "OK", "minValue", 0, "maxValue", 100))), 200);
		assertThat(resultOf(g, g.class1A(), exam3, g.a2(), g.lead()).get("gradeLabel").asString()).isEqualTo("Pass");
	}

	@Test
	void aSchemeInUseCannotBeDeletedAndAnotherSchoolsIsNotFound() throws Exception {
		G g = g("sch6");
		JsonNode scheme = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Used", "schemeType", "LETTER", "bands", LETTERS), 201);
		call(HttpMethod.POST, g.assessments(), g.lead(),
				map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", g.maths(), "gradingSchemeId", id(scheme)), 201);
		assertThat(failure(HttpMethod.DELETE, g.grading() + "/schemes/" + id(scheme), g.admin(), null, 409)).isEqualTo("grading.scheme_in_use");
		G other = g("sch6o");
		JsonNode foreign = call(HttpMethod.POST, other.grading() + "/schemes", other.admin(), map("name", "Theirs", "schemeType", "LETTER", "bands", LETTERS), 201);
		assertThat(failure(HttpMethod.GET, g.grading() + "/schemes/" + id(foreign), g.admin(), null, 404)).isEqualTo("grading.scheme_not_found");
		assertThat(failure(HttpMethod.PUT, g.grading() + "/schemes/" + id(foreign), g.admin(),
				map("name", "Mine now", "schemeType", "LETTER", "bands", LETTERS), 404)).isEqualTo("grading.scheme_not_found");
		// an assessment cannot name another school's scheme
		assertThat(failure(HttpMethod.POST, g.assessments(), g.lead(),
				map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", g.maths(), "gradingSchemeId", id(foreign)), 400)).isEqualTo("grading.scheme_invalid");
		JsonNode unused = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Unused", "schemeType", "LETTER", "bands", LETTERS), 201);
		call(HttpMethod.DELETE, g.grading() + "/schemes/" + id(unused), g.admin(), null, 204);
	}

	@Test
	void onlyManagersWriteSchemesAndStrangersAndFamiliesDoNotReadThem() throws Exception {
		G g = g("sch7");
		Object body = map("name", "X", "schemeType", "LETTER", "bands", LETTERS);
		for (Persona p : List.of(g.lead(), g.mathsTeacher(), g.assistant(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.POST, g.grading() + "/schemes", p, body)).as("write by " + p.userId()).isEqualTo(403);
		}
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/schemes", g.studentA1(), null)).isEqualTo(200);
		for (Persona p : List.of(g.gA1(), g.outsider(), g.otherAdmin())) {
			assertThat(statusOf(HttpMethod.GET, g.grading() + "/schemes", p, null)).as("read by " + p.userId()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.POST, g.grading() + "/schemes", p, body)).isEqualTo(404);
		}
	}

	@Test
	void theFeatureShipsOffAndTheAnswerIsTheSameForEveryEndpoint() throws Exception {
		G g = g("sch8");
		this.configuration.setFeatureOverride("grading", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.GET, g.grading() + "/schemes", g.lead(), null, 403)).isEqualTo("grading.feature_disabled");
		assertThat(failure(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "X", "schemeType", "LETTER", "bands", LETTERS), 403))
			.isEqualTo("grading.feature_disabled");
		assertThat(failure(HttpMethod.GET, g.assessments(), g.lead(), null, 403)).isEqualTo("grading.feature_disabled");
		assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gA1(), null, 403)).isEqualTo("grading.feature_disabled");
		// the capabilities say so, for menus
		assertThat(get(g.grading() + "/capabilities", g.lead()).get("enabled").asBoolean()).isFalse();
		// without the switch the default really is off for a fresh school
		UUID fresh = this.personas.newSchool("sch8-fresh");
		subscribe(fresh);
		Persona admin = this.personas.schoolAdmin(fresh, "sch8-fresh-admin");
		assertThat(failure(HttpMethod.GET, "/api/v1/schools/" + fresh + "/grading/schemes", admin, null, 403)).isEqualTo("grading.feature_disabled");
	}

}
