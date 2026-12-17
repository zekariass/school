package com.nemaz.school.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.messaging.application.TutorInquiryModels;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/**
 * Messaging_Rules R14.10 and R11.3 for the tutor inquiry: the text of a message, the subject a family typed and a family's name exist in
 * their own tables and nowhere else: not in the audit log, the stored events, the notifications, the pushes, the realtime doorbell or
 * the application log.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TutorInquiryNoTextLeakTest extends TutorInquiryTestSupport {

	@Test
	void messageTextIsNeverInAuditEventsNotificationsPushesOrLogs(CapturedOutput output) throws Exception {
		Persona tutor = listedTutor("leak-tutor");
		Persona family = adult("leak-family-TUTORCANARYNAME");
		String tutorToken = device(tutor);
		String familyToken = device(family);
		UUID inquiry = inquire(family, tutor, "TUTORCANARY-FIRST call me on 0911 22 33 44");
		sendTo(tutor, inquiry, "TUTORCANARY-REPLY write to tutor@example.org", 201);
		sendTo(family, inquiry, "TUTORCANARY-SECOND thank you", 201);
		UUID message = this.jdbc.queryForObject("select id from messages where conversation_id = ? order by seq desc limit 1", UUID.class,
				conversationOf(inquiry));
		call(HttpMethod.POST, "/api/v1/moderation/reports", tutor, body("targetType", "MESSAGE", "targetId", message, "reasonCode", "OTHER", "details",
				"TUTORCANARY-DETAILS of the report"), 201);
		call(HttpMethod.POST, API + "/" + inquiry + "/close", family, null, 200);
		call(HttpMethod.POST, API + "/" + inquiry + "/block", tutor, null, 201);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject(
				"select count(*) from messages where notified_at is null and seq is not null and conversation_id = ?", Integer.class,
				conversationOf(inquiry))).isZero());
		// the audit log: ids, codes and counts only
		assertThat(this.jdbc.queryForObject("""
				select count(*) from audit_logs where metadata::text like '%TUTORCANARY%' or changes::text like '%TUTORCANARY%'""", Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutor_inquiry.%'", Integer.class)).isGreaterThanOrEqualTo(3);
		// the stored events
		assertThat(this.jdbc.queryForObject("select count(*) from event_publication where serialized_event like '%TUTORCANARY%'", Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from event_publication where serialized_event like '%" + inquiry + "%'", Integer.class))
			.isGreaterThan(0);
		// notifications and pushes: generic texts
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where title like '%TUTORCANARY%' or body like '%TUTORCANARY%' or data::text like '%TUTORCANARY%'",
				Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("""
				select count(*) from notifications where user_id in (?, ?)
				   and (title like '%leak-%' or body like '%leak-%' or body like '%Maths%' or body like '%PARENT%' or body like '%SECONDARY%')""",
				Integer.class, tutor.userId(), family.userId())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where type_code like 'TUTOR_INQUIRY_%' and user_id in (?, ?)",
				Integer.class, tutor.userId(), family.userId())).isGreaterThanOrEqualTo(2);
		for (var push : this.pushes.sent()) {
			assertThat(push.toString()).doesNotContain("TUTORCANARY").doesNotContain("leak-");
		}
		assertThat(this.pushes.sentTo(tutorToken).size() + this.pushes.sentTo(familyToken).size()).isGreaterThan(0);
		// the log
		assertThat(output.getAll()).doesNotContain("TUTORCANARY");
	}

	@Test
	void requestObjectsAreRedactedInLogs() {
		assertThat(new TutorInquiryModels.StartRequest(UUID.randomUUID(), TutorInquiryModels.InquirerRole.PARENT, TutorInquiryModels.AgeBand.PRIMARY,
				"TUTORCANARY-SUBJECT", "TUTORCANARY-BODY", UUID.randomUUID(), UUID.randomUUID()).toString()).doesNotContain("TUTORCANARY");
		assertThat(new TutorInquiryModels.SendRequest("TUTORCANARY-BODY", UUID.randomUUID()).toString()).doesNotContain("TUTORCANARY");
		assertThat(new TutorInquiryModels.CaseReadRequest(UUID.randomUUID(), "TUTORCANARY-REASON", null, null).toString()).doesNotContain("TUTORCANARY");
		assertThat(new TutorInquiryModels.MessageView(UUID.randomUUID(), true, "TUTOR", "TUTORCANARY-BODY", "SENT", java.time.Instant.now(), false,
				java.util.List.of(), null).toString()).doesNotContain("TUTORCANARY");
	}

}
