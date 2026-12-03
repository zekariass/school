package com.nemaz.school.reportcards;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.NotificationFanoutSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Children's data rule for documents: a student's name, a comment, a conduct word, a subject and a verification token exist in
 * the tables that need them and in the PDF, and nowhere else: not in the audit log, the stored events, the notifications or the
 * application log, whatever happened (prepared, refused, signed, printed, verified, replaced, revoked).
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ReportCardNoTextLeakTest extends ReportCardTestSupport {

	@Test
	void namesCommentsMarksAndTokensStayOutOfAuditEventsNotificationsAndLogs(CapturedOutput output) throws Exception {
		Rc rc = school("rc-leak");
		G g = rc.g();
		this.jdbc.update("update users set given_name = 'CANARYNAME', family_name = 'CANARYFAMILY', display_name = 'CANARYNAME' where id = ?", g.a1());
		this.jdbc.update("update subjects set name = 'CANARYSUBJECT' where id = ?", g.maths());
		publishTerm(g, g.period1(), Map.of(g.a1(), 37, g.a2(), 90), Map.of(g.a1(), 71, g.a2(), 84));
		this.jdbc.update("update period_grades set teacher_comment = 'CANARYTEACHER' where student_id = ? and subject_id = ?", g.a1(), g.maths());
		this.jdbc.update("update period_results set homeroom_comment = 'CANARYHOMEROOM', conduct_label = 'CANARYCONDUCT' where student_id = ?", g.a1());

		JsonNode result = issueCards(g, g.admin(), false);
		UUID card = cardOf(result, g.a1());
		UUID transcript = prepareTranscript(g, g.a1(), g.admin());
		sign(g, transcript, g.admin(), 409);
		sign(g, transcript, rc.signer(), 200);
		byte[] pdf = pdf(transcript);
		String token = tokenOf(pdf);
		// sanity: the canaries are where they belong
		assertThat(textOf(pdf(card))).contains("CANARYNAME", "CANARYSUBJECT", "CANARYTEACHER", "CANARYHOMEROOM", "CANARYCONDUCT");
		perform(HttpMethod.GET, documents(g) + "/" + transcript + "/preview", g.admin(), null);
		perform(HttpMethod.GET, documents(g) + "/" + transcript + "/print-data", g.admin(), null);
		assertThat(mediaStatus(UUID.fromString(document(g, card).get("mediaId").asString()), g.gA1())).isEqualTo(200);
		verify(token);
		call(HttpMethod.POST, schoolUrl(g) + "/transcript-requests", g.studentA1(), map("purpose", "OTHER"), 201);
		issueCards(g, g.admin(), true);
		call(HttpMethod.POST, documents(g) + "/" + transcript + "/revoke", g.admin(), map("reasonCode", "CORRECTION"), 200);
		this.jdbc.update("update users set given_name = 'CANARYNAME 😀' where id = ?", g.a1());
		assertThat(failure(HttpMethod.POST, schoolUrl(g) + "/students/" + g.a1() + "/transcripts", g.admin(), map("purpose", "OTHER"), 422))
			.isEqualTo("reportcards.unprintable_text");
		NotificationFanoutSupport.awaitFanout(this.jdbc, g.schoolId(), "SCHOOL_DOCUMENT_ISSUED");

		List<String> canaries = List.of("CANARYNAME", "CANARYFAMILY", "CANARYSUBJECT", "CANARYTEACHER", "CANARYHOMEROOM", "CANARYCONDUCT", token);
		String audit = String.join("\n", this.jdbc.queryForList(
				"select action || ' ' || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ? and action like 'reportcards.%'",
				String.class, g.schoolId()));
		assertThat(audit).contains("reportcards.issue", "reportcards.prepare", "reportcards.revoke", "reportcards.preview", "reportcards.print_data");
		String events = String.join("\n", this.jdbc.queryForList(
				"select serialized_event from event_publication where position(?::text in serialized_event::text) > 0", String.class, g.schoolId().toString()));
		String notes = String.join("\n", this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ? and type_code = 'SCHOOL_DOCUMENT_ISSUED'",
				String.class, g.schoolId()));
		assertThat(notes).isNotBlank();
		String media = String.join("\n", this.jdbc.queryForList(
				"select coalesce(original_filename, '') || ' ' || object_key from media where school_id = ? and purpose = 'REPORT'", String.class, g.schoolId()));
		assertThat(media).isNotBlank();
		for (String canary : canaries) {
			assertThat(audit).as("audit contains " + canary).doesNotContain(canary);
			assertThat(events).as("events contain " + canary).doesNotContain(canary);
			assertThat(notes).as("notifications contain " + canary).doesNotContain(canary);
			assertThat(media).as("media rows contain " + canary).doesNotContain(canary);
			assertThat(output.getAll()).as("log contains " + canary).doesNotContain(canary);
		}
	}

}
