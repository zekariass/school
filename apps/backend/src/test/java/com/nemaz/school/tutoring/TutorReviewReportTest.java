package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * M50, {@code TUTOR_REVIEW} as a reportable target (docs/Safeguarding_Rules.md S1.1, CLAUDE.md "a new owner of reportable content"): a
 * review is reported by the tutor it is about and by a verified adult who can read it in the directory, never by its author, a child
 * account or a stranger; the case is a platform case with the author as its subject; HIDE and REMOVE make the review vanish from every
 * read, count and average at once and a restore brings a hidden one back; the case-bound read shows the words and the reply.
 */
@IntegrationTest
class TutorReviewReportTest extends ReviewTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private static final String CASES = "/api/v1/moderation/cases/";

	private JsonNode report(Persona who, UUID review, int status) throws Exception {
		return call(HttpMethod.POST, REPORTS, who, map("targetType", "TUTOR_REVIEW", "targetId", review, "reasonCode", "INAPPROPRIATE"), status);
	}

	private UUID caseOf(UUID review) {
		return this.jdbc.queryForObject("select id from moderation_cases where target_type = 'TUTOR_REVIEW' and target_id = ?", UUID.class, review);
	}

	private UUID authorOf(UUID review) {
		return this.jdbc.queryForObject("select author_id from tutor_reviews where id = ?", UUID.class, review);
	}

	@Test
	void theTutorAndAdultsWhoReadTheReviewMayReportItAndNobodyElse() throws Exception {
		Tutor tutor = tutor("rr-tutor");
		// below the minimum nobody can read the reviews in the directory and the tutor sees none either: nobody may report them
		UUID first = reviewed(tutor, 1, 3, "rr1").get(0);
		UUID second = reviewed(tutor, 1, 5, "rr2").get(0);
		Persona reader = adult("rr-reader");
		assertThat(code(report(reader, first, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(tutor.persona(), first, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(adult("rr-other"), UUID.randomUUID(), 404))).isEqualTo("moderation.target_not_found");
		// a third adult makes three: now they are public, and an adult who reads them (or the tutor) may report one
		reviewed(tutor, 1, 4, "rr3");
		assertThat(publicReviews(reader, tutor.id()).get("items")).hasSize(3);
		report(reader, first, 201);
		UUID caseId = caseOf(first);
		assertThat(this.jdbc.queryForObject("select queue from moderation_cases where id = ?", String.class, caseId)).isEqualTo("PLATFORM");
		assertThat(this.jdbc.queryForObject("select school_id from moderation_cases where id = ?", UUID.class, caseId)).isNull();
		// the author of the review is the subject of the case and cannot report their own review
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(authorOf(first));
		Persona author = this.personas.personaFor("rr-author", authorOf(first));
		assertThat(code(report(author, first, 409))).isEqualTo("moderation.cannot_report_own");
		// the tutor reports too; a student's account and the platform's people are told the same as for a review that does not exist
		report(tutor.persona(), first, 201);
		assertThat(this.jdbc.queryForObject("select report_count from moderation_cases where id = ?", Integer.class, caseId)).isEqualTo(2);
		UUID child = linkedChild(reader, "Childish");
		assertThat(code(report(this.personas.personaFor("rr-child", child), first, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(admin("rr-admin"), second, 404))).isEqualTo("moderation.target_not_found");
		// another tutor cannot report this tutor's review, a withdrawn or hidden one is not reportable
		assertThat(code(report(tutor("rr-tutor-2").persona(), first, 404))).isEqualTo("moderation.target_not_found");
		call(HttpMethod.DELETE, REVIEWS + "/" + second, this.personas.personaFor("rr-author-2", authorOf(second)), null, 204);
		assertThat(code(report(reader, second, 404))).isEqualTo("moderation.target_not_found");
	}

	@Test
	void hidingAReviewRemovesItEverywhereAndARestoreBringsItBack() throws Exception {
		Tutor tutor = tutor("rr2-tutor");
		UUID bad = reviewed(tutor, 1, 1, "rr2a").get(0);
		reviewed(tutor, 2, 5, "rr2b");
		Persona reader = adult("rr2-reader");
		assertThat(card(reader, tutor.id()).get("rating").get("count").asInt()).isEqualTo(3);
		call(HttpMethod.POST, TEACHING_REVIEWS + "/" + bad + "/reply", tutor.persona(), map("text", "Sorry to hear that"), 201);
		report(reader, bad, 201);
		UUID caseId = caseOf(bad);
		Persona moderator = this.personas.platformModerator("rr2-moderator");
		assertThat(call(HttpMethod.GET, "/api/v1/platform/moderation/cases", moderator, null, 200).toString()).contains(caseId.toString());
		// the case-bound read: the words, the reply, the labels; no name and no contact
		JsonNode content = call(HttpMethod.GET, CASES + caseId + "/content", moderator, null, 200);
		String text = content.get("items").get(0).get("text").asString();
		assertThat(text).contains("rating=1", "authorRole=PARENT", "subject=Maths", "review=rr2a review 0", "tutorReply=Sorry to hear that");
		assertThat(content.toString()).doesNotContain("Child0");
		// HIDE: the review is gone from the average, the count, the public list and the tutor's own page; the author still has it
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "HIDE", "reason", "Not about the lessons"), 200);
		assertThat(this.jdbc.queryForObject("select status from tutor_reviews where id = ?", String.class, bad)).isEqualTo("HIDDEN_BY_MODERATION");
		// (the minimum of three different adults is no longer met, so the rating and the list are gone altogether)
		assertThat(absent(card(reader, tutor.id()), "rating")).isTrue();
		assertThat(publicReviews(reader, tutor.id()).toString()).doesNotContain("rr2a review 0", "Sorry to hear that");
		assertThat(call(HttpMethod.GET, TEACHING_REVIEWS, tutor.persona(), null, 200).get("summary").get("count").asInt()).isZero();
		Persona author = this.personas.personaFor("rr2-author", authorOf(bad));
		call(HttpMethod.POST, TEACHING_REVIEWS + "/" + bad + "/reply", tutor.persona(), map("text", "Again"), 404);
		call(HttpMethod.PATCH, REVIEWS + "/" + bad, author, map("rating", 5), 409);
		call(HttpMethod.DELETE, REVIEWS + "/" + bad, author, null, 409);
		// a restore brings it back
		call(HttpMethod.POST, CASES + caseId + "/restore", moderator, map("reason", "On reflection it is fine"), 200);
		assertThat(this.jdbc.queryForObject("select status from tutor_reviews where id = ?", String.class, bad)).isEqualTo("PUBLISHED");
		assertThat(card(reader, tutor.id()).get("rating").get("count").asInt()).isEqualTo(3);
		// the restore ended the case's hold: the author may withdraw again
		assertThat(this.jdbc.queryForObject("select moderation_case_id is null from tutor_reviews where id = ?", Boolean.class, bad)).isTrue();
		call(HttpMethod.PATCH, REVIEWS + "/" + bad, author, map("rating", 2), 409); // locked by the tutor's reply, not by the case
		call(HttpMethod.DELETE, REVIEWS + "/" + bad, author, null, 204);
		assertThat(absent(card(reader, tutor.id()), "rating")).isTrue();
	}

	@Test
	void aReviewACaseHoldsCannotBeEditedOrWithdrawnUntilTheCaseIsDecidedWithoutATakeDown() throws Exception {
		Tutor tutor = tutor("rr4-tutor");
		UUID reported = reviewed(tutor, 1, 2, "rr4a").get(0);
		reviewed(tutor, 2, 5, "rr4b");
		Persona reader = adult("rr4-reader");
		Persona author = this.personas.personaFor("rr4-author", authorOf(reported));
		String booking = BOOKINGS + "/" + this.jdbc.queryForObject("select booking_id from tutor_reviews where id = ?", UUID.class, reported);
		// before the report the author may edit
		assertThat(call(HttpMethod.GET, booking, author, null, 200).get("review").get("review").get("canEdit").asBoolean()).isTrue();
		report(reader, reported, 201);
		UUID caseId = caseOf(reported);
		// while the report is open the review is evidence: no edit (409), no withdrawal (409), canEdit and canWithdraw are false
		assertThat(code(call(HttpMethod.PATCH, REVIEWS + "/" + reported, author, map("rating", 5, "text", "Changed after the report"), 409))).isEqualTo("tutoring.review_locked");
		assertThat(code(call(HttpMethod.DELETE, REVIEWS + "/" + reported, author, null, 409))).isEqualTo("tutoring.review_locked");
		JsonNode own = call(HttpMethod.GET, booking, author, null, 200).get("review").get("review");
		assertThat(own.get("canEdit").asBoolean()).isFalse();
		assertThat(own.get("canWithdraw").asBoolean()).isFalse();
		assertThat(this.jdbc.queryForObject("select rating from tutor_reviews where id = ?", Integer.class, reported)).isEqualTo(2);
		// a case decided without a take-down ends the hold
		Persona moderator = this.personas.platformModerator("rr4-moderator");
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "NO_ACTION", "reason", "Looked at, nothing found"), 200);
		org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(20))
			.untilAsserted(() -> assertThat(this.jdbc.queryForObject("select moderation_case_id is null from tutor_reviews where id = ?", Boolean.class, reported)).isTrue());
		call(HttpMethod.DELETE, REVIEWS + "/" + reported, author, null, 204);
	}

	@Test
	void aRemovedReviewStaysOutAndNobodyIsToldOfTheTakeDown() throws Exception {
		Tutor tutor = tutor("rr3-tutor");
		UUID bad = reviewed(tutor, 1, 2, "rr3a").get(0);
		reviewed(tutor, 2, 5, "rr3b");
		Persona reader = adult("rr3-reader");
		report(reader, bad, 201);
		UUID caseId = caseOf(bad);
		Persona moderator = this.personas.platformModerator("rr3-moderator");
		int before = notices(authorOf(bad), "TUTORING_REVIEW_REPLIED");
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "REMOVE", "reason", "Removed after review"), 200);
		assertThat(this.jdbc.queryForObject("select status from tutor_reviews where id = ?", String.class, bad)).isEqualTo("HIDDEN_BY_MODERATION");
		assertThat(this.jdbc.queryForObject("select moderation_hidden_at is not null from tutor_reviews where id = ?", Boolean.class, bad)).isTrue();
		assertThat(this.jdbc.queryForObject("select moderation_case_id from tutor_reviews where id = ?", UUID.class, bad)).isEqualTo(caseId);
		assertThat(notices(authorOf(bad), "TUTORING_REVIEW_REPLIED")).isEqualTo(before);
		// the original is never destroyed
		assertThat(this.jdbc.queryForObject("select body from tutor_reviews where id = ?", String.class, bad)).isEqualTo("rr3a review 0");
	}

}
