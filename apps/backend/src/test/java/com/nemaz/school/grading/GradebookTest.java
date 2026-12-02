package com.nemaz.school.grading;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gradebook of a class: who grades which subject, assessments, the bulk write with optimistic versions, absent and excused
 * marks, feedback and the rules that lock an assessment.
 */
@IntegrationTest
class GradebookTest extends GradingTestSupport {

	/** A holder of {@code school.grading.read} (and school.read) over the school: reads every class, writes nothing. */
	private Persona reader(G g, String label) {
		String role = "TEST_GRADING_READER_" + Math.abs(label.hashCode());
		this.jdbc.update("""
				insert into roles (code, name_i18n, scope_level, is_system, description) values (?, '{"en": "Reader"}'::jsonb, 'SCHOOL', false, 'Test role')
				on conflict (code) do nothing""", role);
		for (String p : List.of("school.read", "school.grading.read")) {
			this.jdbc.update("insert into role_permissions (role_code, permission_code) values (?, ?) on conflict do nothing", role, p);
		}
		return this.personas.withRole(label, role, AccessScope.school(g.schoolId()));
	}

	// --- who grades what ------------------------------------------------------------------------------

	@Test
	void subjectTeachersGradeTheirOwnSubjectOnly() throws Exception {
		G g = g("gb1");
		UUID maths = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths test", 20, 50.0, g.mathsTeacher());
		// another subject, and an assessment of no subject, are not theirs
		assertThat(failure(HttpMethod.POST, g.assessments(), g.mathsTeacher(), map("assessmentType", "EXAM", "title", "E", "maxScore", 10,
				"subjectId", g.english()), 403)).isEqualTo("grading.subject_not_allowed");
		assertThat(failure(HttpMethod.POST, g.assessments(), g.mathsTeacher(), map("assessmentType", "EXAM", "title", "None", "maxScore", 10), 403))
			.isEqualTo("grading.subject_not_allowed");
		UUID english = assessment(g, g.class1A(), g.english(), g.period1(), "English test", 20, 50.0, g.englishTeacher());
		// the English teacher neither sees nor touches the Maths assessment: it is as if it did not exist
		assertThat(failure(HttpMethod.GET, g.assessments() + "/" + maths, g.englishTeacher(), null, 404)).isEqualTo("grading.assessment_not_found");
		assertThat(failure(HttpMethod.PUT, g.assessments() + "/" + maths + "/results", g.englishTeacher(), map("entries", List.of(mark(g.a1(), 5))), 404))
			.isEqualTo("grading.assessment_not_found");
		assertThat(failure(HttpMethod.GET, g.assessments() + "/" + maths + "/results", g.englishTeacher(), null, 404)).isEqualTo("grading.assessment_not_found");
		// their lists and grids hold their own subject only
		JsonNode list = get(g.assessments(), g.englishTeacher());
		assertThat(list.get("items")).hasSize(1);
		assertThat(list.get("items").get(0).get("id").asString()).isEqualTo(english.toString());
		JsonNode grid = get(g.cls(g.class1A()) + "/gradebook", g.englishTeacher());
		assertThat(grid.get("assessments")).hasSize(1);
		assertThat(failure(HttpMethod.GET, g.cls(g.class1A()) + "/gradebook?subjectId=" + g.maths(), g.englishTeacher(), null, 403))
			.isEqualTo("grading.subject_not_allowed");
		// the lead and the co-teacher grade every subject of the class and no-subject assessments
		JsonNode all = get(g.assessments(), g.lead());
		assertThat(all.get("items")).hasSize(2);
		call(HttpMethod.POST, g.assessments(), g.co(), map("assessmentType", "PARTICIPATION", "title", "Participation", "maxScore", 10), 201);
		enter(g, g.class1A(), maths, g.lead(), mark(g.a1(), 15));
		// the Maths teacher marks and publishes their own
		enter(g, g.class1A(), maths, g.mathsTeacher(), mark(g.a2(), 12));
		publishAssessment(g, g.class1A(), maths, g.mathsTeacher());
		assertThat(failure(HttpMethod.POST, g.assessments() + "/" + english + "/publish", g.mathsTeacher(), null, 404)).isEqualTo("grading.assessment_not_found");
	}

	@Test
	void everyoneElseIsRefusedAtTheRightDoor() throws Exception {
		G g = g("gb2");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths test", 20, null, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 12));
		String list = g.assessments();
		String results = g.assessments() + "/" + exam + "/results";
		// an assistant, a student and a teacher of another class: no marks at all
		assertThat(failure(HttpMethod.GET, list, g.assistant(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, results, g.assistant(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.PUT, results, g.assistant(), map("entries", List.of(mark(g.a1(), 20))), 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, g.cls(g.class1A()) + "/gradebook", g.assistant(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, results, g.studentA1(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, results, g.teacherB(), null, 404)).isEqualTo("class.not_found");
		// a guardian, a stranger and another school's administrator do not even see the school
		for (Persona p : List.of(g.gA1(), g.gRestricted(), g.outsider(), g.otherAdmin())) {
			assertThat(failure(HttpMethod.GET, results, p, null, 404)).isEqualTo("school.not_found");
			assertThat(statusOf(HttpMethod.POST, g.assessments(), p, map("assessmentType", "EXAM", "title", "T", "maxScore", 10))).isEqualTo(404);
		}
		// a class of this school asked for through another school's path is not found
		G other = g("gb2o");
		assertThat(failure(HttpMethod.GET, other.cls(g.class1A()) + "/assessments", other.admin(), null, 404)).isEqualTo("class.not_found");
		// the school administrator grades every class; a reader only reads
		call(HttpMethod.GET, results, g.admin(), null, 200);
		enter(g, g.class1A(), exam, g.admin(), mark(g.a2(), 8));
		Persona reader = reader(g, "gb2-reader");
		call(HttpMethod.GET, results, reader, null, 200);
		assertThat(failure(HttpMethod.PUT, results, reader, map("entries", List.of(mark(g.a2(), 9))), 403)).isEqualTo("grading.subject_not_allowed");
		assertThat(failure(HttpMethod.POST, g.assessments(), reader, map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", g.maths()), 403))
			.isEqualTo("grading.subject_not_allowed");
	}

	// --- creating -------------------------------------------------------------------------------------------

	@Test
	void anAssessmentChecksItsReferencesAndItsType() throws Exception {
		G g = g("gb3");
		String url = g.assessments();
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "QUIZ", "title", "T", "maxScore", 10), 400)).isEqualTo("grading.type_not_supported");
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "ASSIGNMENT", "title", "T", "maxScore", 10), 400)).isEqualTo("grading.type_not_supported");
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "T"), 400)).isEqualTo("grading.max_score_required");
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "\u200b", "maxScore", 5), 400)).isEqualTo("grading.text_required");
		assertThat(statusOf(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "  ", "maxScore", 5))).isEqualTo(400);
		// a subject the class does not have
		UUID foreignSubject = UUID.randomUUID();
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", foreignSubject), 400))
			.isEqualTo("grading.subject_invalid");
		this.jdbc.update("delete from class_subjects where class_id = ? and subject_id = ?", g.class1A(), g.science());
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", g.science()), 400))
			.isEqualTo("grading.subject_invalid");
		// a period of another year or school
		G other = g("gb3o");
		assertThat(failure(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", g.maths(),
				"academicPeriodId", other.period1()), 400)).isEqualTo("grading.period_invalid");
		// a good one, and the validation of numbers
		JsonNode ok = call(HttpMethod.POST, url, g.lead(), map("assessmentType", "PROJECT", "title", "  Poster​ project ", "maxScore", 25.5, "weight", 20,
				"subjectId", g.maths(), "academicPeriodId", g.period1(), "assessedOn", "2026-01-15"), 201);
		assertThat(ok.get("title").asString()).isEqualTo("Poster project");
		assertThat(ok.get("status").asString()).isEqualTo("DRAFT");
		assertThat(ok.get("counts").get("students").asInt()).isEqualTo(2);
		assertThat(statusOf(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "T", "maxScore", -1))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, url, g.lead(), map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "weight", 101))).isEqualTo(400);
	}

	@Test
	void creatingIsIdempotentWithTheKeyAndAnArchivedClassTakesNoMarks() throws Exception {
		G g = g("gb4");
		Object body = map("assessmentType", "EXAM", "title", "Once", "maxScore", 10, "subjectId", g.maths());
		for (int i = 0; i < 2; i++) {
			this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(g.assessments())
					.with(g.lead().bearer())
					.header("Idempotency-Key", "gb4-key")
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(this.json.writeValueAsString(body)))
				.andReturn();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from assessments where class_id = ? and title = 'Once'", Integer.class, g.class1A())).isEqualTo(1);
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Later", 10, null, g.lead());
		this.jdbc.update("update classes set status = 'ARCHIVED', archived_at = now() where id = ?", g.class1A());
		assertThat(failure(HttpMethod.PUT, g.assessments() + "/" + exam + "/results", g.lead(), map("entries", List.of(mark(g.a1(), 5))), 409))
			.isEqualTo("grading.class_archived");
		assertThat(failure(HttpMethod.POST, g.assessments(), g.lead(), map("assessmentType", "EXAM", "title", "T", "maxScore", 10, "subjectId", g.maths()), 409))
			.isEqualTo("grading.class_archived");
		// reading still works
		call(HttpMethod.GET, g.assessments() + "/" + exam + "/results", g.lead(), null, 200);
	}

	// --- the bulk write ---------------------------------------------------------------------------------------

	@Test
	void theBulkWriteAnswersEveryEntryOnItsOwn() throws Exception {
		G g = g("gb5");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Unit test", 40, 30.0, g.lead());
		JsonNode first = enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 34), mark(g.a2(), 20.5));
		assertThat(first.get("saved").asInt()).isEqualTo(2);
		assertThat(first.get("outcomes").get(0).get("outcome").asString()).isEqualTo("SAVED");
		assertThat(first.get("assessment").get("status").asString()).isEqualTo("GRADING");
		assertThat(first.get("assessment").get("counts").get("marked").asInt()).isEqualTo(2);
		JsonNode r1 = first.get("outcomes").get(0).get("result");
		assertThat(r1.get("version").asInt()).isEqualTo(0);
		assertThat(dec(r1.get("score"))).isEqualByComparingTo("34");
		assertThat(r1.get("status").asString()).isEqualTo("DRAFT");

		// the same again changes nothing (a retry is harmless)
		JsonNode again = enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 34));
		assertThat(again.get("unchanged").asInt()).isEqualTo(1);
		assertThat(again.get("outcomes").get(0).get("result").get("version").asInt()).isEqualTo(0);

		// a changed mark without the version it was read at is a conflict: nothing is overwritten
		JsonNode conflict = enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 10));
		assertThat(conflict.get("conflicts").asInt()).isEqualTo(1);
		JsonNode c = conflict.get("outcomes").get(0);
		assertThat(c.get("outcome").asString()).isEqualTo("CONFLICT");
		assertThat(dec(c.get("result").get("score"))).isEqualByComparingTo("34");
		assertThat(dec(resultOf(g, g.class1A(), exam, g.a1(), g.lead()).get("score"))).isEqualByComparingTo("34");
		// with a stale version too
		assertThat(enter(g, g.class1A(), exam, g.mathsTeacher(), markAt(g.a1(), 10, 5)).get("conflicts").asInt()).isEqualTo(1);
		// with the version it was read at the change is saved and the version moves on
		JsonNode saved = enter(g, g.class1A(), exam, g.mathsTeacher(), markAt(g.a1(), 10, 0));
		assertThat(saved.get("outcomes").get(0).get("result").get("version").asInt()).isEqualTo(1);
		assertThat(dec(resultOf(g, g.class1A(), exam, g.a1(), g.lead()).get("score"))).isEqualByComparingTo("10");

		// rejections are per entry; the good entries of the same call are saved
		JsonNode mixed = enter(g, g.class1A(), exam, g.lead(), mark(g.a2(), 41), mark(g.b1(), 10), map("studentId", g.a1(), "score", 5.123, "expectedVersion", 1),
				map("studentId", UUID.randomUUID(), "score", 1));
		assertThat(mixed.get("rejected").asInt()).isEqualTo(4);
		assertThat(codes(mixed.get("outcomes"))).containsExactly("grading.score_out_of_range", "grading.student_not_in_class", "grading.score_invalid", "grading.student_not_in_class");
		assertThat(dec(resultOf(g, g.class1A(), exam, g.a2(), g.lead()).get("score"))).isEqualByComparingTo("20.5");
		// a mark with both flags, or a flag with a mark, is invalid
		JsonNode bad = enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a1(), "absent", true, "excused", true, "expectedVersion", 1),
				map("studentId", g.a2(), "absent", true, "score", 3, "expectedVersion", 0));
		assertThat(codes(bad.get("outcomes"))).containsExactly("grading.result_invalid", "grading.result_invalid");
		// the same student twice in one call is refused as a whole
		assertThat(failure(HttpMethod.PUT, g.assessments() + "/" + exam + "/results", g.lead(), map("entries", List.of(mark(g.a1(), 1), mark(g.a1(), 2))), 400))
			.isEqualTo("grading.duplicate_entry");
		assertThat(statusOf(HttpMethod.PUT, g.assessments() + "/" + exam + "/results", g.lead(), map("entries", List.of()))).isEqualTo(400);
		// a negative mark never gets in
		assertThat(statusOf(HttpMethod.PUT, g.assessments() + "/" + exam + "/results", g.lead(), map("entries", List.of(mark(g.a1(), -1))))).isEqualTo(400);
	}

	@Test
	void absentExcusedClearedAndFeedbackBehave() throws Exception {
		G g = g("gb6");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Quiz", 10, 10.0, g.lead());
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a1(), "absent", true), map("studentId", g.a2(), "excused", true, "feedback", "Was ill"));
		JsonNode a1 = resultOf(g, g.class1A(), exam, g.a1(), g.lead());
		assertThat(a1.get("absent").asBoolean()).isTrue();
		assertThat(nothing(a1, "score")).isTrue();
		assertThat(nothing(a1, "gradeLabel")).isTrue();
		JsonNode counts = get(g.assessments() + "/" + exam, g.lead()).get("counts");
		assertThat(counts.get("absent").asInt()).isEqualTo(1);
		assertThat(counts.get("excused").asInt()).isEqualTo(1);
		assertThat(counts.get("marked").asInt()).isEqualTo(0);
		// back from absent to a mark; feedback left out stays, "" clears
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a2(), "score", 7, "expectedVersion", 0));
		assertThat(resultOf(g, g.class1A(), exam, g.a2(), g.lead()).get("feedback").asString()).isEqualTo("Was ill");
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a2(), "score", 7, "feedback", "", "expectedVersion", 1));
		assertThat(nothing(resultOf(g, g.class1A(), exam, g.a2(), g.lead()), "feedback")).isTrue();
		// clearing the mark empties the result but keeps the row
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a2(), "expectedVersion", 2));
		JsonNode cleared = resultOf(g, g.class1A(), exam, g.a2(), g.lead());
		assertThat(nothing(cleared, "score")).isTrue();
		assertThat(cleared.get("absent").asBoolean()).isFalse();
		// an empty entry for a student without a row writes nothing
		UUID other = assessment(g, g.class1A(), g.maths(), g.period1(), "Empty", 10, null, g.lead());
		JsonNode none = enter(g, g.class1A(), other, g.lead(), map("studentId", g.a1()));
		assertThat(none.get("unchanged").asInt()).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from assessment_results where assessment_id = ?", Integer.class, other)).isZero();
	}

	@Test
	void onlyActiveStudentsOfTheClassGetResults() throws Exception {
		G g = g("gb7");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Test", 10, null, g.lead());
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now(), left_reason = 'TRANSFERRED_CLASS' where student_id = ?", g.a2());
		JsonNode out = enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 5), mark(g.a2(), 5));
		assertThat(out.get("outcomes").get(1).get("code").asString()).isEqualTo("grading.student_not_in_class");
		JsonNode all = get(g.assessments() + "/" + exam + "/results", g.lead());
		assertThat(all.get("students")).hasSize(1);
		assertThat(all.get("students").get(0).get("studentId").asString()).isEqualTo(g.a1().toString());
		assertThat(all.get("students").get(0).get("displayName").asString()).isEqualTo("Abel");
		assertThat(all.get("canWrite").asBoolean()).isTrue();
		assertThat(get(g.assessments() + "/" + exam + "/results", reader(g, "gb7-reader")).get("canWrite").asBoolean()).isFalse();
	}

	// --- changing and deleting --------------------------------------------------------------------------------------

	@Test
	void anAssessmentChangesUntilItHasResultsAndIsDeletedOnlyWhenEmpty() throws Exception {
		G g = g("gb8");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Draft", 20, 10.0, g.lead());
		JsonNode renamed = call(HttpMethod.PATCH, g.assessments() + "/" + exam, g.lead(), map("title", "Renamed", "maxScore", 30, "weight", 40), 200);
		assertThat(renamed.get("title").asString()).isEqualTo("Renamed");
		assertThat(dec(renamed.get("maxScore"))).isEqualByComparingTo("30");
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 25));
		// title, weight, date and period still change; the maximum does not
		call(HttpMethod.PATCH, g.assessments() + "/" + exam, g.lead(), map("title", "Again", "weight", 15, "academicPeriodId", g.period2()), 200);
		assertThat(failure(HttpMethod.PATCH, g.assessments() + "/" + exam, g.lead(), map("maxScore", 10), 409)).isEqualTo("grading.assessment_has_results");
		assertThat(failure(HttpMethod.DELETE, g.assessments() + "/" + exam, g.lead(), null, 409)).isEqualTo("grading.assessment_has_results");
		// the mathematics teacher can change theirs, the English teacher cannot even see it
		assertThat(failure(HttpMethod.PATCH, g.assessments() + "/" + exam, g.englishTeacher(), map("title", "Hijack"), 404)).isEqualTo("grading.assessment_not_found");
		// an empty one is deleted; a row without a mark does not count as a result
		UUID empty = assessment(g, g.class1A(), g.maths(), g.period1(), "Empty", 20, null, g.lead());
		enter(g, g.class1A(), empty, g.lead(), map("studentId", g.a1()));
		call(HttpMethod.DELETE, g.assessments() + "/" + empty, g.lead(), null, 204);
		assertThat(failure(HttpMethod.GET, g.assessments() + "/" + empty, g.lead(), null, 404)).isEqualTo("grading.assessment_not_found");
		// a published one is frozen
		publishAssessment(g, g.class1A(), exam, g.lead());
		assertThat(failure(HttpMethod.PATCH, g.assessments() + "/" + exam, g.lead(), map("title", "Late"), 409)).isEqualTo("grading.assessment_published");
		assertThat(failure(HttpMethod.DELETE, g.assessments() + "/" + exam, g.lead(), null, 409)).isEqualTo("grading.assessment_published");
		assertThat(failure(HttpMethod.PUT, g.assessments() + "/" + exam + "/results", g.lead(), map("entries", List.of(markAt(g.a1(), 1, 1))), 409))
			.isEqualTo("grading.assessment_published");
	}

	@Test
	void theGridHoldsStudentsAssessmentsResultsAndTheCapabilitiesSayWho() throws Exception {
		G g = g("gb9");
		UUID maths = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths", 10, 50.0, g.lead());
		UUID english = assessment(g, g.class1A(), g.english(), g.period1(), "English", 10, 50.0, g.lead());
		enter(g, g.class1A(), maths, g.lead(), mark(g.a1(), 9));
		enter(g, g.class1A(), english, g.lead(), mark(g.a1(), 5));
		JsonNode grid = get(g.cls(g.class1A()) + "/gradebook", g.lead());
		assertThat(grid.get("students")).hasSize(2);
		assertThat(grid.get("students").get(0).get("displayName").asString()).isEqualTo("Abel");
		assertThat(grid.get("assessments")).hasSize(2);
		assertThat(grid.get("results")).hasSize(2);
		JsonNode narrowed = get(g.cls(g.class1A()) + "/gradebook?subjectId=" + g.maths() + "&academicPeriodId=" + g.period1(), g.lead());
		assertThat(narrowed.get("assessments")).hasSize(1);
		assertThat(narrowed.get("results")).hasSize(1);
		// the Maths teacher sees both columns of the grid only when asking for their own
		JsonNode mine = get(g.cls(g.class1A()) + "/gradebook", g.mathsTeacher());
		assertThat(mine.get("assessments")).hasSize(1);
		assertThat(mine.get("assessments").get(0).get("canWrite").asBoolean()).isTrue();
		assertThat(get(g.grading() + "/capabilities", g.mathsTeacher()).get("teaches").asBoolean()).isTrue();
		assertThat(get(g.grading() + "/capabilities", g.assistant()).get("teaches").asBoolean()).isFalse();
		assertThat(get(g.grading() + "/capabilities", g.admin()).get("canManage").asBoolean()).isTrue();
		assertThat(get(g.grading() + "/capabilities", g.gA1()).get("guardian").asBoolean()).isTrue();
		assertThat(get(g.grading() + "/capabilities", g.studentA1()).get("student").asBoolean()).isTrue();
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/capabilities", g.outsider(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/capabilities", g.otherAdmin(), null)).isEqualTo(404);
	}

}
