package com.nemaz.school.curriculum;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A school's own curriculum choices (M16b): the education system it follows, adopting versions over time (only versions available
 * to the school, never overlapping), and mapping its grades and subjects to the levels and subjects of the versions it follows.
 * Adoption and mapping are for {@code school.curriculum.manage}; the feature must be on.
 */
@IntegrationTest
class CurriculumAdoptionApiTest extends CurriculumApiSupport {

	private static String api(UUID school) {
		return "/api/v1/schools/" + school + "/curriculum";
	}

	private record Setup(UUID school, Persona admin, Persona teacher, Mini curriculum) {
	}

	private Setup setup(String label) {
		UUID school = curriculumSchool(label);
		return new Setup(school, this.personas.schoolAdmin(school, label + "-admin"),
				this.personas.personaFor(label + "-teacher", this.personas.newTeacher(school, label + "-teacher")), inForce(countryOf(school)));
	}

	@Test
	void aSchoolAdoptsAnAvailableActiveVersionAndSeesItsHistory() throws Exception {
		Setup s = setup("ad-basic");
		assertThat(get(api(s.school) + "/adoptions", s.teacher).body().size()).isZero();
		Call adopted = post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", s.curriculum.version(), "adoptedFrom", LocalDate.now().minusDays(30).toString()));
		assertThat(adopted.status()).as(adopted.body().toString()).isEqualTo(201);
		assertThat(adopted.body().get("current").asBoolean()).isTrue();
		assertThat(adopted.body().get("version").get("id").asString()).isEqualTo(s.curriculum.version().toString());
		assertThat(adopted.body().get("version").get("effectiveToday").asBoolean()).isTrue();
		assertThat(get(api(s.school) + "/adoptions", s.teacher).body().size()).isEqualTo(1);

		// not twice for the same time
		assertThat(post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", s.curriculum.version())).code()).isEqualTo("curriculum.adoption_overlaps");
		// ending keeps the row as history; the end cannot be before the start; it ends once
		assertThat(post(api(s.school) + "/adoptions/" + adopted.id() + "/end", s.admin, Map.of("adoptedTo", LocalDate.now().minusDays(400).toString())).code())
			.isEqualTo("curriculum.dates_invalid");
		Call ended = post(api(s.school) + "/adoptions/" + adopted.id() + "/end", s.admin, null);
		assertThat(ended.status()).isEqualTo(200);
		assertThat(ended.body().get("adoptedTo").asString()).isNotBlank();
		assertThat(post(api(s.school) + "/adoptions/" + adopted.id() + "/end", s.admin, null).code()).isEqualTo("curriculum.adoption_ended");
		assertThat(post(api(s.school) + "/adoptions/" + UUID.randomUUID() + "/end", s.admin, null).code()).isEqualTo("curriculum.adoption_not_found");
		// after it ended the same version can be adopted again from tomorrow
		assertThat(post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", s.curriculum.version(), "adoptedFrom", LocalDate.now().plusDays(2).toString()))
			.status()).isEqualTo(201);
	}

	@Test
	void onlyVersionsAvailableToTheSchoolCanBeAdopted() throws Exception {
		Setup s = setup("ad-avail");
		String otherCountry = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, countryOf(s.school));
		Mini foreign = inForce(otherCountry);
		Mini draft = mini(countryOf(s.school), "DRAFT", LocalDate.now().minusYears(1), null);
		Mini retired = mini(countryOf(s.school), "RETIRED", LocalDate.now().minusYears(2), LocalDate.now().minusYears(1));
		Mini international = inForce(null);
		for (Mini unavailable : new Mini[] { foreign, draft, retired }) {
			Call refused = post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", unavailable.version()));
			assertThat(refused.status()).isEqualTo(404);
			assertThat(refused.code()).isEqualTo("curriculum.version_not_found");
		}
		assertThat(post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", international.version())).status()).as("an international system").isEqualTo(201);
		assertThat(post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", UUID.randomUUID())).status()).isEqualTo(404);
	}

	@Test
	void onlyAdministratorsWithTheFeatureOnChangeAnythingAndOtherSchoolsSeeNothing() throws Exception {
		Setup s = setup("ad-who");
		Persona otherAdmin = this.personas.schoolAdmin(curriculumSchool("ad-who-other"), "ad-who-other-admin");
		Map<String, Object> adopt = Map.of("versionId", s.curriculum.version());
		assertThat(post(api(s.school) + "/adoptions", s.teacher, adopt).status()).isEqualTo(403);
		assertThat(post(api(s.school) + "/adoptions", otherAdmin, adopt).status()).isEqualTo(404);
		assertThat(get(api(s.school) + "/adoptions", otherAdmin).status()).isEqualTo(404);
		assertThat(call(HttpMethod.PUT, api(s.school) + "/education-system", s.teacher, Map.of()).status()).isEqualTo(403);
		setFeature(s.school, false);
		Call off = post(api(s.school) + "/adoptions", s.admin, adopt);
		assertThat(off.status()).isEqualTo(403);
		assertThat(off.code()).isEqualTo("curriculum.feature_disabled");
		assertThat(get(api(s.school) + "/mappings", s.teacher).code()).isEqualTo("curriculum.feature_disabled");
	}

	@Test
	void aSchoolChoosesItsEducationSystemFromThoseItMayUse() throws Exception {
		Setup s = setup("ad-system");
		UUID own = system(countryOf(s.school));
		UUID international = system(null);
		String otherCountry = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, countryOf(s.school));
		UUID foreign = system(otherCountry);
		// the list is ordered by name and capped at 200, and every test names its systems alike in one shared database: ours sort first
		this.jdbc.update("update education_systems set name = '0 ' || name where id in (?, ?, ?)", own, international, foreign);
		JsonNode choices = get(api(s.school) + "/education-systems", s.teacher).body();
		assertThat(choices.toString()).contains(own.toString(), international.toString()).doesNotContain(foreign.toString());

		Call set = call(HttpMethod.PUT, api(s.school) + "/education-system", s.admin, Map.of("educationSystemId", own));
		assertThat(set.status()).isEqualTo(200);
		assertThat(this.jdbc.queryForObject("select education_system_id from schools where id = ?", UUID.class, s.school)).isEqualTo(own);
		boolean selected = false;
		for (JsonNode c : set.body()) {
			selected |= c.get("id").asString().equals(own.toString()) && c.get("selected").asBoolean();
		}
		assertThat(selected).isTrue();
		assertThat(call(HttpMethod.PUT, api(s.school) + "/education-system", s.admin, Map.of("educationSystemId", foreign)).code())
			.isEqualTo("curriculum.system_not_found");
		assertThat(call(HttpMethod.PUT, api(s.school) + "/education-system", s.admin, Map.of()).status()).isEqualTo(200);
		assertThat(this.jdbc.queryForObject("select education_system_id from schools where id = ?", UUID.class, s.school)).isNull();
	}

	@Test
	void gradesAndSubjectsMapOnlyToAVersionTheSchoolFollowsToday() throws Exception {
		Setup s = setup("ad-map");
		UUID grade = gradeLevel(s.school, "Grade 1", 1);
		UUID subject = schoolSubject(s.school, "Maths");
		String gradeUrl = api(s.school) + "/mappings/grade-levels/" + grade;
		String subjectUrl = api(s.school) + "/mappings/subjects/" + subject;

		// not adopted yet
		assertThat(call(HttpMethod.PUT, gradeUrl, s.admin, Map.of("academicLevelId", s.curriculum.level())).code()).isEqualTo("curriculum.version_not_adopted");
		assertThat(call(HttpMethod.PUT, subjectUrl, s.admin, Map.of("curriculumSubjectId", s.curriculum.subject())).code()).isEqualTo("curriculum.version_not_adopted");
		UUID adoption = UUID.fromString(post(api(s.school) + "/adoptions", s.admin, Map.of("versionId", s.curriculum.version(), "adoptedFrom", LocalDate.now().minusDays(30).toString())).id());

		assertThat(call(HttpMethod.PUT, gradeUrl, s.admin, Map.of("academicLevelId", s.curriculum.level())).status()).isEqualTo(204);
		assertThat(call(HttpMethod.PUT, subjectUrl, s.admin, Map.of("curriculumSubjectId", s.curriculum.subject())).status()).isEqualTo(204);
		assertThat(this.jdbc.queryForObject("select academic_level_id from grade_levels where id = ?", UUID.class, grade)).isEqualTo(s.curriculum.level());
		JsonNode mappings = get(api(s.school) + "/mappings", s.teacher).body();
		JsonNode mappedSubject = null;
		for (JsonNode m : mappings.get("subjects")) {
			if (m.get("id").asString().equals(subject.toString())) {
				mappedSubject = m;
			}
		}
		assertThat(mappedSubject).isNotNull();
		assertThat(mappedSubject.get("curriculumSubjectId").asString()).isEqualTo(s.curriculum.subject().toString());
		assertThat(mappedSubject.get("curriculumSubjectName").get("en").asString()).isNotBlank();

		// another version's level, another school's grade and an unknown id
		Mini other = inForce(countryOf(s.school));
		assertThat(call(HttpMethod.PUT, gradeUrl, s.admin, Map.of("academicLevelId", other.level())).code()).isEqualTo("curriculum.version_not_adopted");
		UUID foreignGrade = gradeLevel(curriculumSchool("ad-map-other"), "Other", 1);
		assertThat(call(HttpMethod.PUT, api(s.school) + "/mappings/grade-levels/" + foreignGrade, s.admin, Map.of()).code()).isEqualTo("curriculum.mapping_target_not_found");
		assertThat(call(HttpMethod.PUT, api(s.school) + "/mappings/subjects/" + UUID.randomUUID(), s.admin, Map.of()).status()).isEqualTo(404);
		assertThat(call(HttpMethod.PUT, gradeUrl, s.teacher, Map.of()).status()).isEqualTo(403);

		// the mapping outlives the adoption, can be removed, and a new one needs a current adoption again
		assertThat(post(api(s.school) + "/adoptions/" + adoption + "/end", s.admin, Map.of("adoptedTo", LocalDate.now().minusDays(3).toString())).status()).isEqualTo(200);
		assertThat(get(api(s.school) + "/adoptions", s.teacher).body().get(0).get("current").asBoolean()).isFalse();
		assertThat(this.jdbc.queryForObject("select academic_level_id from grade_levels where id = ?", UUID.class, grade)).isEqualTo(s.curriculum.level());
		assertThat(call(HttpMethod.PUT, gradeUrl, s.admin, Map.of("academicLevelId", s.curriculum.level())).code()).isEqualTo("curriculum.version_not_adopted");
		assertThat(call(HttpMethod.PUT, gradeUrl, s.admin, Map.of()).status()).isEqualTo(204);
		assertThat(this.jdbc.queryForObject("select academic_level_id from grade_levels where id = ?", UUID.class, grade)).isNull();
	}

}
