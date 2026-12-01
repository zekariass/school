package com.nemaz.school.communications;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * U-27, principle 3 of docs/Safeguarding_Rules.md: reporting, hiding, reading and restoring an announcement never copies its body,
 * translations or the reporter's details into audit rows, stored events, notifications or the application log. (A notification of an
 * announcement carries its title and the school's name by the rules of M10: the marker is in the body, the translations, the
 * details and the reasons only.) A class of its own, with its own marker, so that nothing printed by another test reaches its capture.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AnnouncementModerationNoTextLeakTest extends CommunicationsTestSupport {

	private static final String MARK = "U27-AN-LEAK";

	@Test
	void theTextOfAReportedAnnouncementIsNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		Comms c = comms("u27-an-leak");
		JsonNode created = call(HttpMethod.POST, c.api(), c.lead1A(),
				with(announcement("Notice of the week", MARK + "-BODY of the announcement", classAudience(c.class1A())), "mode", "PUBLISH",
						"bodyLanguageCode", "en", "translations", Map.of("am", Map.of("title", "Translated title", "body", MARK + "-TRANSLATION"))),
				201);
		UUID id = UUID.fromString(created.get("id").asString());
		awaitDelivered(id);
		call(HttpMethod.POST, "/api/v1/moderation/reports", c.gA1(),
				Map.of("targetType", "ANNOUNCEMENT", "targetId", id, "reasonCode", "PRIVACY", "details", MARK + "-DETAILS"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_id = ?", UUID.class, id);
		String cases = "/api/v1/moderation/cases/" + caseId;
		call(HttpMethod.POST, cases + "/decision", c.admin(), Map.of("decision", "HIDE", "reason", MARK + "-REASON the reviewer explained"), 200);
		call(HttpMethod.GET, cases + "/content", c.admin(), null, 200);
		call(HttpMethod.POST, cases + "/restore", c.admin(), Map.of("reason", MARK + "-RESTORE the notice was fine"), 200);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, c.schoolId());
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'moderation.%'", Integer.class,
				c.schoolId())).isGreaterThanOrEqualTo(3);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(events).isNotEmpty();
		assertThat(String.join("\n", events)).doesNotContain(MARK);
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, c.schoolId());
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the texts do exist where they belong
		assertThat(this.jdbc.queryForObject("select body from announcements where id = ?", String.class, id)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select details from content_reports where case_id = ?", String.class, caseId)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_actions where case_id = ? and notes like ?", Integer.class, caseId, MARK + "%"))
			.isEqualTo(2);
	}

}
