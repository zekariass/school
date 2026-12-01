package com.nemaz.school.communications;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * U-27 (docs/Safeguarding_Rules.md S1.1, S2.4, S3): an announcement is a reportable target. One test per rule: who may report (only
 * a person it reached or that the audience rule lets read it, with the same live checks as the inbox), what HIDE does to every read
 * path (inbox, the school's list, the single read, the unread count, delivery, the inbox rows that carry its title), what the author
 * and the moderators still get, and that nothing is announced about the take-down.
 */
@IntegrationTest
class AnnouncementModerationTest extends CommunicationsTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private static final String CASES = "/api/v1/moderation/cases/";

	private static final String REASON = "Reviewed by the moderator, see the school rules";

	private static final String INBOX = "/api/v1/me/announcements";

	private JsonNode report(Persona who, UUID announcement, String reason, int status) throws Exception {
		return call(HttpMethod.POST, REPORTS, who,
				java.util.Map.of("targetType", "ANNOUNCEMENT", "targetId", announcement, "reasonCode", reason), status);
	}

	private UUID caseOf(UUID announcement) {
		return this.jdbc.queryForObject("select id from moderation_cases where target_type = 'ANNOUNCEMENT' and target_id = ? order by created_at desc limit 1",
				UUID.class, announcement);
	}

	private JsonNode decide(Persona who, UUID caseId, String decision, int status) throws Exception {
		return call(HttpMethod.POST, CASES + caseId + "/decision", who, java.util.Map.of("decision", decision, "reason", REASON), status);
	}

	/** An announcement of the lead of 1A to the guardians of the class, delivered. */
	private UUID classAnnouncement(Comms c, String title) throws Exception {
		UUID id = publishNow(c, c.lead1A(), title, classAudience(c.class1A()));
		awaitDelivered(id);
		return id;
	}

	private int single(Comms c, UUID id, Persona who) throws Exception {
		return statusOf(HttpMethod.GET, c.api() + "/" + id, who, null);
	}

	private int nonModerationNotifications(Comms c) {
		return this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and type_code not in ('REPORT_ACKNOWLEDGED', 'REPORT_REVIEWED')",
				Integer.class, c.schoolId());
	}

	// --- S1.1: who may report ---------------------------------------------------------------------------------------

	@Test
	void onlyAPersonTheAnnouncementReachedOrTheAudienceRuleLetsReadItMayReportIt() throws Exception {
		Comms c = comms("u27-an-who");
		UUID id = classAnnouncement(c, "Notice for the class");
		// the recipients, and a guardian linked to a child of the class AFTER it was published (the school's list shows it to them)
		Persona late = this.personas.newUser("u27-an-late");
		this.personas.linkGuardian(c.a2(), late.userId(), "ACTIVE", false);
		assertThat(single(c, id, late)).isEqualTo(200);
		for (Persona who : List.of(c.gA1(), c.gSib(), late)) {
			report(who, id, "INAPPROPRIATE", 201);
		}
		// everybody else gets the generic 404, exactly as the announcement itself would answer
		Persona stranger = this.personas.newUser("u27-an-stranger");
		List<Persona> nobody = List.of(c.gPending(), c.gRestricted(), c.gRevoked(), c.gA3(), c.gB1(), c.gX(), c.student1(), c.co1A(),
				c.subject1A(), c.assistant1A(), c.lead1B(), c.lead2A(), stranger, c.admin());
		for (Persona who : nobody) {
			JsonNode problem = report(who, id, "OTHER", 404);
			assertThat(code(problem)).as(who.name()).isEqualTo("moderation.target_not_found");
		}
		// another school's administrator and member
		Comms other = comms("u27-an-other");
		assertThat(code(report(other.admin(), id, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(other.gA1(), id, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		// the author cannot report their own announcement
		assertThat(code(report(c.lead1A(), id, "OTHER", 409))).isEqualTo("moderation.cannot_report_own");
		// anonymous callers and unknown ids
		assertThat(statusOf(HttpMethod.POST, REPORTS, null, java.util.Map.of("targetType", "ANNOUNCEMENT", "targetId", id, "reasonCode", "OTHER")))
			.isEqualTo(401);
		assertThat(code(report(c.gA1(), UUID.randomUUID(), "OTHER", 404))).isEqualTo("moderation.target_not_found");
		// one case, three reporters, about the author
		assertThat(this.jdbc.queryForMap("select report_count, subject_user_id, queue from moderation_cases where target_id = ?", id))
			.containsEntry("report_count", 3)
			.containsEntry("subject_user_id", c.lead1A().userId())
			.containsEntry("queue", "SCHOOL");
	}

	@Test
	void aGuardianWhoLostTheLinkCanNoLongerReportWhatTheyOnceReceived() throws Exception {
		Comms c = comms("u27-an-lost");
		UUID id = classAnnouncement(c, "Notice that reached a guardian");
		assertThat(recipients(id)).contains(c.gA1().userId());
		// the link is revoked, then restricted: the live checks of the inbox apply, a snapshot row alone grants nothing
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where guardian_id = ?", c.gA1().userId());
		assertThat(code(report(c.gA1(), id, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		this.jdbc.update("update student_guardians set status = 'ACTIVE', revoked_at = null, custody_restricted = true, restriction_note = 'Court order (fixture)' where guardian_id = ?",
				c.gA1().userId());
		assertThat(code(report(c.gA1(), id, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		this.jdbc.update("update student_guardians set custody_restricted = false, restriction_note = null where guardian_id = ?", c.gA1().userId());
		report(c.gA1(), id, "OTHER", 201);
	}

	@Test
	void aStudentCanReportAnAdultsAnnouncementOnlyWhenTheSchoolAddressesStudentsAndItStartsHigh() throws Exception {
		Comms c = comms("u27-an-student");
		UUID closed = classAnnouncement(c, "Notice for guardians only");
		assertThat(code(report(c.student1(), closed, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		setting(c.schoolId(), "announcements.students_enabled", true);
		UUID addressed = publishNow(c, c.lead1A(), "Notice for the class and its students", classAudience(c.class1A(), "GUARDIAN", "STUDENT"));
		awaitDelivered(addressed);
		report(c.student1(), addressed, "SAFETY_CONCERN", 201);
		assertThat(this.jdbc.queryForObject("select priority from moderation_cases where target_id = ?", String.class, addressed)).isEqualTo("HIGH");
		// the first announcement is still not addressed to students
		assertThat(code(report(c.student1(), closed, "OTHER", 404))).isEqualTo("moderation.target_not_found");
	}

	@Test
	void draftsScheduledAndWithdrawnAnnouncementsAreNotReportable() throws Exception {
		Comms c = comms("u27-an-state");
		JsonNode draft = call(HttpMethod.POST, c.api(), c.lead1A(), announcement("Draft", "Body", classAudience(c.class1A())), 201);
		UUID draftId = UUID.fromString(draft.get("id").asString());
		assertThat(code(report(c.gA1(), draftId, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(c.lead1A(), draftId, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		UUID id = classAnnouncement(c, "To be withdrawn");
		call(HttpMethod.POST, c.api() + "/" + id + "/withdraw", c.lead1A(), java.util.Map.of("reason", "Sent by mistake"), 200);
		assertThat(code(report(c.gA1(), id, "OTHER", 404))).isEqualTo("moderation.target_not_found");
	}

	@Test
	void theAnnouncementSaysWhetherTheCallerMayReportIt() throws Exception {
		Comms c = comms("u27-an-flag");
		UUID id = classAnnouncement(c, "Flag notice");
		assertThat(get(c.api() + "/" + id, c.gA1()).get("can").get("canReport").asBoolean()).isTrue();
		assertThat(get(c.api() + "/" + id, c.lead1A()).get("can").get("canReport").asBoolean()).isFalse();
		// a manager reads everything of the school but reports only as a member of the audience
		assertThat(get(c.api() + "/" + id, c.admin()).get("can").get("canReport").asBoolean()).isFalse();
	}

	// --- S2.4: HIDE on every read path ------------------------------------------------------------------------------

	@Test
	void hideTakesTheAnnouncementOutOfEveryReadPathExceptForItsAuthorAndRestoreBringsItBack() throws Exception {
		Comms c = comms("u27-an-hide");
		UUID id = classAnnouncement(c, "A notice to hide");
		UUID other = classAnnouncement(c, "A notice that stays");
		// before: recipients and the manager read it, the inbox rows exist and are unread
		for (Persona who : List.of(c.gA1(), c.gSib(), c.admin(), c.lead1A())) {
			assertThat(single(c, id, who)).as("before: " + who.name()).isEqualTo(200);
		}
		assertThat(idsOf(get(INBOX, c.gA1()))).contains(id.toString(), other.toString());
		int rows = inboxOf(c.gA1().userId(), "ANNOUNCEMENT_PUBLISHED").size();
		assertThat(rows).isEqualTo(2);
		int unreadBefore = get(INBOX + "/summary", c.gA1()).get("unread").asInt();

		report(c.gA1(), id, "INAPPROPRIATE", 201);
		UUID caseId = caseOf(id);
		// reported: held, still shown; a report alone takes nothing down
		assertThat(this.jdbc.queryForMap("select moderation_case_id, moderation_hidden_at from announcements where id = ?", id))
			.containsEntry("moderation_case_id", caseId)
			.containsEntry("moderation_hidden_at", null);
		assertThat(single(c, id, c.gSib())).isEqualTo(200);
		int notified = nonModerationNotifications(c);
		decide(c.admin(), caseId, "HIDE", 200);
		// nothing is announced about the take-down: no notification of any kind to the author, the recipients or anybody
		assertThat(nonModerationNotifications(c)).isEqualTo(notified);

		for (Persona who : List.of(c.gA1(), c.gSib(), c.admin())) {
			assertThat(single(c, id, who)).as("single read, hidden: " + who.name()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.POST, c.api() + "/" + id + "/read", who, null)).as("read mark: " + who.name()).isEqualTo(404);
			assertThat(idsOf(get(INBOX, who))).as("inbox: " + who.name()).doesNotContain(id.toString());
			assertThat(idsOf(get(c.api(), who))).as("school list: " + who.name()).doesNotContain(id.toString());
		}
		assertThat(idsOf(get(c.api() + "/authored", c.admin()))).doesNotContain(id.toString()).contains(other.toString());
		assertThat(idsOf(get(INBOX, c.gA1()))).contains(other.toString());
		assertThat(get(INBOX + "/summary", c.gA1()).get("unread").asInt()).isEqualTo(unreadBefore - 1);
		// the managers cannot reach it through the author's endpoints either
		for (String suffix : List.of("/revisions", "/report", "/report/recipients")) {
			assertThat(statusOf(HttpMethod.GET, c.api() + "/" + id + suffix, c.admin(), null)).as(suffix).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.POST, c.api() + "/" + id + "/withdraw", c.admin(), java.util.Map.of())).isEqualTo(404);
		// the inbox rows that carried its title left every inbox, the other announcement's rows did not
		assertThat(inboxOf(c.gA1().userId(), "ANNOUNCEMENT_PUBLISHED")).hasSize(2);
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and source_id = ? and archived_at is null",
				Integer.class, c.gA1().userId(), id)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and source_id = ? and archived_at is null",
				Integer.class, c.gA1().userId(), other)).isEqualTo(1);
		// the author still reads it, lists it and sees what it is, but can do nothing with it
		JsonNode own = get(c.api() + "/" + id, c.lead1A());
		assertThat(own.get("title").asString()).isEqualTo("A notice to hide");
		JsonNode can = own.get("can");
		for (String field : List.of("edit", "publish", "schedule", "withdraw", "delete", "viewReport", "remind", "canReport")) {
			assertThat(can.get(field).asBoolean()).as(field).isFalse();
		}
		assertThat(idsOf(get(c.api() + "/authored", c.lead1A()))).contains(id.toString());
		assertThat(idsOf(get(c.api(), c.lead1A()))).contains(id.toString());
		assertThat(code(call(HttpMethod.PATCH, c.api() + "/" + id, c.lead1A(), java.util.Map.of("title", "Edited"), 409))).isEqualTo("moderation.content_held");
		assertThat(code(call(HttpMethod.POST, c.api() + "/" + id + "/withdraw", c.lead1A(), java.util.Map.of(), 409))).isEqualTo("moderation.content_held");
		assertThat(this.jdbc.queryForObject("select title from announcements where id = ?", String.class, id)).isEqualTo("A notice to hide");
		// nobody can report it again
		assertThat(code(report(c.gSib(), id, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		// the moderators read the original through the case
		Persona lead = this.personas.safeguardingLead(c.schoolId(), "u27-an-hide-lead");
		JsonNode content = call(HttpMethod.GET, CASES + caseId + "/content", lead, null, 200);
		JsonNode first = content.get("items").get(0);
		assertThat(first.get("type").asString()).isEqualTo("ANNOUNCEMENT");
		assertThat(first.get("text").asString()).contains("A notice to hide", "Body of A notice to hide");
		assertThat(first.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(first.get("authorId").asString()).isEqualTo(c.lead1A().userId().toString());

		// the case restores it: reading is back everywhere, what was cancelled does not come back
		call(HttpMethod.POST, CASES + caseId + "/restore", c.admin(), java.util.Map.of("reason", "The notice was fine after all, restoring it"), 200);
		for (Persona who : List.of(c.gA1(), c.gSib(), c.admin(), c.lead1A())) {
			assertThat(single(c, id, who)).as("restored: " + who.name()).isEqualTo(200);
		}
		assertThat(idsOf(get(INBOX, c.gA1()))).contains(id.toString());
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and source_id = ? and archived_at is null",
				Integer.class, c.gA1().userId(), id)).isZero();
	}

	@Test
	void aTakenDownAnnouncementIsNotDeliveredFurtherAndItsPendingPushEmailAndSmsStop() throws Exception {
		Comms c = comms("u27-an-delivery");
		UUID id = classAnnouncement(c, "Half delivered notice");
		// a recipient who has not been told yet, and an email that has not been sent yet
		this.jdbc.update("update announcement_recipients set notified_at = null, notification_id = null where announcement_id = ? and user_id = ?",
				id, c.gSib().userId());
		this.jdbc.update("update announcement_recipients set email_status = 'PENDING', channels_not_before = now() + interval '1 hour' where announcement_id = ? and user_id = ?",
				id, c.gA1().userId());
		this.jdbc.update("update announcements set delivery_completed_at = null where id = ?", id);
		report(c.gA1(), id, "INAPPROPRIATE", 201);
		decide(c.admin(), caseOf(id), "HIDE", 200);
		assertThat(this.delivery.deliver(id)).isZero();
		assertThat(this.jdbc.queryForObject("select notified_at is null from announcement_recipients where announcement_id = ? and user_id = ?",
				Boolean.class, id, c.gSib().userId())).isTrue();
		assertThat(this.jdbc.queryForMap("select email_status, email_reason from announcement_recipients where announcement_id = ? and user_id = ?",
				id, c.gA1().userId())).containsEntry("email_status", "SKIPPED").containsEntry("email_reason", "MODERATION");
		// the row they already had is out of their inbox, and nothing new was written for them
		List<java.util.Map<String, Object>> rows = inboxOf(c.gSib().userId(), "ANNOUNCEMENT_PUBLISHED");
		assertThat(rows).hasSize(1);
		assertThat(rows.getFirst().get("archived_at")).isNotNull();
		// a notice (a reminder or an update) of a taken-down announcement tells nobody
		assertThat(this.maintenance.resumeDeliveries()).isNotNegative();
		assertThat(inboxOf(c.gSib().userId(), "ANNOUNCEMENT_PUBLISHED")).hasSize(1);
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and archived_at is null and source_id = ?",
				Integer.class, c.gSib().userId(), id)).isZero();
	}

	@Test
	void aRemovalIsNotReversibleByTheCaseAndTheAnnouncementStaysHidden() throws Exception {
		Comms c = comms("u27-an-remove");
		UUID id = classAnnouncement(c, "A notice to remove");
		report(c.gA1(), id, "SAFETY_CONCERN", 201);
		UUID caseId = caseOf(id);
		decide(c.admin(), caseId, "REMOVE", 200);
		assertThat(single(c, id, c.gA1())).isEqualTo(404);
		assertThat(single(c, id, c.lead1A())).isEqualTo(200);
		assertThat(code(call(HttpMethod.POST, CASES + caseId + "/restore", c.admin(), java.util.Map.of("reason", "Trying to restore a removal"), 409)))
			.isEqualTo("moderation.removal_not_reversible");
		assertThat(single(c, id, c.gA1())).isEqualTo(404);
		assertThat(this.jdbc.queryForObject("select body from announcements where id = ?", String.class, id)).isEqualTo("Body of A notice to remove");
		assertThat(this.jdbc.queryForObject("select count(*) from announcement_recipients where announcement_id = ?", Integer.class, id)).isGreaterThan(0);
	}

	@Test
	void aHiddenAnnouncementCannotBeAcknowledgedOrRemindedAndNobodyReadsItsReport() throws Exception {
		Comms c = comms("u27-an-ack");
		JsonNode created = call(HttpMethod.POST, c.api(), c.lead1A(),
				with(announcement("Please confirm", "Body of confirm", classAudience(c.class1A())), "mode", "PUBLISH", "type", "IMPORTANT",
						"requiresAcknowledgement", true),
				201);
		UUID id = UUID.fromString(created.get("id").asString());
		awaitDelivered(id);
		report(c.gA1(), id, "OTHER", 201);
		decide(c.admin(), caseOf(id), "HIDE", 200);
		assertThat(statusOf(HttpMethod.POST, c.api() + "/" + id + "/acknowledge", c.gA1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, c.api() + "/" + id + "/acknowledge", c.gSib(), null)).isEqualTo(404);
		assertThat(code(call(HttpMethod.POST, c.api() + "/" + id + "/remind", c.lead1A(), null, 409))).isEqualTo("moderation.content_held");
		assertThat(statusOf(HttpMethod.POST, c.api() + "/" + id + "/remind", c.admin(), null)).isEqualTo(404);
		assertThat(this.jdbc.queryForObject("select count(*) from announcement_acknowledgements where announcement_id = ? and acknowledged_at is not null",
				Integer.class, id)).isZero();
	}

	@Test
	void reportAnswersFollowTheSingleReadForEveryNonManagerOfTheFixture() throws Exception {
		// the report answers 201 exactly where the inbox or the school's list shows the announcement to a non-manager, non-author person
		Comms c = comms("u27-an-parity");
		UUID id = classAnnouncement(c, "Parity notice");
		List<Persona> everyone = new ArrayList<>(List.of(c.gA1(), c.gSib(), c.gA3(), c.gPending(), c.gRestricted(), c.gRevoked(), c.gB1(),
				c.gX(), c.student1(), c.co1A(), c.subject1A(), c.assistant1A(), c.lead1B(), c.lead2A()));
		for (Persona who : everyone) {
			boolean reads = single(c, id, who) == 200;
			if (reads) {
				report(who, id, "OTHER", 201);
			}
			else {
				assertThat(code(report(who, id, "OTHER", 404))).as(who.name()).isEqualTo("moderation.target_not_found");
			}
		}
	}

}
