package com.nemaz.school.grading;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Period results and the rank (D25, D26): competition ranking, who sees a rank (none, staff, the child's own), that no endpoint lists
 * students by rank for families, that nothing unpublished counts, the rank rules (all subjects, grade level) and the year-end decision.
 * Every test sets the school's visibility itself: the country default must not decide a test.
 */
@IntegrationTest
class RankingTest extends MarklistTestSupport {

	private record Class4(G g, UUID a3, UUID a4, UUID maths) {
	}

	/** Class 1A with four students (Abel 70, Bethlehem 90, Chaltu 80, Dagim 80 in Maths, published): ranks 4, 1, 2, 2. */
	private Class4 fourStudents(String label, String visibility) throws Exception {
		G g = g(label);
		setting(g.schoolId(), "grading.rank.visibility", visibility);
		UUID a3 = newStudentIn(g, g.class1A(), "Chaltu");
		UUID a4 = newStudentIn(g, g.class1A(), "Dagim");
		Map<UUID, Integer> marks = new LinkedHashMap<>();
		marks.put(g.a1(), 70);
		marks.put(g.a2(), 90);
		marks.put(a3, 80);
		marks.put(a4, 80);
		publishedMaths(g, g.lead(), marks);
		return new Class4(g, a3, a4, g.maths());
	}

	private static Integer rank(JsonNode result) {
		return (result.get("classRank") == null || result.get("classRank").isNull()) ? null : result.get("classRank").asInt();
	}

	private static Integer size(JsonNode result) {
		return (result.get("classSize") == null || result.get("classSize").isNull()) ? null : result.get("classSize").asInt();
	}

	private JsonNode family(G g, Persona who, UUID child) throws Exception {
		return get(g.grading() + "/period-results" + ((child != null) ? "?studentId=" + child : ""), who);
	}

	private void publishResults(G g, Persona by) throws Exception {
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/publish", by, map("academicPeriodId", g.period1()), 200);
	}

	@Test
	void ranksAreCompetitionRanksAndTheStaffListIsInNameOrderNeverRankOrder() throws Exception {
		Class4 c = fourStudents("rk-staff", "STAFF");
		G g = c.g();
		JsonNode sheet = computeResults(g, g.class1A(), g.period1(), g.lead());
		assertThat(sheet.get("rankVisibility").asString()).isEqualTo("STAFF");
		List<String> names = new ArrayList<>();
		List<Integer> ranks = new ArrayList<>();
		for (JsonNode r : sheet.get("results")) {
			names.add(r.get("displayName").asString());
			ranks.add(rank(r));
			assertThat(size(r)).isEqualTo(4);
		}
		// 1, 2, 2, 4 -- by name, so the ranks are not in order
		assertThat(names).containsExactly("Abel", "Bethlehem", "Chaltu", "Dagim");
		assertThat(ranks).containsExactly(4, 1, 2, 2);
		JsonNode abel = resultOfStudent(sheet, g.a1());
		assertThat(dec(abel.get("averageScore"))).isEqualByComparingTo("70");
		assertThat(dec(abel.get("totalScore"))).isEqualByComparingTo("70");
		assertThat(abel.get("subjectsCounted").asInt()).isEqualTo(1);
		assertThat(abel.get("gradeLabel").asString()).isNotBlank();
		// the same for every kind of staff who read the whole class, and the grading reader who reads every class
		for (Persona staff : List.of(g.lead(), g.co(), g.admin())) {
			assertThat(rank(resultOfStudent(periodResults(g, g.class1A(), g.period1(), staff), g.a2()))).isEqualTo(1);
		}
		// a subject teacher, an assistant, a student, a guardian: no list of the class, no ranks
		for (Persona denied : List.of(g.mathsTeacher(), g.englishTeacher(), g.assistant(), g.studentA1(), g.studentA2())) {
			assertThat(statusOf(HttpMethod.GET, g.cls(g.class1A()) + "/period-results?academicPeriodId=" + g.period1(), denied, null)).as(denied.userId().toString()).isEqualTo(403);
		}
		for (Persona denied : List.of(g.gA1(), g.outsider(), g.otherAdmin(), g.teacherB(), g.studentB1())) {
			assertThat(statusOf(HttpMethod.GET, g.cls(g.class1A()) + "/period-results?academicPeriodId=" + g.period1(), denied, null)).isIn(403, 404);
		}
		// the computation is idempotent: a second run gives the same ranks, one row per student
		JsonNode again = computeResults(g, g.class1A(), g.period1(), g.lead());
		assertThat(rank(resultOfStudent(again, g.a1()))).isEqualTo(4);
		assertThat(this.jdbc.queryForObject("select count(*) from period_results where class_id = ?", Integer.class, g.class1A())).isEqualTo(4);
		// under STAFF a family sees no rank at all, even in a published result
		publishResults(g, g.lead());
		JsonNode own = family(g, g.studentA1(), null);
		assertThat(own).hasSize(1);
		assertThat(rank(own.get(0))).isNull();
		assertThat(size(own.get(0))).isNull();
		assertThat(dec(own.get(0).get("averageScore"))).isEqualByComparingTo("70");
		assertThat(rank(family(g, g.gA1(), g.a1()).get(0))).isNull();
	}

	@Test
	void underOwnAStudentAndTheirGuardiansSeeOnlyTheirOwnRankAndTheSizeNeverAList() throws Exception {
		Class4 c = fourStudents("rk-own", "OWN");
		G g = c.g();
		computeResults(g, g.class1A(), g.period1(), g.lead());
		// nothing before the results are published
		assertThat(family(g, g.studentA1(), null)).isEmpty();
		assertThat(family(g, g.gA1(), g.a1())).isEmpty();
		publishResults(g, g.lead());
		JsonNode abel = family(g, g.studentA1(), null);
		assertThat(abel).hasSize(1);
		assertThat(rank(abel.get(0))).isEqualTo(4);
		assertThat(size(abel.get(0))).isEqualTo(4);
		assertThat(abel.get(0).get("className").asString()).isEqualTo("1A");
		assertThat(rank(family(g, g.gA1(), g.a1()).get(0))).isEqualTo(4);
		assertThat(rank(family(g, g.gA1Second(), g.a1()).get(0))).isEqualTo(4);
		assertThat(rank(family(g, g.studentA2(), null).get(0))).isEqualTo(1);
		assertThat(rank(family(g, g.gA2(), g.a2()).get(0))).isEqualTo(1);
		// the answer holds nothing about the classmates: no id, name, average of the class, list or rank order
		String json = abel.toString();
		for (UUID other : List.of(g.a2(), c.a3(), c.a4(), g.b1())) {
			assertThat(json).doesNotContain(other.toString());
		}
		assertThat(json).doesNotContain("Bethlehem").doesNotContain("Chaltu").doesNotContain("Dagim").doesNotContain("classAverage");
		assertThat(abel.get(0).propertyNames()).doesNotContain("studentId", "results", "students");
		// the child of another family, a guardian of the wrong child, a restricted or ended link, strangers: nothing
		assertThat(failure(HttpMethod.GET, g.grading() + "/period-results?studentId=" + g.a1(), g.studentA2(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, g.grading() + "/period-results?studentId=" + g.a1(), g.gA2(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, g.grading() + "/period-results?studentId=" + g.a2(), g.gA1(), null, 404)).isEqualTo("grading.student_not_found");
		for (Persona p : List.of(g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.outsider(), g.otherAdmin(), g.admin(), g.lead(), g.mathsTeacher())) {
			assertThat(failure(HttpMethod.GET, g.grading() + "/period-results?studentId=" + g.a1(), p, null, 404)).as(p.userId().toString()).isEqualTo("grading.student_not_found");
		}
		assertThat(failure(HttpMethod.GET, g.grading() + "/period-results", g.gA1(), null, 400)).isEqualTo("grading.student_required");
		// the other results endpoints of families show no rank either
		assertThat(get(g.grading() + "/period-grades", g.studentA1()).toString()).doesNotContain("rank").doesNotContain("Rank");
		assertThat(get(g.grading() + "/results", g.studentA1()).toString()).doesNotContain("rank").doesNotContain("Rank");
		// a link that turns restricted stops working on the next call
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", g.gA1().userId());
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/period-results?studentId=" + g.a1(), g.gA1(), null)).isEqualTo(404);
		// nobody was told about ranks: no notification of the school mentions one
		settle(g.schoolId());
		Integer mentions = this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and (lower(title) like '%rank%' or lower(body) like '%rank%')", Integer.class,
				g.schoolId());
		assertThat(mentions).isZero();
	}

	@Test
	void underNoneNothingIsRankedAndAStoredRankStaysHiddenWhenTheSettingIsTightened() throws Exception {
		Class4 c = fourStudents("rk-none", "NONE");
		G g = c.g();
		JsonNode sheet = computeResults(g, g.class1A(), g.period1(), g.lead());
		for (JsonNode r : sheet.get("results")) {
			assertThat(rank(r)).isNull();
			assertThat(size(r)).isNull();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from period_results where class_id = ? and class_rank is not null", Integer.class, g.class1A())).isZero();
		publishResults(g, g.lead());
		assertThat(rank(family(g, g.studentA1(), null).get(0))).isNull();
		// OWN: ranks appear after a recomputation (published results are recomputed by the lead; a rank change is not an amendment)
		setting(g.schoolId(), "grading.rank.visibility", "OWN");
		this.jdbc.update("update period_results set status = 'DRAFT', published_at = null where class_id = ?", g.class1A());
		computeResults(g, g.class1A(), g.period1(), g.lead());
		publishResults(g, g.lead());
		assertThat(rank(family(g, g.studentA1(), null).get(0))).isEqualTo(4);
		// tightened to NONE again: the stored ranks are still in the table but nobody gets them
		setting(g.schoolId(), "grading.rank.visibility", "NONE");
		assertThat(this.jdbc.queryForObject("select count(*) from period_results where class_id = ? and class_rank is not null", Integer.class, g.class1A())).isEqualTo(4);
		assertThat(rank(family(g, g.studentA1(), null).get(0))).isNull();
		assertThat(rank(family(g, g.gA1(), g.a1()).get(0))).isNull();
		for (JsonNode r : periodResults(g, g.class1A(), g.period1(), g.admin()).get("results")) {
			assertThat(rank(r)).isNull();
		}
		// the CSV of the sheet has no rank column then
		String csv = perform(HttpMethod.GET, g.cls(g.class1A()) + "/period-results/report.csv?academicPeriodId=" + g.period1(), g.lead(), null).andReturn().getResponse()
			.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(csv).doesNotContain("Rank");
		setting(g.schoolId(), "grading.rank.visibility", "STAFF");
		csv = perform(HttpMethod.GET, g.cls(g.class1A()) + "/period-results/report.csv?academicPeriodId=" + g.period1(), g.lead(), null).andReturn().getResponse()
			.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(csv).contains("Rank").contains("Abel");
		assertThat(statusOf(HttpMethod.GET, g.cls(g.class1A()) + "/period-results/report.csv?academicPeriodId=" + g.period1(), g.mathsTeacher(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, g.cls(g.class1A()) + "/period-results/report.csv?academicPeriodId=" + g.period1(), g.studentA1(), null)).isEqualTo(403);
	}

	@Test
	void theCountryDefaultIsDataAndTheSchoolsOwnChoiceWins() throws Exception {
		G g = g("rk-default");
		// the seeded Ethiopian default is OWN (a country row); a school that says NONE is not overruled
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, g.schoolId());
		Integer rows = this.jdbc.queryForObject("select count(*) from settings where key = 'grading.rank.visibility' and scope_type = 'COUNTRY' and country_code = ?", Integer.class, country);
		String effective = this.settings.getString("grading.rank.visibility", com.nemaz.school.tenancy.SettingScope.school(g.schoolId())).orElse("?");
		assertThat(effective).isEqualTo((rows == 1) ? "OWN" : "NONE");
		setting(g.schoolId(), "grading.rank.visibility", "NONE");
		assertThat(this.settings.getString("grading.rank.visibility", com.nemaz.school.tenancy.SettingScope.school(g.schoolId())).orElse("?")).isEqualTo("NONE");
		// the platform default of the definition itself is the most restrictive
		assertThat(this.jdbc.queryForObject("select default_value::text from setting_definitions where key = 'grading.rank.visibility'", String.class)).isEqualTo("\"NONE\"");
		assertThat(this.jdbc.queryForObject("select default_value::text from setting_definitions where key = 'grading.rank.grade_enabled'", String.class)).isEqualTo("false");
		assertThat(this.jdbc.queryForObject("select default_value::text from setting_definitions where key = 'grading.rank.requires_all_subjects'", String.class)).isEqualTo("true");
	}

	@Test
	void aStudentWithAMissingSubjectIsRankedOnlyWhenTheSchoolSaysSoAndOnlyPublishedGradesCount() throws Exception {
		Class4 c = fourStudents("rk-subjects", "OWN");
		G g = c.g();
		// English has a marklist that is only submitted (its lines are FINAL, not published): it is a subject of the class and period ...
		UUID plan = activePlan(g, g.class1A(), g.english(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		UUID english = linked(g, g.class1A(), g.english(), g.period1(), componentOf(plan(g, g.class1A(), plan, g.lead()), 0), "English exam", 100, g.lead());
		enter(g, g.class1A(), english, g.lead(), mark(g.a1(), 100), mark(g.a2(), 10), mark(c.a3(), 10), mark(c.a4(), 10));
		UUID marklist = openMarklist(g, g.class1A(), g.english(), g.period1(), g.lead());
		step(g, g.class1A(), marklist, "submit", g.lead(), 200);
		// ... so with the default (all subjects needed) nobody is ranked, and the unpublished marks are in no total
		JsonNode sheet = computeResults(g, g.class1A(), g.period1(), g.lead());
		for (JsonNode r : sheet.get("results")) {
			assertThat(rank(r)).isNull();
			assertThat(r.get("subjectsCounted").asInt()).isEqualTo(1);
		}
		assertThat(dec(resultOfStudent(sheet, g.a1()).get("averageScore"))).isEqualByComparingTo("70");
		// the school may rank by the subjects that are finished
		setting(g.schoolId(), "grading.rank.requires_all_subjects", false);
		sheet = computeResults(g, g.class1A(), g.period1(), g.lead());
		assertThat(rank(resultOfStudent(sheet, g.a2()))).isEqualTo(1);
		assertThat(rank(resultOfStudent(sheet, g.a1()))).isEqualTo(4);
		// once English is published too, the average of both subjects decides: Abel (70 + 100) / 2 = 85 comes first
		step(g, g.class1A(), marklist, "publish", g.lead(), 200);
		setting(g.schoolId(), "grading.rank.requires_all_subjects", true);
		sheet = computeResults(g, g.class1A(), g.period1(), g.lead());
		assertThat(rank(resultOfStudent(sheet, g.a1()))).isEqualTo(1);
		assertThat(dec(resultOfStudent(sheet, g.a1()).get("totalScore"))).isEqualByComparingTo("170");
		assertThat(dec(resultOfStudent(sheet, g.a1()).get("averageScore"))).isEqualByComparingTo("85");
		assertThat(resultOfStudent(sheet, g.a1()).get("subjectsCounted").asInt()).isEqualTo(2);
		// Bethlehem (90 + 10) / 2 = 50, Chaltu and Dagim (80 + 10) / 2 = 45 share the ranks: 1, 2, 3, 3
		assertThat(rank(resultOfStudent(sheet, g.a2()))).isEqualTo(2);
		assertThat(rank(resultOfStudent(sheet, c.a3()))).isEqualTo(3);
		assertThat(rank(resultOfStudent(sheet, c.a4()))).isEqualTo(3);
	}

	@Test
	void theGradeLevelRankFollowsTheSameVisibilityAndIsOffByDefault() throws Exception {
		Class4 c = fourStudents("rk-grade", "OWN");
		G g = c.g();
		UUID level = UUID.randomUUID();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, 'Grade 1', 1)", level, g.schoolId());
		this.jdbc.update("update classes set grade_level_id = ? where id in (?, ?)", level, g.class1A(), g.class1B());
		// 1B: one student with 95 in Maths
		published(g, g.class1B(), g.maths(), g.period1(), g.teacherB(), Map.of(g.b1(), 95));
		computeResults(g, g.class1B(), g.period1(), g.teacherB());
		JsonNode off = computeResults(g, g.class1A(), g.period1(), g.lead());
		assertThat(resultOfStudent(off, g.a2()).get("gradeRank")).isNull();
		setting(g.schoolId(), "grading.rank.grade_enabled", true);
		JsonNode on = computeResults(g, g.class1A(), g.period1(), g.lead());
		// the grade: Dawit 95, Bethlehem 90, Chaltu and Dagim 80, Abel 70 -> 1, 2, 3, 3, 5
		assertThat(resultOfStudent(on, g.a2()).get("gradeRank").asInt()).isEqualTo(2);
		assertThat(resultOfStudent(on, g.a2()).get("gradeSize").asInt()).isEqualTo(5);
		assertThat(resultOfStudent(on, c.a3()).get("gradeRank").asInt()).isEqualTo(3);
		assertThat(resultOfStudent(on, g.a1()).get("gradeRank").asInt()).isEqualTo(5);
		// Dawit, in the other class, also moved to the first place of the grade
		assertThat(resultOfStudent(periodResults(g, g.class1B(), g.period1(), g.teacherB()), g.b1()).get("gradeRank").asInt()).isEqualTo(1);
		publishResults(g, g.lead());
		JsonNode own = family(g, g.studentA2(), null).get(0);
		assertThat(own.get("gradeRank").asInt()).isEqualTo(2);
		assertThat(own.get("gradeSize").asInt()).isEqualTo(5);
		// under STAFF a family gets no grade rank either; under NONE a recomputation clears it
		setting(g.schoolId(), "grading.rank.visibility", "STAFF");
		assertThat(family(g, g.studentA2(), null).get(0).get("gradeRank")).isNull();
		setting(g.schoolId(), "grading.rank.visibility", "NONE");
		this.jdbc.update("update period_results set status = 'DRAFT', published_at = null where class_id = ?", g.class1A());
		JsonNode none = computeResults(g, g.class1A(), g.period1(), g.lead());
		assertThat(resultOfStudent(none, g.a2()).get("gradeRank")).isNull();
		assertThat(this.jdbc.queryForObject("select count(*) from period_results where class_id = ? and grade_rank is not null", Integer.class, g.class1A())).isZero();
	}

	@Test
	void publicationAndTheHomeroomsWords() throws Exception {
		Class4 c = fourStudents("rk-publish", "OWN");
		G g = c.g();
		JsonNode sheet = computeResults(g, g.class1A(), g.period1(), g.lead());
		UUID abel = id(resultOfStudent(sheet, g.a1()));
		assertThat(sheet.get("yearEnd").asBoolean()).isFalse();
		// conduct and the comment (plain text); a promotion decision only in the last period of the year
		JsonNode updated = call(HttpMethod.PUT, g.cls(g.class1A()) + "/period-results/" + abel, g.lead(), map("conductLabel", "Good", "homeroomComment", "Works hard"), 200);
		assertThat(updated.get("conductLabel").asString()).isEqualTo("Good");
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/period-results/" + abel, g.lead(), map("promotionDecision", "PROMOTED"), 400)).isEqualTo("grading.promotion_not_year_end");
		assertThat(statusOf(HttpMethod.PUT, g.cls(g.class1A()) + "/period-results/" + abel, g.mathsTeacher(), map("conductLabel", "Bad"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.PUT, g.cls(g.class1A()) + "/period-results/" + abel, g.studentA1(), map("conductLabel", "Bad"))).isEqualTo(403);
		JsonNode last = computeResults(g, g.class1A(), g.period2(), g.lead());
		assertThat(last.get("yearEnd").asBoolean()).isTrue();
		UUID abelLast = id(resultOfStudent(last, g.a1()));
		assertThat(call(HttpMethod.PUT, g.cls(g.class1A()) + "/period-results/" + abelLast, g.lead(), map("promotionDecision", "PROMOTED"), 200).get("promotionDecision").asString())
			.isEqualTo("PROMOTED");
		// publication needs a result with an average; a period with none is nothing to publish
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/publish", g.lead(), map("academicPeriodId", g.period2()), 409)).isEqualTo("grading.nothing_to_publish");
		assertThat(statusOf(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/publish", g.mathsTeacher(), map("academicPeriodId", g.period1()))).isEqualTo(403);
		publishResults(g, g.lead());
		JsonNode own = family(g, g.studentA1(), null).get(0);
		assertThat(own.get("conductLabel").asString()).isEqualTo("Good");
		assertThat(own.get("homeroomComment").asString()).isEqualTo("Works hard");
		// published: no edit, no recomputation, no marklist movement; a manager takes the results back
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/period-results/" + abel, g.lead(), map("conductLabel", "Fair"), 409)).isEqualTo("grading.period_results_published");
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/compute", g.lead(), map("academicPeriodId", g.period1()), 409)).isEqualTo("grading.period_results_published");
		UUID marklist = UUID.fromString(get(marklists(g, g.class1A()), g.lead()).get(0).get("id").asString());
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + marklist + "/unpublish", g.admin(), map("reasonCode", "OTHER"), 409)).isEqualTo("grading.period_results_published");
		assertThat(statusOf(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/unpublish", g.lead(), map("academicPeriodId", g.period1(), "reasonCode", "OTHER"))).isEqualTo(403);
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/unpublish", g.admin(), map("academicPeriodId", g.period1(), "reasonCode", "CORRECTION"), 200);
		assertThat(family(g, g.studentA1(), null)).isEmpty();
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/unpublish", g.admin(), map("academicPeriodId", g.period1(), "reasonCode", "CORRECTION"), 409))
			.isEqualTo("grading.period_results_not_published");
	}

	@Test
	void anotherSchoolsAdministratorAndAStudentOfAnotherClassReachNothing() throws Exception {
		Class4 c = fourStudents("rk-other", "OWN");
		G g = c.g();
		computeResults(g, g.class1A(), g.period1(), g.lead());
		String url = "/api/v1/schools/" + g.schoolId() + "/classes/" + g.class1A() + "/period-results";
		assertThat(statusOf(HttpMethod.GET, url + "?academicPeriodId=" + g.period1(), g.otherAdmin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, url + "/compute", g.otherAdmin(), map("academicPeriodId", g.period1()))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, url + "/publish", g.otherAdmin(), map("academicPeriodId", g.period1()))).isEqualTo(404);
		// a period of another school is not this class's period
		UUID foreign = UUID.randomUUID();
		assertThat(failure(HttpMethod.GET, url + "?academicPeriodId=" + foreign, g.lead(), null, 400)).isEqualTo("grading.period_invalid");
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/period-results?studentId=" + g.b1(), g.studentA1(), null)).isEqualTo(404);
	}

}
