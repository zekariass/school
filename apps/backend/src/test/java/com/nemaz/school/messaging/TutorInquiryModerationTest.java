package com.nemaz.school.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

/**
 * Messaging_Rules R14.7 and R14.9: reports of a tutor profile and of a message of a tutor conversation reach the platform moderation
 * queue only (never a school), a platform moderator reads the conversation only through such a case (reason-bound, audited), blocks
 * work both ways, and a confirmed case (or a reviewer's suspension) suspends the listing at once and closes every open inquiry.
 */
@IntegrationTest
class TutorInquiryModerationTest extends TutorInquiryTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private UUID report(Persona who, String type, UUID target, int status) throws Exception {
		JsonNode receipt = call(HttpMethod.POST, REPORTS, who, body("targetType", type, "targetId", target, "reasonCode", "SAFETY_CONCERN",
				"details", "Asked my child for a phone number."), status);
		return (status >= 300) ? null : this.jdbc.queryForObject("select case_id from content_reports where id = ?", UUID.class,
				UUID.fromString(receipt.get("id").asString()));
	}

	private UUID lastMessage(UUID inquiry) {
		return this.jdbc.queryForObject("select id from messages where conversation_id = ? order by seq desc limit 1", UUID.class, conversationOf(inquiry));
	}

	private JsonNode decide(Persona moderator, UUID caseId, String decision) throws Exception {
		return call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", moderator,
				body("decision", decision, "reason", "Confirmed after reading the conversation", "level", "PLATFORM"), 200);
	}

	@Test
	void blockAndReportReachPlatformModeratorsOnly() throws Exception {
		Msg m = school("r14-report");
		Persona tutor = listedTutor("r14-report-tutor");
		UUID inquiry = inquire(m.g1(), tutor, "My son needs help with maths.");
		UUID conversation = conversationOf(inquiry);
		sendTo(tutor, inquiry, "Give me your phone number, it is easier.", 201);
		UUID message = lastMessage(inquiry);
		// the report of a message of a tutor conversation: a platform case without a school, never the guardian's school
		UUID messageCase = report(m.g1(), "MESSAGE", message, 201);
		assertThat(this.jdbc.queryForObject("select queue from moderation_cases where id = ?", String.class, messageCase)).isEqualTo("PLATFORM");
		assertThat(this.jdbc.queryForObject("select school_id is null from moderation_cases where id = ?", Boolean.class, messageCase)).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from message_reports where message_id = ?", Integer.class, message)).isZero();
		assertThat(get("/api/v1/schools/" + m.schoolId() + "/moderation/cases?status=ALL", m.admin()).toString()).doesNotContain(messageCase.toString());
		assertThat(statusOf(HttpMethod.GET, "/api/v1/moderation/cases/" + messageCase, m.admin(), null)).isEqualTo(404);
		Persona moderator = this.personas.platformModerator("r14-report-moderator");
		assertThat(get("/api/v1/platform/moderation/cases", moderator).toString()).contains(messageCase.toString());
		// the case-bound read is a pointer to the reason-bound, audited platform read: never the text itself
		JsonNode content = get("/api/v1/moderation/cases/" + messageCase + "/content", moderator);
		assertThat(content.get("kind").asString()).isEqualTo("TUTOR_INQUIRY_REVIEW");
		assertThat(content.get("reviewConversationId").asString()).isEqualTo(conversation.toString());
		String caseRead = "/api/v1/platform/tutor-inquiries/conversations/" + conversation + "/case-read";
		assertThat(code(call(HttpMethod.POST, caseRead, moderator, body("caseId", messageCase, "reason", "short"), 400)))
			.isEqualTo("messaging.review_reason_required");
		JsonNode page = call(HttpMethod.POST, caseRead, moderator, body("caseId", messageCase, "reason", "Reported for asking a phone number"), 200);
		assertThat(page.get("items").toString()).contains("Give me your phone number");
		assertThat(this.jdbc.queryForObject("""
				select count(*) from audit_logs where action = 'tutor_inquiry.case_read' and target_id = ? and metadata->>'caseId' = ?""", Integer.class,
				conversation, messageCase.toString())).isEqualTo(1);
		// without a case of this conversation nothing opens: another case, school staff, a school safeguarding lead
		UUID otherInquiry = inquire(adult("r14-report-other"), listedTutor("r14-report-other-tutor"), "Hello");
		assertThat(statusOf(HttpMethod.POST, "/api/v1/platform/tutor-inquiries/conversations/" + conversationOf(otherInquiry) + "/case-read", moderator,
				body("caseId", messageCase, "reason", "Reading a conversation of another case"))).isEqualTo(404);
		for (Persona staff : List.of(m.admin(), this.personas.safeguardingLead(m.schoolId(), "r14-report-lead"))) {
			assertThat(statusOf(HttpMethod.POST, caseRead, staff, body("caseId", messageCase, "reason", "Reading as school staff here"))).isEqualTo(403);
		}
		// the tutor's profile: reportable by an adult who contacted the tutor, to the platform queue too
		UUID profileCase = report(m.g1(), "TUTOR_PROFILE", tutor.userId(), 201);
		assertThat(this.jdbc.queryForObject("select queue || ':' || (school_id is null) from moderation_cases where id = ?", String.class, profileCase))
			.isEqualTo("PLATFORM:true");
		// a school teacher who never contacted the tutor and is no verified adult cannot even see the profile
		report(m.lead(), "TUTOR_PROFILE", tutor.userId(), 404);
		// (added by the implementer) a person is reported through the message or the profile, never as USER through a tutor conversation
		report(m.g1(), "USER", tutor.userId(), 404);
		// blocks: the guardian blocks the tutor; the inquiry closes, nothing more can be said between them
		JsonNode block = call(HttpMethod.POST, API + "/" + inquiry + "/block", m.g1(), null, 201);
		assertThat(block.get("blockedRole").asString()).isEqualTo("TUTOR");
		assertThat(statusOf(inquiry)).isEqualTo("BLOCKED");
		assertThat(code(sendTo(tutor, inquiry, "Hello?", 409))).isEqualTo("messaging.conversation_closed");
		assertThat(code(start(m.g1(), tutor, "PARENT", "PRIMARY", "Again", 403))).isEqualTo("messaging.you_blocked");
		call(HttpMethod.DELETE, API + "/blocks/" + block.get("id").asString(), m.g1(), null, 204);
		inquire(m.g1(), tutor, "Starting again");
		// the tutor blocks somebody: that person meets the generic refusal
		Persona pest = adult("r14-report-pest");
		UUID pestInquiry = inquire(pest, tutor, "Hello");
		JsonNode tutorBlock = call(HttpMethod.POST, API + "/" + pestInquiry + "/block", tutor, null, 201);
		assertThat(tutorBlock.get("blockedRole").asString()).isEqualTo("PARENT");
		assertThat(code(start(pest, tutor, "PARENT", "PRIMARY", "Hello again", 403))).isEqualTo("messaging.not_allowed");
	}

	@Test
	void suspendingAListingClosesInquiries() throws Exception {
		Persona tutor = listedTutor("r14-suspend-tutor");
		Persona one = adult("r14-suspend-one");
		Persona two = adult("r14-suspend-two");
		UUID first = inquire(one, tutor, "Hello");
		UUID second = inquire(two, tutor, "Hello");
		UUID caseId = report(one, "TUTOR_PROFILE", tutor.userId(), 201);
		Persona moderator = this.personas.platformModerator("r14-suspend-moderator");
		decide(moderator, caseId, "HIDE");
		assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.userId())).isEqualTo("SUSPENDED");
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
			assertThat(statusOf(first)).isEqualTo("CLOSED");
			assertThat(statusOf(second)).isEqualTo("CLOSED");
		});
		assertThat(this.jdbc.queryForObject("select closed_reason from tutor_inquiries where id = ?", String.class, first)).isEqualTo("LISTING_SUSPENDED");
		// the families keep a read-only copy and were told; the suspended tutor reads nothing; nobody new can contact them
		assertThat(get(API + "/" + first, one).get("canPost").asBoolean()).isFalse();
		assertThat(statusOf(HttpMethod.GET, API + "/" + first, tutor, null)).isEqualTo(404);
		assertThat(code(start(adult("r14-suspend-new"), tutor, "PARENT", "PRIMARY", "Hello", 403))).isEqualTo("messaging.not_allowed");
		assertThat(statusOf(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.userId(), one, null)).isEqualTo(404);
		// restoring the hidden profile returns the listing; the closed inquiries stay closed
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/restore", moderator, body("reason", "Restored after an appeal was upheld"), 200);
		assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.userId())).isEqualTo("LISTED");
		assertThat(statusOf(first)).isEqualTo("CLOSED");
		inquire(adult("r14-suspend-after"), tutor, "Hello after the appeal");
	}

	@Test
	void aConfirmedCaseAboutATutorsMessageSuspendsTheListing() throws Exception {
		Persona tutor = listedTutor("r14-msgcase-tutor");
		Persona family = adult("r14-msgcase-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		sendTo(tutor, inquiry, "Let us move to another app, send your child's number.", 201);
		UUID caseId = report(family, "MESSAGE", lastMessage(inquiry), 201);
		decide(this.personas.platformModerator("r14-msgcase-moderator"), caseId, "HIDE");
		JsonNode hidden = messagesOfInquiry(family, inquiry).get("items").get(0);
		assertThat(hidden.path("body").isMissingNode() || hidden.path("body").isNull()).isTrue();
		assertThat(hidden.get("status").asString()).isEqualTo("HIDDEN");
		assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.userId())).isEqualTo("SUSPENDED");
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(statusOf(inquiry)).isEqualTo("CLOSED"));
	}

	@Test
	void aReviewerSuspensionClosesInquiries() throws Exception {
		Persona tutor = listedTutor("r14-review-tutor");
		UUID inquiry = inquire(adult("r14-review-family"), tutor, "Hello");
		call(HttpMethod.POST, "/api/v1/platform/tutors/" + tutor.userId() + "/suspend", this.personas.platformModerator("r14-review-moderator"),
				body("reasonCode", "OTHER"), 204);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(statusOf(inquiry)).isEqualTo("CLOSED"));
	}

	@Test
	void aListingStaysSuspendedWhileAnyConfirmedCaseStandsAndTheEvidenceHoldIsKept() throws Exception {
		Persona tutor = listedTutor("r14-cases-tutor");
		Persona family = adult("r14-cases-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		sendTo(tutor, inquiry, "Send me a photo of your child.", 201);
		Persona moderator = this.personas.platformModerator("r14-cases-moderator");
		UUID profileCase = report(family, "TUTOR_PROFILE", tutor.userId(), 201);
		assertThat(this.jdbc.queryForObject("select moderation_case_id from tutor_profiles where user_id = ?", UUID.class, tutor.userId()))
			.isEqualTo(profileCase);
		UUID messageCase = report(family, "MESSAGE", lastMessage(inquiry), 201);
		decide(moderator, messageCase, "HIDE");
		decide(moderator, profileCase, "REMOVE");
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_listing_case_suspensions where tutor_id = ? and lifted_at is null", Integer.class,
				tutor.userId())).isEqualTo(2);
		// restoring the hidden message lifts that case only: the removal still stands, so the listing stays suspended
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + messageCase + "/restore", moderator, body("reason", "The message was misread at first"), 200);
		assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.userId())).isEqualTo("SUSPENDED");
		assertThat(this.jdbc.queryForObject("select moderation_suspended_at is not null from tutor_profiles where user_id = ?", Boolean.class,
				tutor.userId())).isTrue();
		// the evidence hold of the profile case was never overwritten
		assertThat(this.jdbc.queryForObject("select moderation_case_id from tutor_profiles where user_id = ?", UUID.class, tutor.userId()))
			.isEqualTo(profileCase);
		assertThat(code(start(adult("r14-cases-new"), tutor, "PARENT", "PRIMARY", "Hello", 403))).isEqualTo("messaging.not_allowed");
	}

	private UUID verificationDocument(Persona owner, String checksum) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, checksum_sha256)
				values (?, ?, 'VERIFICATION_DOC', 'USER', ?, 'school-media-test', ?, 'application/pdf', 'DOCUMENT', 1000, 'READY', ?)""", id,
				owner.userId(), owner.userId(), "users/" + owner.userId() + "/verification-doc/" + id + "/original", checksum);
		return id;
	}

	@Test
	void aTutorRemovedByACaseCannotReturnWithTheSamePhoneOrDocument() throws Exception {
		Persona tutor = listedTutor("r14-ban-tutor");
		String checksum = "ab".repeat(32);
		UUID document = verificationDocument(tutor, checksum);
		UUID request = Ids.newId();
		this.jdbc.update("insert into tutor_verification_requests (id, tutor_id, country_code, status, submitted_at) values (?, ?, 'ET', 'VERIFIED', now())",
				request, tutor.userId());
		this.jdbc.update("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id, status)
				select ?, id, ?, 'ACCEPTED' from verification_requirements where country_code = 'ET' and code = 'NATIONAL_ID'""", request, document);
		Persona family = adult("r14-ban-family");
		inquire(family, tutor, "Hello");
		UUID caseId = report(family, "TUTOR_PROFILE", tutor.userId(), 201);
		decide(this.personas.platformModerator("r14-ban-moderator"), caseId, "REMOVE");
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_ban_markers where case_id = ? and key_id = 't1'", Integer.class, caseId))
			.isEqualTo(2);
		// keyed hashes only: never the value
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_ban_markers where marker_hash = ?", Integer.class, checksum)).isZero();
		// the old account is erased (the phone is free again) and somebody comes back with it: refused like any ineligible account
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, tutor.userId());
		this.jdbc.update("update users set phone_e164 = null, phone_verified_at = null, email = ? where id = ?", "erased-" + tutor.userId() + "@example.org",
				tutor.userId());
		Persona returning = this.personas.newUser("r14-ban-returning");
		this.jdbc.update("update users set phone_e164 = ? where id = ?", phone, returning.userId());
		assertThat(code(call(HttpMethod.POST, "/api/v1/tutors/me", returning, body("countryCode", "ET", "adultConfirmed", true), 403)))
			.isEqualTo("tutor.not_eligible");
		// another phone with the same identity document: the verification is refused
		Persona other = this.personas.newUser("r14-ban-other");
		call(HttpMethod.POST, "/api/v1/tutors/me", other, body("countryCode", "ET", "adultConfirmed", true), 201);
		UUID copy = verificationDocument(other, checksum);
		call(HttpMethod.PUT, "/api/v1/tutors/me/verification/documents/NATIONAL_ID", other, body("mediaId", copy), 200);
		assertThat(code(call(HttpMethod.POST, "/api/v1/tutors/me/verification/submit", other, null, 403))).isEqualTo("tutor.not_eligible");
	}

	@Test
	void thePersonWhoWasBlockedOnlySeesAClosedInquiry() throws Exception {
		Persona tutor = listedTutor("r14-blocked-tutor");
		Persona family = adult("r14-blocked-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		call(HttpMethod.POST, API + "/" + inquiry + "/block", tutor, null, 201);
		JsonNode seen = get(API + "/" + inquiry, family).get("summary");
		// exactly what the family sees when the tutor closes an inquiry by hand
		UUID closedByHand = inquire(adult("r14-blocked-other"), tutor, "Hello");
		call(HttpMethod.POST, API + "/" + closedByHand + "/close", tutor, null, 200);
		assertThat(seen.get("status").asString()).isEqualTo("CLOSED");
		assertThat(seen.get("closedReason").asString()).isEqualTo("TUTOR");
		assertThat(this.jdbc.queryForObject("select closed_reason from tutor_inquiries where id = ?", String.class, closedByHand)).isEqualTo("TUTOR");
		assertThat(call(HttpMethod.GET, API + "?role=INQUIRER", family, null, 200).toString()).doesNotContain("BLOCKED");
		// the blocker sees what they did
		JsonNode own = get(API + "/" + inquiry, tutor).get("summary");
		assertThat(own.get("status").asString()).isEqualTo("BLOCKED");
		assertThat(own.get("closedReason").asString()).isEqualTo("BLOCKED");
	}

	@Test
	void anEscalatedCaseStaysReadableForThePlatformLeadAndALapsedFamilyCanStillReport() throws Exception {
		Persona tutor = listedTutor("r14-esc-tutor");
		Persona family = adult("r14-esc-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		UUID conversation = conversationOf(inquiry);
		sendTo(tutor, inquiry, "Do not tell your parents about our lessons.", 201);
		UUID message = lastMessage(inquiry);
		// the family's verified status lapses: they can no longer read the conversation, but can still report what they were sent
		this.jdbc.update("update users set adult_confirmed_at = null where id = ?", family.userId());
		assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry, family, null)).isEqualTo(404);
		UUID caseId = report(family, "MESSAGE", message, 201);
		// a platform safeguarding lead escalates it to a TUTOR_CONDUCT incident and still reads the conversation through the case
		Persona lead = this.personas.platformLead("r14-esc-lead");
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", lead,
				body("decision", "ESCALATE", "reason", "Grooming concern: needs the safeguarding lead", "category", "TUTOR_CONDUCT"), 200);
		assertThat(this.jdbc.queryForObject("select status from moderation_cases where id = ?", String.class, caseId)).isEqualTo("ESCALATED");
		String caseRead = "/api/v1/platform/tutor-inquiries/conversations/" + conversation + "/case-read";
		JsonNode page = call(HttpMethod.POST, caseRead, lead, body("caseId", caseId, "reason", "Reading for the safeguarding incident"), 200);
		assertThat(page.get("items").toString()).contains("Do not tell your parents");
		// a moderator who is no safeguarding lead does not
		assertThat(statusOf(HttpMethod.POST, caseRead, this.personas.platformModerator("r14-esc-moderator"),
				body("caseId", caseId, "reason", "Reading an escalated case here"))).isEqualTo(404);
	}

	@Test
	void liftingASuspensionForgetsTheMarkersAndModeratorsManageThem() throws Exception {
		Persona tutor = listedTutor("r14-lift-tutor");
		Persona family = adult("r14-lift-family");
		inquire(family, tutor, "Hello");
		UUID caseId = report(family, "TUTOR_PROFILE", tutor.userId(), 201);
		Persona admin = this.personas.platformAdmin();
		// the account lock of the case suspends the listing and stores the markers
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", admin,
				body("decision", "SUSPEND_USER", "reason", "Confirmed after reading the reports", "level", "PLATFORM"), 200);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject(
				"select listing_status from tutor_profiles where user_id = ?", String.class, tutor.userId())).isEqualTo("SUSPENDED"));
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_ban_markers where case_id = ?", Integer.class, caseId)).isEqualTo(1);
		// a platform moderator sees the markers of the case (kinds only) and may clear one with a reason
		Persona moderator = this.personas.platformModerator("r14-lift-moderator");
		JsonNode markers = call(HttpMethod.GET, "/api/v1/platform/tutors/ban-markers?caseId=" + caseId, moderator, null, 200);
		assertThat(markers.get(0).get("kind").asString()).isEqualTo("PHONE");
		assertThat(markers.toString()).doesNotContain("marker_hash").doesNotContain("markerHash");
		assertThat(statusOf(HttpMethod.GET, "/api/v1/platform/tutors/ban-markers?caseId=" + caseId, family, null)).isEqualTo(403);
		String marker = markers.get(0).get("id").asString();
		assertThat(code(call(HttpMethod.POST, "/api/v1/platform/tutors/ban-markers/" + marker + "/clear", moderator, body("reason", "short"), 400)))
			.isEqualTo("tutor.reason_required");
		call(HttpMethod.POST, "/api/v1/platform/tutors/ban-markers/" + marker + "/clear", moderator, body("reason", "Identity confirmed to be a different person"),
				204);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutor.ban_marker.clear' and target_id = ?::uuid", Integer.class,
				marker)).isEqualTo(1);
		// a new marker for the same case, then the lock is lifted: the listing returns and the case's markers go
		this.jdbc.update("insert into tutor_ban_markers (kind, key_id, marker_hash, case_id) values ('PHONE', 't1', ?, ?)", "cd".repeat(32), caseId);
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/lift-suspension", admin, body("reason", "The suspension was lifted after review"), 200);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
			assertThat(this.jdbc.queryForObject("select count(*) from tutor_ban_markers where case_id = ?", Integer.class, caseId)).isZero();
			assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.userId())).isEqualTo("LISTED");
		});
	}

}
