package com.nemaz.school.portfolio;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * U-27, principle 3 of docs/Safeguarding_Rules.md: reporting, hiding, reading and restoring a portfolio item never copies its text
 * (title, description, reflection, text, comments) or the reporter's details into audit rows, stored events, notifications or the
 * application log. A class of its own, with its own marker, so that nothing printed by another test can reach its output capture.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PortfolioModerationNoTextLeakTest extends PortfolioTestSupport {

	private static final String MARK = "U27-PF-LEAK";

	@Test
	void theTextOfAReportedItemIsNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		Pf p = pf("u27-pf-leak");
		cap(p, "CLASS");
		grant(p.guardian1(), p.s1());
		UUID item = approvedPhoto(p, p.student1(), MARK + "-TITLE of the item", "CLASS");
		this.jdbc.update("update portfolio_items set description = ?, reflection = ?, text_content = ? where id = ?", MARK + "-DESC",
				MARK + "-REFLECTION", MARK + "-TEXT", item);
		post(p.item(item) + "/comments", p.lead(), body("body", MARK + "-COMMENT"), 201);
		post("/api/v1/moderation/reports", p.student2(), body("targetType", "PORTFOLIO_ITEM", "targetId", item, "reasonCode", "PRIVACY",
				"details", MARK + "-DETAILS"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_id = ?", UUID.class, item);
		String cases = "/api/v1/moderation/cases/" + caseId;
		post(cases + "/decision", p.admin(), body("decision", "HIDE", "reason", MARK + "-REASON the reviewer explained at length"), 200);
		call(HttpMethod.GET, cases + "/content", p.admin(), null, 200);
		post(cases + "/restore", p.admin(), body("reason", MARK + "-RESTORE the item was fine"), 200);
		call(HttpMethod.DELETE, p.item(item), p.lead(), null, 204);
		awaitNotifications(p.student2().userId(), "REPORT_ACKNOWLEDGED", 1);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, p.schoolId());
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'moderation.%'", Integer.class,
				p.schoolId())).isGreaterThanOrEqualTo(3);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(events).isNotEmpty();
		assertThat(String.join("\n", events)).doesNotContain(MARK);
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, p.schoolId());
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the texts do exist where they belong: in the item, the comment, the report and the decision history
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, item)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_comments where item_id = ? and body like ?", Integer.class, item, MARK + "%"))
			.isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select details from content_reports where case_id = ?", String.class, caseId)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_actions where case_id = ? and notes like ?", Integer.class, caseId, MARK + "%"))
			.isEqualTo(2);
	}

}
