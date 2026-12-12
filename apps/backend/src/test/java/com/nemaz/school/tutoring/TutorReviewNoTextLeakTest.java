package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/**
 * M50, principle 3 of docs/Safeguarding_Rules.md for reviews: the words of a review, of the tutor's reply, of a report about it and of the
 * reviewer's decision stay in their own tables. They never reach an audit row, a stored event, a notification or the application log. A
 * class of its own, with its own marker, so that nothing printed by another test reaches its capture.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TutorReviewNoTextLeakTest extends ReviewTestSupport {

	private static final String MARK = "M50-REVIEW-LEAK";

	@Test
	void theWordsOfAReviewItsReplyAndItsReportStayInTheirOwnTables(CapturedOutput output) throws Exception {
		Tutor tutor = tutor("leak-tutor");
		set("tutoring.reviews_min_count", 2);
		Persona family = adult("leak-family");
		UUID lesson = completedLesson(family, learner(family, "Leaky"), tutor, at(3, 10));
		UUID review = id(review(family, lesson, 2, MARK + "-WORDS of the family", 201));
		call(HttpMethod.PATCH, REVIEWS + "/" + review, family, map("text", MARK + "-EDITED words"), 200);
		reviewed(tutor, 1, 5, "leakb");
		call(HttpMethod.POST, TEACHING_REVIEWS + "/" + review + "/reply", tutor.persona(), map("text", MARK + "-REPLY of the tutor"), 201);
		Persona reader = adult("leak-reader");
		call(HttpMethod.GET, TEACHING_REVIEWS, tutor.persona(), null, 200);
		publicReviews(reader, tutor.id());
		call(HttpMethod.POST, "/api/v1/moderation/reports", reader,
				map("targetType", "TUTOR_REVIEW", "targetId", review, "reasonCode", "HARASSMENT", "details", MARK + "-DETAILS of the reader"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_type = 'TUTOR_REVIEW' and target_id = ?", UUID.class, review);
		Persona moderator = this.personas.platformModerator("leak-moderator");
		String cases = "/api/v1/moderation/cases/" + caseId;
		call(HttpMethod.GET, cases + "/content", moderator, null, 200);
		call(HttpMethod.POST, cases + "/decision", moderator, map("decision", "HIDE", "reason", MARK + "-REASON the reviewer explained"), 200);
		// a withdrawal of a held review is refused; the other review is withdrawn and edited after
		call(HttpMethod.DELETE, REVIEWS + "/" + review, family, null, 409);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs", String.class);
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutoring.review.%'", Integer.class)).isGreaterThanOrEqualTo(3);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(String.join("\n", events)).doesNotContain(MARK);
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications", String.class);
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where type_code in ('TUTORING_REVIEW_RECEIVED', 'TUTORING_REVIEW_REPLIED')", Integer.class))
			.isGreaterThanOrEqualTo(2);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the texts do exist where they belong
		assertThat(this.jdbc.queryForObject("select body from tutor_reviews where id = ?", String.class, review)).startsWith(MARK + "-EDITED");
		assertThat(this.jdbc.queryForObject("select reply_body from tutor_reviews where id = ?", String.class, review)).startsWith(MARK + "-REPLY");
		assertThat(this.jdbc.queryForObject("select count(*) from content_reports where case_id = ? and details like ?", Integer.class, caseId, MARK + "%")).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_actions where case_id = ? and notes like ?", Integer.class, caseId, MARK + "%")).isEqualTo(1);
	}

}
