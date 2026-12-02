package com.nemaz.school.library;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Principle 3 of docs/Safeguarding_Rules.md and the library rule: creating, sharing, publishing, taking down, reporting, reading
 * and deleting a resource never copies its title, description, link, takedown reason, collection text or the reporter's details into
 * audit rows, stored events, notifications or the application log. A class of its own, with its own marker, so that nothing printed
 * by another test can reach its output capture.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class LibraryNoTextLeakTest extends LibraryTestSupport {

	private static final String MARK = "M19-LEAK";

	@Test
	void theTextOfAResourceIsNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		Lib l = lib("m19-leak");
		UUID r = create(l, l.teacher5(), link(MARK + "-TITLE", "description", MARK + "-DESC", "authorName", MARK + "-AUTHOR",
				"publisher", MARK + "-PUBLISHER", "licenseDetails", MARK + "-LICENCE", "externalUrl", "https://example.org/" + MARK + "-URL"));
		rules(l, l.teacher5(), r, rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		publish(l, l.teacher5(), r);
		call(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("title", MARK + "-RETITLED"), 200);
		UUID collection = id(call(HttpMethod.POST, l.base() + "/collections", l.teacher5(), body("title", MARK + "-COLLECTION", "description", MARK + "-CDESC"), 201));
		call(HttpMethod.PUT, l.base() + "/collections/" + collection + "/items", l.teacher5(), Map.of("resourceIds", List.of(r)), 200);
		UUID category = id(call(HttpMethod.POST, l.base() + "/categories", l.admin(), body("name", Map.of("en", MARK + "-CATEGORY")), 201));
		call(HttpMethod.GET, l.base() + "/resources?q=" + MARK, l.s5A(), null, 200);
		call(HttpMethod.GET, l.base() + "/resources/" + r, l.s5A(), null, 200);
		call(HttpMethod.POST, "/api/v1/moderation/reports", l.g5A(), body("targetType", "LIBRARY_RESOURCE", "targetId", r, "reasonCode", "COPYRIGHT",
				"details", MARK + "-DETAILS"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_id = ?", UUID.class, r);
		call(HttpMethod.GET, "/api/v1/moderation/cases/" + caseId + "/content", l.admin(), null, 200);
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", l.admin(), body("decision", "NO_ACTION", "reason", MARK + "-REASON explained at length"), 200);
		UUID second = shared(l, l.teacher5(), MARK + "-SECOND", rule("CLASS", "classId", l.class5A()));
		call(HttpMethod.POST, l.base() + "/resources/" + second + "/takedown", l.admin(), Map.of("reason", MARK + "-TAKEDOWN"), 200);
		call(HttpMethod.POST, l.base() + "/resources/" + second + "/reinstate", l.admin(), null, 200);
		call(HttpMethod.DELETE, l.base() + "/resources/" + second, l.teacher5(), null, 204);
		call(HttpMethod.DELETE, l.base() + "/categories/" + category, l.admin(), null, 204);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, l.schoolId());
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'library.%'", Integer.class, l.schoolId()))
			.isGreaterThanOrEqualTo(10);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(String.join("\n", events)).doesNotContain(MARK);
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, l.schoolId());
		assertThat(String.join("\n", notes)).doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the texts do exist where they belong
		assertThat(this.jdbc.queryForObject("select title from library_resources where id = ?", String.class, r)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select details from content_reports where case_id = ?", String.class, caseId)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select takedown_reason from library_resources where id = ?", String.class, second)).isNull();
	}

}
