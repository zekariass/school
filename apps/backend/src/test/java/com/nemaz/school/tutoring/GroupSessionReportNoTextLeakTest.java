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
 * M47b, principle 3 of docs/Safeguarding_Rules.md for the {@code TUTORING_GROUP_SESSION} target: reporting a session, reading it for the
 * case and deciding it never copies the reporters' details or the reviewer's reasons into audit rows, stored events, notifications or the
 * application log. A class of its own, with its own marker, so that nothing printed by another test reaches its capture.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GroupSessionReportNoTextLeakTest extends GroupTestSupport {

	private static final String MARK = "M47B-GROUP-SESSION-LEAK";

	@Test
	void theWordsOfAReportAboutAGroupSessionStayInTheirOwnTables(CapturedOutput output) throws Exception {
		Tutor tutor = tutor("gleak-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Leaky class", 1, 4, 40_000), 5, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("gleak-family");
		enrolled(family, learner(family, "Leaky"), section);
		call(HttpMethod.POST, "/api/v1/moderation/reports", family,
				map("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "SAFETY_CONCERN", "details", MARK + "-DETAILS of the family"), 201);
		call(HttpMethod.POST, "/api/v1/moderation/reports", tutor.persona(),
				map("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "HARASSMENT", "details", MARK + "-TUTOR-DETAILS"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_type = 'TUTORING_GROUP_SESSION' and target_id = ?", UUID.class,
				session);
		Persona moderator = this.personas.platformModerator("gleak-moderator");
		String cases = "/api/v1/moderation/cases/" + caseId;
		call(HttpMethod.GET, cases + "/content", moderator, null, 200);
		call(HttpMethod.POST, cases + "/decision", moderator, map("decision", "HIDE", "reason", MARK + "-REFUSED-REASON"), 400);
		call(HttpMethod.POST, cases + "/decision", moderator, map("decision", "NO_ACTION", "reason", MARK + "-REASON the reviewer explained"), 200);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs", String.class);
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'moderation.%' and target_id = ?", Integer.class, caseId))
			.isGreaterThanOrEqualTo(3);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(events).isNotEmpty();
		assertThat(String.join("\n", events)).doesNotContain(MARK);
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications", String.class);
		assertThat(String.join("\n", notes)).doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the texts do exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from content_reports where case_id = ? and details like ?", Integer.class, caseId, MARK + "%"))
			.isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_actions where case_id = ? and notes like ?", Integer.class, caseId, MARK + "%"))
			.isEqualTo(1);
	}

}
