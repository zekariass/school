package com.nemaz.school.assignments;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.assignments.application.AssignmentMaintenance;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Notifications (generic texts, idempotent, to the right people only) and the ASSIGNMENT calendar source (R-17). */
@IntegrationTest
class AssignmentNotifyAndCalendarTest extends AssignmentTestSupport {

	@Autowired
	AssignmentMaintenance maintenance;

	/** Waits until the listeners of the assignment events that name {@code id}, and the fan-out of the school's notifications, are through. */
	private void settle(Pf p, UUID id) {
		await("assignment events of " + id).atMost(Duration.ofSeconds(30))
			.pollInterval(Duration.ofMillis(50))
			.until(() -> this.jdbc.queryForObject("""
					select count(*) from event_publication where completion_date is null and event_type like '%.assignments.%'
					  and position(?::text in serialized_event::text) > 0""", Integer.class, id.toString()) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%ASSIGNMENT%");
	}

	private List<String> inbox(UUID user, String type) {
		return this.jdbc.queryForList("select title || ' | ' || coalesce(body, '') || ' | ' || coalesce(data::text, '') from notifications where user_id = ? and type_code = ?",
				String.class, user, type);
	}

	@Test
	void publishingTellsTheAddressedStudentsAndTheirGuardiansOnceInGenericWords() throws Exception {
		Pf p = fixture("not-new");
		UUID a = assignment(p, "title", "SECRET-TITLE", "instructions", "SECRET-INSTRUCTIONS");
		settle(p, a);
		for (Persona told : List.of(p.student1(), p.student2(), p.student3(), p.guardian1(), p.guardian2())) {
			List<String> mail = inbox(told.userId(), "NEW_ASSIGNMENT");
			assertThat(mail).as(told.name()).hasSize(1);
			assertThat(mail.getFirst()).doesNotContain("SECRET").doesNotContain("Abel").doesNotContain("Fractions").contains("/assignments/" + a);
		}
		for (Persona silent : List.of(p.restricted(), p.revoked(), p.pending(), p.lead(), p.co(), p.otherStudent(), p.otherGuardian(), p.withdrawnStudent(),
				p.formerClassStudent(), p.adminB())) {
			assertThat(inbox(silent.userId(), "NEW_ASSIGNMENT")).as(silent.name()).isEmpty();
		}
		// a guardian who switched notifications off on the link is not told
		UUID some = assignment(p, "targetStudentIds", List.of(p.s1()), "mode", "DRAFT");
		this.jdbc.update("update student_guardians set can_receive_notifications = false where guardian_id = ? and student_id = ?", p.guardian1().userId(), p.s1());
		call(HttpMethod.POST, one(p, some) + "/publish", p.lead(), null, 200);
		settle(p, some);
		assertThat(inbox(p.student1().userId(), "NEW_ASSIGNMENT")).hasSize(2);
		assertThat(inbox(p.guardian1().userId(), "NEW_ASSIGNMENT")).hasSize(1);
		assertThat(inbox(p.student2().userId(), "NEW_ASSIGNMENT")).hasSize(1);
		assertThat(inbox(p.guardian2().userId(), "NEW_ASSIGNMENT")).hasSize(1);
	}

	@Test
	void aReturnedSubmissionTellsTheStudentAndTheirGuardiansNeverTheFeedback() throws Exception {
		Pf p = fixture("not-ret");
		UUID a = assignment(p, "maxAttempts", 2);
		UUID s = id(submitText(p, a, p.student1(), "my work"));
		UUID other = id(submitText(p, a, p.student2(), "other work"));
		review(p, a, s, p.lead(), "RETURN", "SECRET-FEEDBACK", 200);
		settle(p, s);
		for (Persona told : List.of(p.student1(), p.guardian1())) {
			List<String> mail = inbox(told.userId(), "ASSIGNMENT_RETURNED");
			assertThat(mail).as(told.name()).hasSize(1);
			assertThat(mail.getFirst()).doesNotContain("SECRET");
		}
		for (Persona silent : List.of(p.student2(), p.guardian2(), p.restricted(), p.revoked(), p.lead())) {
			assertThat(inbox(silent.userId(), "ASSIGNMENT_RETURNED")).as(silent.name()).isEmpty();
		}
		// a request for a resubmission reads the same, to the other child's people
		review(p, a, other, p.lead(), "REQUEST_RESUBMISSION", "SECRET-FEEDBACK two", 200);
		settle(p, other);
		for (Persona told : List.of(p.student2(), p.guardian2())) {
			List<String> mail = inbox(told.userId(), "ASSIGNMENT_RETURNED");
			assertThat(mail).as(told.name()).hasSize(1);
			assertThat(mail.getFirst()).doesNotContain("SECRET");
		}
		assertThat(inbox(p.student1().userId(), "ASSIGNMENT_RETURNED")).hasSize(1);
	}

	@Test
	void theDueSoonReminderGoesOnceToThoseWhoOweWork() throws Exception {
		Pf p = fixture("not-due");
		UUID a = assignment(p, "dueAt", in(Duration.ofDays(3)).toString());
		UUID late = assignment(p, "dueAt", in(Duration.ofHours(10)).toString()); // published less than a day before: told already
		submitText(p, a, p.student1(), "done early");
		call(HttpMethod.PUT, one(p, a) + "/students/" + p.s3() + "/mark", p.lead(), body("status", "EXCUSED"), 200);
		settle(p, a);
		assertThat(this.maintenance.dueSoon()).isZero(); // not yet within a day
		this.clock.advance(Duration.ofHours(55)); // 17 hours before the first deadline
		int reminded = this.maintenance.dueSoon();
		assertThat(reminded).isGreaterThanOrEqualTo(1);
		settle(p, a);
		assertThat(this.jdbc.queryForObject("select due_soon_notified_at is not null from assignments where id = ?", Boolean.class, a)).isTrue();
		assertThat(this.jdbc.queryForObject("select due_soon_notified_at is null from assignments where id = ?", Boolean.class, late)).isTrue();
		// those who owe work, and their guardians; not the one who handed in, not the one who was excused
		for (Persona told : List.of(p.student2(), p.guardian2())) {
			List<String> mail = inbox(told.userId(), "ASSIGNMENT_DUE_SOON");
			assertThat(mail).as(told.name()).hasSize(1);
			assertThat(mail.getFirst()).doesNotContain("Fractions");
		}
		for (Persona silent : List.of(p.student1(), p.guardian1(), p.student3(), p.restricted(), p.lead())) {
			assertThat(inbox(silent.userId(), "ASSIGNMENT_DUE_SOON")).as(silent.name()).isEmpty();
		}
		// once, whatever the number of runs
		assertThat(this.maintenance.dueSoon()).isZero();
		settle(p, a);
		assertThat(inbox(p.student2().userId(), "ASSIGNMENT_DUE_SOON")).hasSize(1);
	}

	// --- the calendar ------------------------------------------------------------------------------

	private List<JsonNode> calendar(Persona who, String query) throws Exception {
		String from = this.clock.instant().minus(Duration.ofDays(1)).toString();
		String to = this.clock.instant().plus(Duration.ofDays(20)).toString();
		JsonNode page = get("/api/v1/calendar?from=" + from + "&to=" + to + "&sources=ASSIGNMENT" + query, who);
		List<JsonNode> items = new ArrayList<>();
		page.get("items").forEach(items::add);
		return items;
	}

	private List<String> ids(List<JsonNode> items) {
		return items.stream().map((i) -> i.get("id").asString()).toList();
	}

	@Test
	void dueDatesAreACalendarSourceForTheAddressedTheirGuardiansAndTheTeachers() throws Exception {
		Pf p = fixture("cal");
		Instant due = in(Duration.ofDays(3));
		UUID a = assignment(p, "title", "Due thing", "dueAt", due.toString(), "assignmentType", "PROJECT");
		UUID forS1 = assignment(p, "title", "Only Abel", "targetStudentIds", List.of(p.s1()));
		UUID draft = assignment(p, "mode", "DRAFT");
		UUID scheduled = assignment(p, "publishAt", in(Duration.ofDays(1)).toString());
		UUID noDue = assignment(p, "dueAt", null);
		String mine = "ASSIGNMENT:" + a;
		String only = "ASSIGNMENT:" + forS1;
		for (Persona reader : List.of(p.student1(), p.guardian1())) {
			assertThat(ids(calendar(reader, ""))).as(reader.name()).containsExactlyInAnyOrder(mine, only);
		}
		for (Persona reader : List.of(p.student2(), p.guardian2())) {
			assertThat(ids(calendar(reader, ""))).as(reader.name()).containsExactly(mine);
		}
		// the teachers who teach the class see the published ones (not the draft: drafts are the reviewers' to see in the list), the manager too
		for (Persona teacher : List.of(p.lead(), p.assistant(), p.admin())) {
			List<String> got = ids(calendar(teacher, ""));
			assertThat(got).as(teacher.name()).contains(mine, only).doesNotContain("ASSIGNMENT:" + draft, "ASSIGNMENT:" + scheduled, "ASSIGNMENT:" + noDue);
		}
		// nobody else
		for (Persona none : List.of(p.otherTeacher(), p.otherStudent(), p.adminB(), p.studentB(), p.withdrawnStudent(), p.formerClassStudent())) {
			assertThat(ids(calendar(none, ""))).as(none.name()).isEmpty();
		}
		// what the item carries: a due moment in the school's zone, the title, the class
		JsonNode item = calendar(p.student2(), "").getFirst();
		assertThat(item.get("source").asString()).isEqualTo("ASSIGNMENT");
		assertThat(item.get("kind").asString()).isEqualTo("PROJECT");
		assertThat(item.get("title").asString()).isEqualTo("Due thing");
		assertThat(item.get("description").asString()).isEqualTo("1A");
		assertThat(Instant.parse(item.get("startAt").asString())).isEqualTo(Instant.parse(item.get("endAt").asString()));
		assertThat(Duration.between(Instant.parse(item.get("startAt").asString()), due).abs()).isLessThan(Duration.ofSeconds(1));
		assertThat(item.get("allDay").asBoolean()).isFalse();
		assertThat(item.get("timeZone").asString()).isNotBlank();
		// a guardian narrows the view to one child: that child's addressed assignments only
		assertThat(ids(calendar(p.guardian1(), "&studentId=" + p.s1()))).containsExactlyInAnyOrder(mine, only);
		// the link must still allow academics
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ? and student_id = ?", p.guardian2().userId(), p.s2());
		assertThat(ids(calendar(p.guardian2(), ""))).isEmpty();
		// a closed assignment keeps its due date, an archived one leaves the children's calendar
		call(HttpMethod.POST, one(p, a) + "/close", p.lead(), null, 200);
		assertThat(ids(calendar(p.student2(), ""))).containsExactly(mine);
		call(HttpMethod.POST, one(p, a) + "/archive", p.lead(), null, 200);
		assertThat(ids(calendar(p.student2(), ""))).isEmpty();
		// a school without the feature contributes nothing; the other sources are untouched
		Pf off = pf("cal-off");
		assertThat(ids(calendar(off.student1(), ""))).isEmpty();
	}

}
