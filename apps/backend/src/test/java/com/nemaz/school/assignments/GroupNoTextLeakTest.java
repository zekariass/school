package com.nemaz.school.assignments;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.assignments.application.AssignmentMaintenance;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * "Names, reasons and marks never in audit rows, events, notifications or logs" (plan M17c): group labels, the members' names, the
 * shared work, the feedback, the reason codes and the marks exist in the assignment tables and in the answers to the people who may
 * read them, and nowhere else. Marks are compared as values, never as substrings (ids and timestamps contain digits).
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GroupNoTextLeakTest extends GroupTestSupport {

	private static final List<String> TEXT_CANARIES = List.of("CANARY-GRP-LABEL", "CANARY-GRP-RENAMED", "Canarykidone", "Canarykidtwo", "CANARY-GRP-WORK",
			"CANARY-GRP-FEEDBACK", "CANARY-GRP-TITLE");

	private static final List<String> REASONS = List.of("SUPPORT_NEEDS", "ILLNESS", "TECHNICAL_PROBLEM");

	private static final BigDecimal GROUP_MARK = new BigDecimal("73.37");

	private static final BigDecimal ADJUSTED_MARK = new BigDecimal("41.13");

	@Autowired
	AssignmentMaintenance maintenance;

	@Test
	void namesReasonsAndMarksStayInTheAssignmentTables(CapturedOutput output) throws Exception {
		Pf p = fixture("gleak");
		Persona one = student(p, "Canarykidone");
		Persona two = student(p, "Canarykidtwo");
		UUID a = groupAssignment(p, "title", "CANARY-GRP-TITLE one", "maxAttempts", 2);
		UUID g = group(p, a, "CANARY-GRP-LABEL", one.userId(), two.userId());
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.lead(), body("name", "CANARY-GRP-RENAMED"), 200);
		JsonNode draft = start(p, a, one, null, "CANARY-GRP-WORK first", "DRAFT", 201);
		groupEdit(p, a, id(draft), two, "CANARY-GRP-WORK second", 0, 200);
		extendGroup(p, a, p.lead(), g, in(Duration.ofDays(6)), null, "SUPPORT_NEEDS", 200);
		extendGroup(p, a, p.lead(), g, in(Duration.ofDays(7)), null, "ILLNESS", 200);
		call(HttpMethod.POST, submissions(p, a) + "/" + id(draft) + "/submit", one, null, 200);
		review(p, a, id(draft), p.lead(), "RETURN", "CANARY-GRP-FEEDBACK", 200);
		call(HttpMethod.PUT, groupsUrl(p, a) + "/" + g + "/mark", p.lead(),
				body("score", GROUP_MARK, "adjustments", List.of(body("studentId", two.userId(), "score", ADJUSTED_MARK))), 200);
		call(HttpMethod.DELETE, groupsUrl(p, a) + "/" + g + "/mark", p.lead(), null, 204);
		call(HttpMethod.PUT, groupsUrl(p, a) + "/" + g + "/mark", p.lead(),
				body("score", GROUP_MARK, "adjustments", List.of(body("studentId", two.userId(), "score", ADJUSTED_MARK))), 200);
		// a student's own extension, taken back again
		UUID solo = assignment(p, "title", "CANARY-GRP-TITLE solo");
		JsonNode ext = extendStudent(p, solo, p.lead(), one.userId(), in(Duration.ofDays(6)), null, "TECHNICAL_PROBLEM", 200);
		call(HttpMethod.DELETE, extensionsUrl(p, solo) + "/" + ext.get("id").asString(), p.lead(), null, 204);
		UUID gone = group(p, a, "CANARY-GRP-LABEL empty");
		call(HttpMethod.DELETE, groupsUrl(p, a) + "/" + gone, p.lead(), null, 204);
		this.maintenance.dueSoon();
		await().atMost(Duration.ofSeconds(30)).until(() -> this.jdbc.queryForObject("""
				select count(*) from event_publication where completion_date is null and event_type like '%.assignments.%'
				  and position(?::text in serialized_event::text) > 0""", Integer.class, p.schoolId().toString()) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%");

		// sanity: the canaries do exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_groups where name = 'CANARY-GRP-RENAMED'", Integer.class)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select score from assignment_group_marks where group_id = ?", BigDecimal.class, g)).isEqualByComparingTo(GROUP_MARK);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || ' ' || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, p.schoolId());
		assertThat(this.jdbc.queryForList("select distinct action from audit_logs where school_id = ?", String.class, p.schoolId()))
			.contains("assignment.group.create", "assignment.group.update", "assignment.group.delete", "assignment.group.mark", "assignment.group.unmark",
					"assignment.extension.set", "assignment.extension.remove");
		List<String> events = this.jdbc.queryForList(
				"select serialized_event::text from event_publication where event_type like 'com.nemaz.school.assignments.%' and position(?::text in serialized_event::text) > 0",
				String.class, p.schoolId().toString());
		assertThat(events).isNotEmpty();
		List<String> notes = this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?", String.class,
				p.schoolId());
		assertThat(notes).isNotEmpty();
		for (List<String> where : List.of(audit, events, notes)) {
			String all = String.join("\n", where);
			TEXT_CANARIES.forEach((c) -> assertThat(all).doesNotContain(c));
			REASONS.forEach((c) -> assertThat(all).doesNotContain(c));
		}
		// marks: no value equal to a mark anywhere in an audit row or an event
		for (String raw : this.jdbc.queryForList("select metadata::text from audit_logs where school_id = ? and metadata is not null", String.class, p.schoolId())) {
			assertNoMark(this.json.readTree(raw));
		}
		for (String raw : events) {
			assertNoMark(this.json.readTree(raw));
		}
		TEXT_CANARIES.forEach((c) -> assertThat(output.getAll()).as("log contains " + c).doesNotContain(c));
		REASONS.forEach((c) -> assertThat(output.getAll()).as("log contains " + c).doesNotContain(c));
	}

	private static void assertNoMark(JsonNode node) {
		if (node.isNumber()) {
			assertThat(node.decimalValue()).isNotEqualByComparingTo(GROUP_MARK).isNotEqualByComparingTo(ADJUSTED_MARK);
		}
		else if (node.isString()) {
			assertThat(node.asString()).isNotEqualTo(GROUP_MARK.toPlainString()).isNotEqualTo(ADJUSTED_MARK.toPlainString());
		}
		else {
			node.forEach(GroupNoTextLeakTest::assertNoMark);
		}
	}

}
