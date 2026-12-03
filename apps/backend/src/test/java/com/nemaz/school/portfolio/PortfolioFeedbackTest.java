package com.nemaz.school.portfolio;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Rule book P11: formal teacher feedback with rubrics. */
@IntegrationTest
class PortfolioFeedbackTest extends PortfolioFullTestSupport {

	/** An approved, guardian-visible Maths item of student 1. */
	private UUID mathsItem(Pf p, String visibility) throws Exception {
		UUID id = id(create(p.student1(), p, textBody("fractions", "my working", "mode", "SUBMIT", "visibility", visibility, "subjectId", p.mathsId()), 201));
		post(p.item(id) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		return id;
	}

	private String feedbackUrl(Pf p, UUID item) {
		return p.item(item) + "/feedback";
	}

	@Test
	void aTeacherGivesRubricFeedbackAndTheStudentAndTheGuardianReadIt() throws Exception {
		Pf p = pff("fb1");
		UUID item = mathsItem(p, "GUARDIANS");
		Rubric rubric = rubric(p.schoolId(), p.mathsTeacher(), "PRIVATE");
		JsonNode created = feedback(p, item, p.mathsTeacher(), body("body", "Clear steps, keep the layout tidy.", "rubricId", rubric.id(), "scores", scores(rubric, 2, 1)), 201);
		assertThat(created.get("score").decimalValue()).isEqualByComparingTo(new BigDecimal("7.00"));   // 3 * 1 + 2 * 2
		assertThat(created.get("maxScore").decimalValue()).isEqualByComparingTo(new BigDecimal("9.00"));
		assertThat(created.get("scores")).hasSize(2);
		assertThat(created.get("scores").get(0).get("criterionTitle").asString()).isEqualTo("Ideas");
		assertThat(created.get("scores").get(0).get("levelLabel").asString()).isEqualTo("Secure");
		assertThat(created.get("authorName").asString()).isNotBlank();
		assertThat(created.get("mine").asBoolean()).isTrue();
		for (Persona reader : List.of(p.student1(), p.guardian1(), p.lead(), p.co(), p.mathsTeacher(), p.admin())) {
			JsonNode page = get(feedbackUrl(p, item), reader);
			assertThat(page.get("items")).as(reader.name()).hasSize(1);
			assertThat(page.get("items").get(0).get("body").asString()).isEqualTo("Clear steps, keep the layout tidy.");
		}
		// the item says how much feedback the caller may read, and what the caller may do
		assertThat(get(p.item(item), p.student1()).get("feedbackCount").asInt()).isEqualTo(1);
		assertThat(get(p.item(item), p.guardian1()).get("feedbackCount").asInt()).isEqualTo(1);
		assertThat(get(p.item(item), p.mathsTeacher()).get("capabilities").get("canGiveFeedback").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.student1()).get("capabilities").get("canGiveFeedback").asBoolean()).isFalse();
		assertThat(get(p.item(item), p.guardian1()).get("capabilities").get("canGiveFeedback").asBoolean()).isFalse();
		// the feedback does not travel in the history or the notifications
		awaitNotifications(p.student1().userId(), "PORTFOLIO_FEEDBACK", 1);
	}

	@Test
	void feedbackIsOffUntilTheSchoolTurnsTheFullPortfolioOn() throws Exception {
		Pf p = pf("fb2");
		UUID item = mathsItem(p, "GUARDIANS");
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), p.lead(), body("body", "Well done"), 403))).isEqualTo("portfolio.full_disabled");
		assertThat(code(call(HttpMethod.GET, feedbackUrl(p, item), p.student1(), null, 403))).isEqualTo("portfolio.full_disabled");
		assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), p.adminB(), null)).isEqualTo(404);
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canGiveFeedback").asBoolean()).isFalse();
		assertThat(get(p.item(item), p.student1()).get("feedbackCount").asInt()).isZero();
		full(p, true);
		feedback(p, item, p.lead(), body("body", "Well done"), 201);
		full(p, false);
		assertThat(get(p.item(item), p.student1()).get("feedbackCount").asInt()).isZero();
		assertThat(code(call(HttpMethod.GET, feedbackUrl(p, item), p.student1(), null, 403))).isEqualTo("portfolio.full_disabled");
	}

	@Test
	void classmatesAndOtherFamiliesNeverReadFeedbackWhateverTheAudienceOfTheItem() throws Exception {
		Pf p = pff("fb3");
		cap(p, "SCHOOL");
		UUID item = mathsItem(p, "SCHOOL");
		feedback(p, item, p.lead(), body("body", "Excellent"), 201);
		// they all see the item itself, none reads the feedback
		for (Persona reader : List.of(p.student2(), p.student3(), p.artTeacher(), p.assistant(), p.otherTeacher(), p.otherStudent())) {
			assertThat(statusOf(HttpMethod.GET, p.item(item), reader, null)).as(reader.name()).isEqualTo(200);
			assertThat(code(call(HttpMethod.GET, feedbackUrl(p, item), reader, null, 403))).as(reader.name()).isEqualTo("portfolio.feedback_not_allowed");
			assertThat(get(p.item(item), reader).get("feedbackCount").asInt()).as(reader.name()).isZero();
		}
		// people who cannot see the item at all
		for (Persona nobody : List.of(p.guardian2(), p.restricted(), p.revoked(), p.pending(), p.otherGuardian(), p.adminB(), p.studentB())) {
			assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), nobody, null)).as(nobody.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), null, null)).isEqualTo(401);
	}

	@Test
	void guardiansReadFeedbackOnlyWhileTheItemIsApprovedAndReachesThem() throws Exception {
		Pf p = pff("fb4");
		UUID item = mathsItem(p, "GUARDIANS");
		feedback(p, item, p.lead(), body("body", "Fine work"), 201);
		assertThat(get(feedbackUrl(p, item), p.guardian1()).get("items")).hasSize(1);
		// the school lowers the cap: the item is no longer for the guardian, so neither is its feedback
		cap(p, "STUDENT_TEACHER");
		assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(feedbackUrl(p, item), p.student1()).get("items")).hasSize(1);
		cap(p, "GUARDIANS");
		assertThat(get(feedbackUrl(p, item), p.guardian1()).get("items")).hasSize(1);
		// an archived item: the student and the reviewers keep it, the guardian does not
		post(p.item(item) + "/archive", p.lead(), body(), 200);
		assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(feedbackUrl(p, item), p.student1()).get("items")).hasSize(1);
		post(p.item(item) + "/unarchive", p.lead(), body(), 200);
		// a restricted link loses it from the very next request
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ? and student_id = ?", p.guardian1().userId(), p.s1());
		assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(p.item(item), p.student1()).get("feedbackCount").asInt()).isEqualTo(1);
	}

	@Test
	void guardiansCannotWriteOrChangeFeedbackAndNeitherCanStudentsOrNonReviewers() throws Exception {
		Pf p = pff("fb5");
		UUID item = mathsItem(p, "GUARDIANS");
		UUID id = id(feedback(p, item, p.lead(), body("body", "Good"), 201));
		for (Persona who : List.of(p.guardian1(), p.student1())) {
			assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), who, body("body", "x"), 403))).as(who.name()).isEqualTo("portfolio.review_not_allowed");
			assertThat(code(call(HttpMethod.PATCH, feedbackUrl(p, item) + "/" + id, who, body("body", "x"), 403))).as(who.name()).isEqualTo("portfolio.review_not_allowed");
			assertThat(code(call(HttpMethod.DELETE, feedbackUrl(p, item) + "/" + id, who, null, 403))).as(who.name()).isEqualTo("portfolio.review_not_allowed");
		}
		for (Persona nobody : List.of(p.student2(), p.guardian2(), p.otherTeacher(), p.adminB(), p.artTeacher(), p.assistant())) {
			assertThat(statusOf(HttpMethod.POST, feedbackUrl(p, item), nobody, body("body", "x"))).as(nobody.name()).isEqualTo(404);
		}
		assertThat(this.jdbc.queryForObject("select body from portfolio_feedback where id = ?", String.class, id)).isEqualTo("Good");
	}

	@Test
	void feedbackIsGivenOnSubmittedAndApprovedItemsOnly() throws Exception {
		Pf p = pff("fb6");
		UUID draft = draft(p, p.student1(), "draft");
		assertThat(statusOf(HttpMethod.POST, feedbackUrl(p, draft), p.lead(), body("body", "x"))).isEqualTo(404);
		UUID submitted = id(create(p.student1(), p, textBody("waiting", "x", "mode", "SUBMIT", "subjectId", p.mathsId()), 201));
		feedback(p, submitted, p.lead(), body("body", "Look at this again"), 201);
		post(p.item(submitted) + "/review", p.lead(), body("decision", "REQUEST_CHANGES", "note", "more detail"), 200);
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, submitted), p.lead(), body("body", "x"), 409))).isEqualTo("portfolio.feedback_not_available");
		UUID rejected = id(create(p.student1(), p, textBody("no", "x", "mode", "SUBMIT"), 201));
		post(p.item(rejected) + "/review", p.lead(), body("decision", "REJECT", "note", "no"), 200);
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, rejected), p.lead(), body("body", "x"), 409))).isEqualTo("portfolio.feedback_not_available");
		UUID archived = mathsItem(p, "GUARDIANS");
		post(p.item(archived) + "/archive", p.lead(), body(), 200);
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, archived), p.lead(), body("body", "x"), 409))).isEqualTo("portfolio.feedback_not_available");
	}

	@Test
	void aRubricMustBeOneTheTeacherMayUseAndEveryCriterionNeedsOneLevel() throws Exception {
		Pf p = pff("fb7");
		UUID item = mathsItem(p, "GUARDIANS");
		Rubric mine = rubric(p.schoolId(), p.mathsTeacher(), "PRIVATE");
		Rubric shared = rubric(p.schoolId(), p.co(), "SCHOOL");
		Rubric hidden = rubric(p.schoolId(), p.co(), "PRIVATE");
		Persona other = p.mathsTeacher();
		feedback(p, item, other, body("rubricId", mine.id(), "scores", scores(mine, 0, 0)), 201);
		feedback(p, item, other, body("rubricId", shared.id(), "scores", scores(shared, 1, 2)), 201);
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("rubricId", hidden.id(), "scores", scores(hidden, 1, 1)), 400)))
			.isEqualTo("portfolio.rubric_invalid");
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("rubricId", newId(), "scores", scores(mine, 1, 1)), 400)))
			.isEqualTo("portfolio.rubric_invalid");
		// a rubric of another school
		Rubric foreign = rubric(p.schoolB(), p.adminB(), "SCHOOL");
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("rubricId", foreign.id(), "scores", scores(foreign, 1, 1)), 400)))
			.isEqualTo("portfolio.rubric_invalid");
		// a missing criterion, a repeated one, a level of another criterion, scores without a rubric, nothing at all
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("rubricId", mine.id(), "scores", scores(mine, 1, 1).subList(0, 1)), 400)))
			.isEqualTo("portfolio.feedback_scores_invalid");
		List<Object> twice = List.of(body("criterionId", mine.c1(), "levelId", mine.levels1().get(0)), body("criterionId", mine.c1(), "levelId", mine.levels1().get(1)));
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("rubricId", mine.id(), "scores", twice), 400))).isEqualTo("portfolio.feedback_scores_invalid");
		List<Object> crossed = List.of(body("criterionId", mine.c1(), "levelId", mine.levels2().get(0)), body("criterionId", mine.c2(), "levelId", mine.levels2().get(1)));
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("rubricId", mine.id(), "scores", crossed), 400))).isEqualTo("portfolio.feedback_scores_invalid");
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("body", "x", "scores", scores(mine, 1, 1)), 400))).isEqualTo("portfolio.feedback_scores_invalid");
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("body", "  "), 400))).isEqualTo("portfolio.feedback_required");
		assertThat(code(call(HttpMethod.POST, feedbackUrl(p, item), other, body("body", "x".repeat(2001)), 400))).isEqualTo("portfolio.feedback_too_long");
		// a grading manager (the school administrator) may use any rubric of the school
		feedback(p, item, p.admin(), body("rubricId", hidden.id(), "scores", scores(hidden, 2, 2)), 201);
	}

	@Test
	void rubricScoresAreSnapshotsThatSurviveTheRubric() throws Exception {
		Pf p = pff("fb8");
		UUID item = mathsItem(p, "GUARDIANS");
		Rubric rubric = rubric(p.schoolId(), p.mathsTeacher(), "SCHOOL");
		UUID id = id(feedback(p, item, p.mathsTeacher(), body("rubricId", rubric.id(), "scores", scores(rubric, 1, 1)), 201));
		this.jdbc.update("update rubric_criteria set title = 'Renamed' where id = ?", rubric.c1());
		this.jdbc.update("delete from assessment_rubrics where id = ?", rubric.id());
		JsonNode seen = get(feedbackUrl(p, item), p.guardian1()).get("items").get(0);
		assertThat(seen.get("id").asString()).isEqualTo(id.toString());
		assertThat(seen.get("scores").get(0).get("criterionTitle").asString()).isEqualTo("Ideas");
		assertThat(seen.get("rubricTitle").asString()).startsWith("Rubric");
		assertThat(seen.path("rubricId").isMissingNode()).isTrue();
		assertThat(seen.get("score").decimalValue()).isEqualByComparingTo(new BigDecimal("6.00"));   // 2 * 1 + 2 * 2
	}

	@Test
	void theAuthorChangesOrWithdrawsTheirOwnFeedbackOnly() throws Exception {
		Pf p = pff("fb9");
		UUID item = mathsItem(p, "GUARDIANS");
		Rubric rubric = rubric(p.schoolId(), p.mathsTeacher(), "SCHOOL");
		UUID id = id(feedback(p, item, p.mathsTeacher(), body("body", "first words", "rubricId", rubric.id(), "scores", scores(rubric, 0, 0)), 201));
		assertThat(code(call(HttpMethod.PATCH, feedbackUrl(p, item) + "/" + id, p.lead(), body("body", "mine now"), 403))).isEqualTo("portfolio.feedback_edit_not_allowed");
		assertThat(code(call(HttpMethod.DELETE, feedbackUrl(p, item) + "/" + id, p.lead(), null, 403))).isEqualTo("portfolio.feedback_edit_not_allowed");
		JsonNode edited = call(HttpMethod.PATCH, feedbackUrl(p, item) + "/" + id, p.mathsTeacher(), body("body", "better words", "rubricId", rubric.id(), "scores", scores(rubric, 2, 2)), 200);
		assertThat(edited.get("body").asString()).isEqualTo("better words");
		assertThat(edited.get("score").decimalValue()).isEqualByComparingTo(new BigDecimal("9.00"));
		assertThat(edited.path("editedAt").isMissingNode()).isFalse();
		assertThat(count("select count(*) from portfolio_feedback_scores where feedback_id = ?", id)).isEqualTo(2);
		// from the lead's list the capabilities say who may change it
		assertThat(get(feedbackUrl(p, item), p.lead()).get("items").get(0).get("canEdit").asBoolean()).isFalse();
		assertThat(get(feedbackUrl(p, item), p.mathsTeacher()).get("items").get(0).get("canEdit").asBoolean()).isTrue();
		call(HttpMethod.DELETE, feedbackUrl(p, item) + "/" + id, p.mathsTeacher(), null, 204);
		assertThat(get(feedbackUrl(p, item), p.student1()).get("items")).isEmpty();
		assertThat(get(p.item(item), p.student1()).get("feedbackCount").asInt()).isZero();
		assertThat(this.jdbc.queryForObject("select body is null and rubric_title is null and score is null from portfolio_feedback where id = ?", Boolean.class, id)).isTrue();
		assertThat(count("select count(*) from portfolio_feedback_scores where feedback_id = ?", id)).isZero();
		assertThat(statusOf(HttpMethod.DELETE, feedbackUrl(p, item) + "/" + id, p.mathsTeacher(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PATCH, feedbackUrl(p, item) + "/" + id, p.mathsTeacher(), body("body", "x"))).isEqualTo(404);
	}

	@Test
	void deletingTheItemErasesItsFeedback() throws Exception {
		Pf p = pff("fb10");
		UUID item = mathsItem(p, "GUARDIANS");
		Rubric rubric = rubric(p.schoolId(), p.mathsTeacher(), "SCHOOL");
		UUID id = id(feedback(p, item, p.mathsTeacher(), body("body", "CANARY words", "rubricId", rubric.id(), "scores", scores(rubric, 1, 1)), 201));
		call(HttpMethod.DELETE, p.item(item), p.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select status || coalesce(body, '-') from portfolio_feedback where id = ?", String.class, id)).isEqualTo("RETRACTED-");
		assertThat(count("select count(*) from portfolio_feedback_scores where feedback_id = ?", id)).isZero();
		assertThat(statusOf(HttpMethod.GET, feedbackUrl(p, item), p.student1(), null)).isEqualTo(404);
	}

	@Test
	void feedbackIsRateLimitedPerTeacher() throws Exception {
		Pf p = pff("fb11");
		UUID item = mathsItem(p, "GUARDIANS");
		List<Integer> statuses = new ArrayList<>();
		for (int n = 0; n < PortfolioFeedbackServiceLimit.PER_HOUR + 1; n++) {
			statuses.add(statusOf(HttpMethod.POST, feedbackUrl(p, item), p.lead(), body("body", "note " + n)));
		}
		assertThat(statuses.subList(0, PortfolioFeedbackServiceLimit.PER_HOUR)).containsOnly(201);
		assertThat(statuses.getLast()).isEqualTo(429);
	}

	/** The limit of the service (kept in sync by the test: the rule book says 60 an hour). */
	private static final class PortfolioFeedbackServiceLimit {

		static final int PER_HOUR = 60;

	}

}
