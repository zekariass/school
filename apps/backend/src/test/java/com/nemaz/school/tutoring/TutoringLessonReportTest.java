package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * M46b, {@code TUTORING_LESSON} as a reportable target (docs/Safeguarding_Rules.md S1.1, CLAUDE.md "a new owner of reportable content"): a
 * paid lesson is reported by its booking adult or its tutor and by nobody else, the case is a platform case that keeps the reported
 * party and the reporter out of it, the case-bound read shows facts only, and there is nothing to hide or remove.
 */
@IntegrationTest
class TutoringLessonReportTest extends BookingTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private static final String CASES = "/api/v1/moderation/cases/";

	private JsonNode report(Persona who, UUID lesson, int status) throws Exception {
		return call(HttpMethod.POST, REPORTS, who, map("targetType", "TUTORING_LESSON", "targetId", lesson, "reasonCode", "INAPPROPRIATE"), status);
	}

	private UUID caseOf(UUID lesson) {
		return this.jdbc.queryForObject("select id from moderation_cases where target_type = 'TUTORING_LESSON' and target_id = ?", UUID.class, lesson);
	}

	@Test
	void theBookingAdultAndTheTutorMayReportAPaidLessonAndNobodyElse() throws Exception {
		Tutor tutor = tutor("rep-tutor");
		Persona family = adult("rep-family");
		UUID learner = learner(family, "Reported");
		UUID lesson = booked(family, learner, tutor, at(3, 10));
		// another adult, another tutor and the platform's people are told the same as for a lesson that does not exist
		assertThat(code(report(adult("rep-stranger"), lesson, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(tutor("rep-other-tutor").persona(), lesson, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(admin("rep-admin"), lesson, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(family, UUID.randomUUID(), 404))).isEqualTo("moderation.target_not_found");
		// an unpaid hold is not a lesson yet
		UUID hold = held(family, learner, tutor, at(3, 14));
		assertThat(code(report(family, hold, 404))).isEqualTo("moderation.target_not_found");
		// the booking adult reports: the tutor is the subject of the platform case
		report(family, lesson, 201);
		UUID caseId = caseOf(lesson);
		assertThat(this.jdbc.queryForObject("select queue from moderation_cases where id = ?", String.class, caseId)).isEqualTo("PLATFORM");
		assertThat(this.jdbc.queryForObject("select school_id from moderation_cases where id = ?", UUID.class, caseId)).isNull();
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(tutor.id());
		// the same person's second report of the same open lesson is the same report (200, not a new one)
		report(family, lesson, 200);
		// the tutor may report too: a lesson has one open case, so the tutor's report joins it as a second report (moderators read both)
		report(tutor.persona(), lesson, 201);
		assertThat(this.jdbc.queryForObject("select report_count from moderation_cases where id = ?", Integer.class, caseId)).isEqualTo(2);
		// it stays reportable after the lesson ended or was cancelled
		call(HttpMethod.POST, BOOKINGS + "/" + lesson + "/cancel", family, map("reasonCode", "OTHER"), 200);
		report(family, lesson, 200);
		// a student or a managed account is refused like everybody who cannot see it
		UUID child = linkedChild(family, "Childish");
		Persona childPersona = this.personas.personaFor("rep-child", child);
		assertThat(code(report(childPersona, lesson, 404))).isEqualTo("moderation.target_not_found");
	}

	@Test
	void theCaseIsReadByPlatformModeratorsOnlyAndShowsFactsAboutTheLesson() throws Exception {
		Tutor tutor = tutor("rep2-tutor");
		Persona family = adult("rep2-family");
		UUID lesson = booked(family, learner(family, "Firstname"), tutor, at(3, 10));
		report(tutor.persona(), lesson, 201);
		UUID caseId = caseOf(lesson);
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(family.userId());
		// the booking adult is the subject of that case: they cannot open it (the generic answers of the case endpoints) and nor can the reporter
		assertThat(perform(HttpMethod.GET, CASES + caseId, family, null).andReturn().getResponse().getStatus()).isIn(403, 404);
		assertThat(perform(HttpMethod.GET, CASES + caseId, tutor.persona(), null).andReturn().getResponse().getStatus()).isIn(403, 404);
		Persona moderator = this.personas.platformModerator("rep2-moderator");
		assertThat(call(HttpMethod.GET, "/api/v1/platform/moderation/cases", moderator, null, 200).toString()).contains(caseId.toString());
		JsonNode detail = call(HttpMethod.GET, CASES + caseId, moderator, null, 200);
		assertThat(detail.get("summary").get("targetType").asString()).isEqualTo("TUTORING_LESSON");
		// the case-bound read: facts, the parties' role labels and ids, the learner's first name and nothing else about the child
		JsonNode content = call(HttpMethod.GET, CASES + caseId + "/content", moderator, null, 200);
		assertThat(content.get("kind").asString()).isEqualTo("TEXT");
		String text = content.get("items").get(0).get("text").asString();
		assertThat(text).contains("reference=" + com.nemaz.school.tutoring.application.LessonReferences.booking(lesson), "status=CONFIRMED", "timeZone=UTC",
				"minutes=60", "format=VIDEO", "TUTOR=" + tutor.id(), "BOOKING_ADULT=" + family.userId(), "learnerFirstName=Firstname");
		assertThat(content.get("items").get(0).get("authorRole").asString()).isEqualTo("TUTOR");
		assertThat(content.toString()).doesNotContain("birth", "grade", "age");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'moderation.case.content_read' and target_id = ?", Integer.class,
				caseId)).isEqualTo(1);
	}

	@Test
	void thereIsNothingToHideOrRemoveButTheCaseCanBeDecidedOtherwise() throws Exception {
		Tutor tutor = tutor("rep3-tutor");
		Persona family = adult("rep3-family");
		UUID lesson = booked(family, learner(family, "Decided"), tutor, at(3, 10));
		report(family, lesson, 201);
		UUID caseId = caseOf(lesson);
		Persona moderator = this.personas.platformModerator("rep3-moderator");
		for (String decision : new String[] { "HIDE", "REMOVE" }) {
			assertThat(code(call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", decision, "reason", "Taking it down"), 400)))
				.isEqualTo("moderation.decision_not_applicable");
		}
		assertThat(this.jdbc.queryForObject("select status from moderation_cases where id = ?", String.class, caseId)).isEqualTo("OPEN");
		assertThat(code(call(HttpMethod.POST, CASES + caseId + "/restore", moderator, map("reason", "Putting it back"), 409))).isIn("moderation.nothing_to_restore",
				"moderation.decision_not_applicable");
		// the booking is untouched by anything the case did
		assertThat(status(lesson)).isEqualTo("CONFIRMED");
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "NO_ACTION", "reason", "Looked at, nothing found"), 200);
		assertThat(this.jdbc.queryForObject("select status from moderation_cases where id = ?", String.class, caseId)).isEqualTo("RESOLVED");
		assertThat(status(lesson)).isEqualTo("CONFIRMED");
	}

}
