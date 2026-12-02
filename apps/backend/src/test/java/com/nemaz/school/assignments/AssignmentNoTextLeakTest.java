package com.nemaz.school.assignments;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.assignments.application.AssignmentMaintenance;
import com.nemaz.school.support.NotificationFanoutSupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * "Never in logs, events, audit or notifications": the text of assignments (titles, instructions, a child's work, the teacher's
 * feedback) exists in the assignment tables and nowhere else. The canary of each kind of text travels through every write.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AssignmentNoTextLeakTest extends AssignmentTestSupport {

	private static final List<String> CANARIES = List.of("CANARY-TITLE", "CANARY-INSTR", "CANARY-WORK", "CANARY-FEEDBACK", "CANARY-EDIT",
			"CANARY-GUARDIAN", "CANARY-REDO");

	@Autowired
	AssignmentMaintenance maintenance;

	@Test
	void assignmentTextIsNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		Pf p = fixture("leak");
		UUID a = assignment(p, "title", "CANARY-TITLE one", "instructions", "CANARY-INSTR one", "maxAttempts", 2);
		call(HttpMethod.PATCH, one(p, a), p.lead(), body("title", "CANARY-EDIT title", "instructions", "CANARY-EDIT instr"), 200);
		UUID photo = submissionPhoto(p.student1(), p.schoolId());
		UUID s1 = id(call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "textContent", "CANARY-WORK one",
				"mediaIds", List.of(photo), "mode", "DRAFT"), 201));
		call(HttpMethod.PATCH, submissions(p, a) + "/" + s1, p.student1(), body("textContent", "CANARY-WORK edited"), 200);
		call(HttpMethod.POST, submissions(p, a) + "/" + s1 + "/submit", p.student1(), null, 200);
		review(p, a, s1, p.lead(), "REQUEST_RESUBMISSION", "CANARY-FEEDBACK one", 200);
		start(p, a, p.student1(), null, "CANARY-REDO", "SUBMIT", 201);
		UUID s2 = id(start(p, a, p.guardian2(), p.s2(), "CANARY-GUARDIAN text", "SUBMIT", 201));
		review(p, a, s2, p.co(), "RETURN", "CANARY-FEEDBACK two", 200);
		call(HttpMethod.PUT, one(p, a) + "/students/" + p.s3() + "/mark", p.lead(), body("status", "MISSING"), 200);
		call(HttpMethod.POST, one(p, a) + "/close", p.lead(), null, 200);
		call(HttpMethod.POST, one(p, a) + "/archive", p.lead(), null, 200);
		UUID draft = assignment(p, "title", "CANARY-TITLE deleted", "mode", "DRAFT");
		call(HttpMethod.DELETE, one(p, draft), p.lead(), null, 204);
		this.maintenance.dueSoon();
		this.maintenance.publishScheduled();
		await().atMost(Duration.ofSeconds(30)).until(() -> this.jdbc.queryForObject(
				"select count(*) from event_publication where completion_date is null and event_type like '%.assignments.%'", Integer.class) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%");

		// sanity: the canaries do exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where text_content like '%CANARY-%' or feedback like '%CANARY-%'",
				Integer.class)).isGreaterThanOrEqualTo(3);
		assertThat(this.jdbc.queryForObject("select title from assignments where id = ?", String.class, a)).contains("CANARY-EDIT");
		// audit rows of the school: ids, statuses, counts
		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, p.schoolId());
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'assignment.%'", Integer.class, p.schoolId()))
			.isGreaterThan(12);
		assertThat(String.join("\n", audit)).doesNotContain("CANARY");
		// stored events
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication where event_type like 'com.nemaz.school.assignments.%'", String.class);
		assertThat(events).isNotEmpty();
		assertThat(String.join("\n", events)).doesNotContain("CANARY");
		// notifications of everybody involved
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, p.schoolId());
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain("CANARY");
		// the application log
		for (String canary : CANARIES) {
			assertThat(output.getAll()).as("log contains " + canary).doesNotContain(canary);
		}
	}

}
