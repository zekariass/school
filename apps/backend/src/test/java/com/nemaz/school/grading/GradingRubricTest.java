package com.nemaz.school.grading;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Rubrics: who owns and shares them, how they score a result, and when they lock. */
@IntegrationTest
class GradingRubricTest extends GradingTestSupport {

	private static Map<String, Object> level(String label, int points) {
		return map("label", label, "points", points);
	}

	/** Two criteria: Content (weight 2: 0, 2, 4 points) and Language (weight 1: 0, 3). The most it gives is 4 * 2 + 3 = 11. */
	private static Map<String, Object> rubricBody(String title, String visibility) {
		return map("title", title, "visibility", visibility, "criteria", List.of(
				map("title", "Content", "weight", 2, "levels", List.of(level("Weak", 0), level("Fine", 2), level("Strong", 4))),
				map("title", "Language", "levels", List.of(level("Rough", 0), level("Clear", 3)))));
	}

	@Test
	void aTeacherWritesARubricAndSharesItWithTheSchool() throws Exception {
		G g = g("rb1");
		JsonNode mine = call(HttpMethod.POST, g.grading() + "/rubrics", g.mathsTeacher(), rubricBody("Essay", "PRIVATE"), 201);
		assertThat(mine.get("mine").asBoolean()).isTrue();
		assertThat(dec(mine.get("maxPoints"))).isEqualByComparingTo("11");
		assertThat(mine.get("criteria")).hasSize(2);
		assertThat(mine.get("criteria").get(0).get("levels")).hasSize(3);
		// private: nobody else reads it, not even by id, except a grading manager
		assertThat(get(g.grading() + "/rubrics", g.englishTeacher())).isEmpty();
		assertThat(failure(HttpMethod.GET, g.grading() + "/rubrics/" + id(mine), g.englishTeacher(), null, 404)).isEqualTo("grading.rubric_not_found");
		assertThat(get(g.grading() + "/rubrics", g.admin())).hasSize(1);
		// shared with the school: others read and use it, but only the owner changes it
		call(HttpMethod.PUT, g.grading() + "/rubrics/" + id(mine), g.mathsTeacher(), rubricBody("Essay", "SCHOOL"), 200);
		assertThat(get(g.grading() + "/rubrics", g.englishTeacher())).hasSize(1);
		assertThat(failure(HttpMethod.PUT, g.grading() + "/rubrics/" + id(mine), g.englishTeacher(), rubricBody("Mine now", "SCHOOL"), 403))
			.isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.DELETE, g.grading() + "/rubrics/" + id(mine), g.englishTeacher(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(get(g.grading() + "/rubrics?mine=true", g.englishTeacher())).isEmpty();
		// students, guardians and strangers do not write rubrics (nor see the school's)
		assertThat(failure(HttpMethod.POST, g.grading() + "/rubrics", g.studentA1(), rubricBody("S", "PRIVATE"), 403)).isEqualTo("grading.not_allowed");
		assertThat(statusOf(HttpMethod.POST, g.grading() + "/rubrics", g.gA1(), rubricBody("G", "PRIVATE"))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/rubrics", g.otherAdmin(), null)).isEqualTo(404);
		// a rubric needs criteria with two levels at least
		assertThat(statusOf(HttpMethod.POST, g.grading() + "/rubrics", g.mathsTeacher(), map("title", "Empty", "criteria", List.of()))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, g.grading() + "/rubrics", g.mathsTeacher(),
				map("title", "One level", "criteria", List.of(map("title", "C", "levels", List.of(level("Only", 1))))))).isEqualTo(400);
		call(HttpMethod.DELETE, g.grading() + "/rubrics/" + id(mine), g.mathsTeacher(), null, 204);
	}

	@Test
	void aRubricScoresAResultAndLocksOnceUsed() throws Exception {
		G g = g("rb2");
		JsonNode rubric = call(HttpMethod.POST, g.grading() + "/rubrics", g.lead(), rubricBody("Essay", "PRIVATE"), 201);
		UUID content = UUID.fromString(rubric.get("criteria").get(0).get("id").asString());
		UUID strong = UUID.fromString(rubric.get("criteria").get(0).get("levels").get(2).get("id").asString());
		UUID fine = UUID.fromString(rubric.get("criteria").get(0).get("levels").get(1).get("id").asString());
		UUID language = UUID.fromString(rubric.get("criteria").get(1).get("id").asString());
		UUID clear = UUID.fromString(rubric.get("criteria").get(1).get("levels").get(1).get("id").asString());
		// the maximum is the rubric's: a different one is refused, none is taken from it
		assertThat(failure(HttpMethod.POST, g.assessments(), g.lead(), map("assessmentType", "PROJECT", "title", "Essay", "subjectId", g.english(),
				"rubricId", id(rubric), "maxScore", 20), 400)).isEqualTo("grading.rubric_max_mismatch");
		JsonNode assessment = call(HttpMethod.POST, g.assessments(), g.lead(),
				map("assessmentType", "PROJECT", "title", "Essay", "subjectId", g.english(), "rubricId", id(rubric)), 201);
		assertThat(dec(assessment.get("maxScore"))).isEqualByComparingTo("11");
		UUID essay = id(assessment);
		// another teacher's private rubric cannot be named
		assertThat(failure(HttpMethod.POST, g.assessments(), g.englishTeacher(), map("assessmentType", "PROJECT", "title", "Essay 2", "subjectId", g.english(),
				"rubricId", id(rubric)), 400)).isEqualTo("grading.rubric_invalid");
		// it is in use now
		assertThat(failure(HttpMethod.PUT, g.grading() + "/rubrics/" + id(rubric), g.lead(), rubricBody("Essay", "SCHOOL"), 409)).isEqualTo("grading.rubric_in_use");
		assertThat(failure(HttpMethod.DELETE, g.grading() + "/rubrics/" + id(rubric), g.lead(), null, 409)).isEqualTo("grading.rubric_in_use");
		assertThat(get(g.grading() + "/rubrics/" + id(rubric), g.lead()).get("inUse").asBoolean()).isTrue();

		// level points times the criterion's weight, summed: Strong 4 * 2 + Clear 3 = 11, Fine 2 * 2 + Clear 3 = 7
		JsonNode out = enter(g, g.class1A(), essay, g.englishTeacher(),
				map("studentId", g.a1(), "rubricScores", List.of(map("criterionId", content, "levelId", strong, "comment", "Well argued"),
						map("criterionId", language, "levelId", clear))),
				map("studentId", g.a2(), "rubricScores", List.of(map("criterionId", content, "levelId", fine), map("criterionId", language, "levelId", clear))));
		assertThat(out.get("saved").asInt()).isEqualTo(2);
		JsonNode a1 = resultOf(g, g.class1A(), essay, g.a1(), g.lead());
		assertThat(dec(a1.get("score"))).isEqualByComparingTo("11");
		assertThat(a1.get("rubricScores")).hasSize(2);
		assertThat(a1.get("rubricScores").get(0).get("levelLabel").asString()).isEqualTo("Strong");
		assertThat(dec(resultOf(g, g.class1A(), essay, g.a2(), g.lead()).get("score"))).isEqualByComparingTo("7");

		// a mark with a rubric, a missing criterion, a level of another criterion, a criterion twice: all refused for that entry
		JsonNode bad = enter(g, g.class1A(), essay, g.lead(), markAt(g.a1(), 5, 0),
				map("studentId", g.a2(), "expectedVersion", 0, "rubricScores", List.of(map("criterionId", content, "levelId", strong))));
		assertThat(codes(bad.get("outcomes"))).containsExactly("grading.result_invalid", "grading.rubric_score_invalid");
		JsonNode wrongLevel = enter(g, g.class1A(), essay, g.lead(),
				map("studentId", g.a1(), "rubricScores", List.of(map("criterionId", content, "levelId", clear), map("criterionId", language, "levelId", clear))));
		assertThat(codes(wrongLevel.get("outcomes"))).containsExactly("grading.rubric_score_invalid");
		// the same levels again are no change; a change needs the version
		JsonNode same = enter(g, g.class1A(), essay, g.lead(), map("studentId", g.a2(), "rubricScores",
				List.of(map("criterionId", content, "levelId", fine), map("criterionId", language, "levelId", clear))));
		assertThat(same.get("unchanged").asInt()).isEqualTo(1);
		JsonNode better = enter(g, g.class1A(), essay, g.lead(), map("studentId", g.a2(), "expectedVersion", 0, "rubricScores",
				List.of(map("criterionId", content, "levelId", strong), map("criterionId", language, "levelId", clear))));
		assertThat(better.get("saved").asInt()).isEqualTo(1);
		assertThat(dec(resultOf(g, g.class1A(), essay, g.a2(), g.lead()).get("score"))).isEqualByComparingTo("11");
		// absent with levels is invalid
		assertThat(codes(enter(g, g.class1A(), essay, g.lead(), map("studentId", g.a2(), "absent", true, "expectedVersion", 1, "rubricScores",
				List.of(map("criterionId", content, "levelId", strong)))).get("outcomes")).get(0)).isEqualTo("grading.result_invalid");
		// what a family reads of it, once published: criterion titles, levels and points, and the teacher's comment
		publishAssessment(g, g.class1A(), essay, g.englishTeacher());
		JsonNode family = get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items").get(0);
		assertThat(family.get("rubricScores")).hasSize(2);
		assertThat(family.get("rubricScores").get(0).get("criterionTitle").asString()).isEqualTo("Content");
		assertThat(family.get("rubricScores").get(0).get("comment").asString()).isEqualTo("Well argued");
	}

	@Test
	void aRubricOfAnotherSchoolIsNotFound() throws Exception {
		G g = g("rb3");
		G other = g("rb3o");
		JsonNode theirs = call(HttpMethod.POST, other.grading() + "/rubrics", other.lead(), rubricBody("Theirs", "SCHOOL"), 201);
		assertThat(failure(HttpMethod.GET, g.grading() + "/rubrics/" + id(theirs), g.lead(), null, 404)).isEqualTo("grading.rubric_not_found");
		assertThat(failure(HttpMethod.POST, g.assessments(), g.lead(), map("assessmentType", "PROJECT", "title", "T", "subjectId", g.english(),
				"rubricId", id(theirs)), 400)).isEqualTo("grading.rubric_invalid");
		Persona stranger = g.outsider();
		assertThat(statusOf(HttpMethod.GET, other.grading() + "/rubrics/" + id(theirs), stranger, null)).isEqualTo(404);
	}

}
