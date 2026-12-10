package com.nemaz.school.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Messaging_Rules R14, the tutor inquiry: every rule has its test here (moderation and suspension in
 * {@link TutorInquiryModerationTest}, the text canary in {@link TutorInquiryNoTextLeakTest}).
 */
@IntegrationTest
class TutorInquiryTest extends TutorInquiryTestSupport {

	@org.springframework.beans.factory.annotation.Autowired
	@org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping mappings;

	// --- R14.2: who may start -----------------------------------------------------------------------------------------

	@Test
	void onlyGuardiansAndAdultLearnersMayStart() throws Exception {
		Persona tutor = listedTutor("r14-start-tutor");
		// a verified adult without any school link, for themself
		Persona learner = adult("r14-learner");
		JsonNode created = start(learner, tutor, "LEARNER", "ADULT", "Hello, I would like to learn maths.", 201);
		assertThat(created.get("summary").get("myRole").asString()).isEqualTo("INQUIRER");
		assertThat(created.get("summary").get("counterpart").get("role").asString()).isEqualTo("TUTOR");
		// a guardian whose link a school verified (no date of birth needed), for a child
		Persona guardian = this.personas.newUser("r14-guardian");
		UUID school = this.personas.newSchool("r14-start");
		this.personas.linkGuardian(this.personas.newStudent(school, "r14-child"), guardian.userId(), "ACTIVE", false);
		assertThat(this.jdbc.queryForObject("select adult_confirmed_at is not null from users where id = ?", Boolean.class, guardian.userId())).isTrue();
		inquire(guardian, tutor, "My son needs help with maths.");
		// the role and the age band agree: a learner is an adult, a parent asks for a child
		assertThat(code(start(adult("r14-mismatch"), tutor, "LEARNER", "PRIMARY", "Hi", 400))).isEqualTo("tutor_inquiry.age_band_invalid");
		assertThat(code(start(adult("r14-mismatch2"), tutor, "PARENT", "ADULT", "Hi", 400))).isEqualTo("tutor_inquiry.age_band_invalid");
	}

	@Test
	void anAccountWithoutAdultConfirmationOrThatIsOrWasAStudentIsRefused() throws Exception {
		Persona tutor = listedTutor("r14-refuse-tutor");
		// a phone but no date of birth and no school-verified link: nobody confirmed the adult
		Persona unknown = this.personas.newUser("r14-unknown");
		assertThat(code(start(unknown, tutor, "LEARNER", "ADULT", "Hello", 403))).isEqualTo("messaging.not_allowed");
		assertThat(get(API + "/capabilities", unknown).get("mayInquire").asBoolean()).isFalse();
		// a known minor
		Persona minor = this.personas.newUser("r14-minor");
		this.personas.setDateOfBirth(minor.userId(), LocalDate.now(ZoneOffset.UTC).minusYears(16));
		assertThat(code(start(minor, tutor, "LEARNER", "ADULT", "Hello", 403))).isEqualTo("messaging.not_allowed");
		// exactly the column: a verified adult whose confirmation is gone is refused at once
		Persona cleared = adult("r14-cleared");
		this.jdbc.update("update users set adult_confirmed_at = null where id = ?", cleared.userId());
		assertThat(code(start(cleared, tutor, "LEARNER", "ADULT", "Hello", 403))).isEqualTo("messaging.not_allowed");
		// a revoked link that was the only basis clears the confirmation (the database derives it)
		Persona revoked = this.personas.newUser("r14-revoked");
		UUID school = this.personas.newSchool("r14-revoke");
		UUID link = this.personas.linkGuardian(this.personas.newStudent(school, "r14-revoke-child"), revoked.userId(), "ACTIVE", false);
		assertThat(get(API + "/capabilities", revoked).get("mayInquire").asBoolean()).isTrue();
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where id = ?", link);
		assertThat(code(start(revoked, tutor, "PARENT", "PRIMARY", "Hello", 403))).isEqualTo("messaging.not_allowed");
		// an ordinary account that is or ever was a student profile, and managed students: 404, as if there were no tutors at all
		Persona former = adult("r14-former-student");
		this.jdbc.update("insert into student_profiles (user_id) values (?)", former.userId());
		for (Persona child : List.of(former, this.personas.get(Name.STUDENT_A1), this.personas.get(Name.STUDENT_FORMER_A))) {
			assertThat(code(start(child, tutor, "LEARNER", "ADULT", "Hello", 404))).isEqualTo("tutor.directory_not_found");
			assertThat(code(call(HttpMethod.GET, API + "/capabilities", child, null, 404))).isEqualTo("tutor.directory_not_found");
			assertThat(code(call(HttpMethod.GET, API, child, null, 404))).isEqualTo("tutor.directory_not_found");
		}
		// students can never be allowed by a setting either: the floor refuses it
		assertThat(code(call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.platformAdmin(),
				body("key", "tutor_inquiry.students_allowed", "scope", body("type", "PLATFORM"), "value", true), 409)))
			.isEqualTo("tutor_inquiry.setting_unsafe");
	}

	@Test
	void aStudentCanNeverBeAMemberOfATutorConversation() throws Exception {
		Persona tutor = listedTutor("r14-member-tutor");
		UUID inquiry = inquire(adult("r14-member-parent"), tutor, "Can you help my daughter?");
		UUID conversation = conversationOf(inquiry);
		// the database refuses a child in a tutor conversation, whatever the code would do
		UUID student = this.personas.get(Name.STUDENT_A1).userId();
		for (String acting : List.of("INQUIRER", "TUTOR")) {
			Throwable refused = catchThrowable(() -> this.jdbc.update("""
					insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as)
					values (?, ?, null, ?, 'MEMBER', ?)""", Ids.newId(), conversation, student, acting));
			assertThat(refused).as(acting).isNotNull();
		}
		// nor in any capacity of a school conversation, nor with a school
		Throwable schoolRole = catchThrowable(() -> this.jdbc.update("""
				insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as)
				values (?, ?, null, ?, 'MEMBER', 'STUDENT')""", Ids.newId(), conversation, student));
		assertThat(schoolRole).isNotNull();
		// nor a second adult or a second tutor: exactly one inquirer and one tutor
		Persona another = adult("r14-member-another");
		Throwable second = catchThrowable(() -> this.jdbc.update("""
				insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as)
				values (?, ?, null, ?, 'MEMBER', 'INQUIRER')""", Ids.newId(), conversation, another.userId()));
		assertThat(second).isNotNull();
		assertThat(this.jdbc.queryForObject("select count(*) from conversation_members where conversation_id = ?", Integer.class, conversation))
			.isEqualTo(2);
	}

	@Test
	void aTutorCanNeverStart() throws Exception {
		Persona tutor = listedTutor("r14-tutor-starts");
		Persona other = listedTutor("r14-tutor-other");
		// a tutor is an adult, but never starts a conversation: not with another tutor, not with themself
		this.personas.setDateOfBirth(tutor.userId(), LocalDate.now(ZoneOffset.UTC).minusYears(35));
		assertThat(code(start(tutor, other, "LEARNER", "ADULT", "Hello colleague", 403))).isEqualTo("messaging.not_allowed");
		assertThat(code(start(tutor, tutor, "LEARNER", "ADULT", "Hello me", 403))).isEqualTo("messaging.not_allowed");
		JsonNode capabilities = get(API + "/capabilities", tutor);
		assertThat(capabilities.get("isTutor").asBoolean()).isTrue();
		assertThat(capabilities.get("mayInquire").asBoolean()).isFalse();
		// there is no endpoint that lets a tutor address a family: the only writes are replies in an inquiry addressed to them
		UUID inquiry = inquire(adult("r14-tutor-family"), tutor, "Hi, can you teach physics?");
		sendTo(tutor, inquiry, "Yes, happy to help.", 201);
		assertThat(statusOf(inquiry)).isEqualTo("REPLIED");
	}

	// --- R14.3: which tutor -------------------------------------------------------------------------------------------

	@Test
	void onlyListedVerifiedSubscribedTutorsCanBeContacted() throws Exception {
		Persona family = adult("r14-which-family");
		Map<String, String> states = Map.of("verification_status = 'PENDING_REVIEW', verified_at = null", "unverified",
				"verification_status = 'SUSPENDED', verified_at = null", "suspended", "listing_status = 'PENDING_REVIEW'", "listing in review",
				"listing_status = 'PAUSED'", "paused", "listing_status = 'EXPIRED'", "expired", "listing_status = 'DRAFT'", "draft",
				"accepting_learners = false", "not accepting", "country_code = 'KE'", "another country");
		for (Map.Entry<String, String> state : states.entrySet()) {
			Persona tutor = listedTutor("r14-which-" + state.getValue().replace(' ', '-'));
			this.jdbc.update("update tutor_profiles set " + state.getKey() + " where user_id = ?", tutor.userId());
			assertThat(code(start(family, tutor, "LEARNER", "ADULT", "Hello", 403))).as(state.getValue()).isEqualTo("messaging.not_allowed");
		}
		// a lapsed listing subscription (past the grace) hides the tutor; paying again brings them back
		Persona lapsed = listedTutor("r14-which-lapsed");
		this.listings.lapse(lapsed.userId());
		assertThat(code(start(family, lapsed, "LEARNER", "ADULT", "Hello", 403))).isEqualTo("messaging.not_allowed");
		this.listings.renew(lapsed.userId());
		UUID open = UUID.fromString(start(family, lapsed, "LEARNER", "ADULT", "Hello again", 201).get("summary").get("id").asString());
		// (added by the implementer) an open inquiry is read-only while the listing is not live, and writable again once it is
		this.listings.lapse(lapsed.userId());
		assertThat(code(sendTo(family, open, "Still there?", 403))).isEqualTo("messaging.not_allowed");
		assertThat(code(sendTo(lapsed, open, "Yes", 403))).isEqualTo("messaging.not_allowed");
		assertThat(get(API + "/" + open, family).get("canPost").asBoolean()).isFalse();
		assertThat(messagesOfInquiry(family, open).get("items")).hasSize(1);
		this.listings.renew(lapsed.userId());
		sendTo(lapsed, open, "Yes, I am here.", 201);
		// a paused listing (not accepting learners) stops new inquiries only
		this.jdbc.update("update tutor_profiles set accepting_learners = false where user_id = ?", lapsed.userId());
		sendTo(family, open, "Great", 201);
		this.jdbc.update("update tutor_profiles set accepting_learners = true where user_id = ?", lapsed.userId());
		// a tutor who never accepted the tutor terms in force
		Persona plain = listedTutor("r14-which-plain");
		Persona fresh = this.personas.newUser("r14-which-unaccepted");
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status,
				                            listing_content_rev, listing_approved_rev)
				values (?, 'ET', 'H', 'B', now(), 'VERIFIED', now(), 'LISTED', 1, 1)""", fresh.userId());
		assertThat(code(start(family, fresh, "LEARNER", "ADULT", "Hello", 403))).isEqualTo("messaging.not_allowed");
		// the directory switched off
		clear("tutor_directory.enabled");
		assertThat(code(start(adult("r14-which-off"), plain, "LEARNER", "ADULT", "Hello", 403))).isEqualTo("messaging.not_allowed");
		// a subject the tutor does not teach
		directoryOn();
		assertThat(code(call(HttpMethod.POST, API, adult("r14-which-subject"), body("tutorId", plain.userId(), "inquirerRole", "LEARNER", "ageBand",
				"ADULT", "subjectName", "Chemistry", "body", "Hi", "clientRequestId", UUID.randomUUID(), "familyNoticeVersionId", familyNotice()), 400)))
			.isEqualTo("tutor_inquiry.subject_invalid");
	}

	// --- R14.4: what the tutor learns ---------------------------------------------------------------------------------

	@Test
	void theTutorLearnsOnlyAgeBandAndSubject() throws Exception {
		Persona tutor = listedTutor("r14-learns-tutor");
		Persona guardian = this.personas.newUser("r14-learns-guardian-Almaz");
		this.jdbc.update("update users set email = ?, home_country_code = 'ET' where id = ?", "almaz-r14@example.org", guardian.userId());
		UUID school = this.personas.newSchool("r14-learns-school");
		UUID child = this.personas.newStudent(school, "r14-learns-child-Biruk");
		this.personas.linkGuardian(child, guardian.userId(), "ACTIVE", false);
		UUID inquiry = inquire(guardian, tutor, "Our child needs maths help.");
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, guardian.userId());
		String schoolName = this.jdbc.queryForObject("select name from schools where id = ?", String.class, school);
		List<String> forbidden = List.of(guardian.userId().toString(), "Almaz", "almaz-r14", phone, child.toString(), "Biruk", school.toString(),
				schoolName);
		JsonNode list = call(HttpMethod.GET, API + "?role=TUTOR", tutor, null, 200);
		JsonNode one = get(API + "/" + inquiry, tutor);
		JsonNode messages = messagesOfInquiry(tutor, inquiry);
		for (JsonNode seen : List.of(list, one, messages)) {
			for (String secret : forbidden) {
				assertThat(seen.toString()).as(secret).doesNotContain(secret);
			}
		}
		JsonNode summary = one.get("summary");
		assertThat(summary.get("counterpart").get("role").asString()).isEqualTo("PARENT");
		assertThat(summary.get("counterpart").path("tutorId").isMissingNode() || summary.get("counterpart").get("tutorId").isNull()).isTrue();
		assertThat(summary.get("ageBand").asString()).isEqualTo("LOWER_SECONDARY");
		assertThat(summary.get("subjectName").asString()).isEqualTo("Maths");
		// the adult sees the tutor's public name
		assertThat(get(API + "/" + inquiry, guardian).get("summary").get("counterpart").get("displayName").asString()).isEqualTo("r14-learns-tutor");
	}

	// --- R14.5: limits ------------------------------------------------------------------------------------------------

	@Test
	void rateLimitsHold() throws Exception {
		// one live inquiry per tutor and person
		Persona tutor = listedTutor("r14-limit-tutor");
		Persona family = adult("r14-limit-family");
		UUID first = inquire(family, tutor, "First question");
		assertThat(code(start(family, tutor, "PARENT", "PRIMARY", "Second question", 409))).isEqualTo("tutor_inquiry.already_open");
		call(HttpMethod.POST, API + "/" + first + "/close", family, null, 200);
		inquire(family, tutor, "A new question after closing");
		// new inquiries a day per person: read from the platform setting (stricter than the default of 5)
		platformSetting("tutor_inquiry.daily_new_per_user", 3);
		Persona busy = adult("r14-limit-busy");
		for (int i = 0; i < 3; i++) {
			inquire(busy, listedTutor("r14-limit-daily-" + i), "Question " + i);
		}
		JsonNode tooMany = start(busy, listedTutor("r14-limit-daily-x"), "PARENT", "PRIMARY", "One too many", 429);
		assertThat(code(tooMany)).isEqualTo("tutor_inquiry.daily_limit");
		// new people a week per tutor: the next new person meets the generic refusal; somebody already in the week does not count twice
		platformSetting("tutor_inquiry.weekly_new_people_per_tutor", 2);
		Persona popular = listedTutor("r14-limit-popular");
		Persona p1 = adult("r14-limit-p1");
		UUID p1First = inquire(p1, popular, "Hi");
		inquire(adult("r14-limit-p2"), popular, "Hi");
		assertThat(code(start(adult("r14-limit-p3"), popular, "PARENT", "PRIMARY", "Hi", 403))).isEqualTo("messaging.not_allowed");
		call(HttpMethod.POST, API + "/" + p1First + "/close", p1, null, 200);
		inquire(p1, popular, "Hi again");
		// the settings cannot be weakened below the floor of R14
		for (Map.Entry<String, Object> weaker : Map.<String, Object>of("tutor_inquiry.daily_new_per_user", 6, "tutor_inquiry.live_per_tutor_and_user", 2,
				"tutor_inquiry.weekly_new_people_per_tutor", 31, "tutor_inquiry.first_message_max_chars", 1001, "tutor_inquiry.first_message_links_allowed",
				true, "tutor_inquiry.auto_close_days", 31, "tutor_inquiry.flag.minor_first_replies_per_week", 21,
				"tutor_inquiry.flag.contact_notices_per_week", 6).entrySet()) {
			JsonNode refused = call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.platformAdmin(),
					body("key", weaker.getKey(), "scope", body("type", "PLATFORM"), "value", weaker.getValue()), 409);
			assertThat(code(refused)).as(weaker.getKey()).isEqualTo("tutor_inquiry.setting_unsafe");
		}
		// a stricter value is fine, and audited like every setting
		call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.platformAdmin(),
				body("key", "tutor_inquiry.daily_new_per_user", "scope", body("type", "PLATFORM"), "value", 2), 200);
	}

	// --- R14.5: the first message -------------------------------------------------------------------------------------

	@Test
	void firstMessageIsPlainTextOnly() throws Exception {
		Persona tutor = listedTutor("r14-first-tutor");
		Persona family = adult("r14-first-family");
		for (String link : List.of("See https://example.org/me", "my page www.example.org", "write to me at t.me/someone")) {
			assertThat(code(start(family, tutor, "PARENT", "PRIMARY", link, 400))).as(link).isEqualTo("tutor_inquiry.links_not_allowed");
		}
		platformSetting("tutor_inquiry.first_message_max_chars", 50);
		assertThat(code(start(family, tutor, "PARENT", "PRIMARY", "x".repeat(51), 400))).isEqualTo("tutor_inquiry.first_message_too_long");
		assertThat(code(start(family, tutor, "PARENT", "PRIMARY", " ​ ", 400))).isEqualTo("messaging.message_empty");
		// control and bidirectional characters are stripped: the text is stored as plain text
		UUID inquiry = inquire(family, tutor, "Hello‮ there\u0007");
		assertThat(messagesOfInquiry(tutor, inquiry).get("items").get(0).get("body").asString()).isEqualTo("Hello there");
		// no attachment can reach a tutor conversation: the school message path does not know it, and the database refuses one
		UUID conversation = conversationOf(inquiry);
		assertThat(statusOf(HttpMethod.POST, "/api/v1/conversations/" + conversation + "/messages", family,
				body("clientMessageId", UUID.randomUUID(), "body", "via the school path"))).isEqualTo(404);
		UUID message = this.jdbc.queryForObject("select id from messages where conversation_id = ? limit 1", UUID.class, conversation);
		Throwable refused = catchThrowable(() -> this.jdbc.update("insert into message_attachments (message_id, media_id) values (?, ?)", message,
				readyImage(family)));
		assertThat(refused).isNotNull();
		Throwable media = catchThrowable(() -> this.jdbc.update("update messages set message_type = 'MEDIA' where id = ?", message));
		assertThat(media).isNotNull();
	}

	private UUID readyImage(Persona owner) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, width, height)
				values (?, ?, 'AVATAR', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, 'READY', 10, 10)""", id, owner.userId(),
				owner.userId(), "users/" + owner.userId() + "/avatar/" + id + "/original");
		return id;
	}

	// --- R14.6: contact details -----------------------------------------------------------------------------------------

	@Test
	void contactDetailsTriggerASafetyNoticeAndACount() throws Exception {
		Persona tutor = listedTutor("r14-contact-tutor");
		Persona family = adult("r14-contact-family");
		UUID inquiry = inquire(family, tutor, "Please call me on 091 123 4567 to talk about lessons.");
		JsonNode first = messagesOfInquiry(tutor, inquiry).get("items").get(0);
		assertThat(first.get("safetyNotice").asBoolean()).isTrue();
		assertThat(first.get("noticeKinds").toString()).contains("PHONE");
		assertThat(first.get("noticeText").asString()).isNotBlank();
		// delivered to the tutor (not blocked) and the same notice on both sides
		assertThat(messagesOfInquiry(family, inquiry).get("items").get(0).get("safetyNotice").asBoolean()).isTrue();
		sendTo(tutor, inquiry, "Write to me at teacher.r14@example.org instead", 201);
		sendTo(family, inquiry, "Do you want a deposit? Send me your bank account number.", 201);
		sendTo(family, inquiry, "Thank you, see you on Monday.", 201);
		JsonNode items = messagesOfInquiry(family, inquiry).get("items");
		assertThat(items.get(0).get("safetyNotice").asBoolean()).isFalse();
		assertThat(items.get(1).get("noticeKinds").toString()).contains("PAYMENT");
		assertThat(items.get(2).get("noticeKinds").toString()).contains("EMAIL");
		assertThat(this.jdbc.queryForObject("select contact_notice_count from tutor_inquiries where id = ?", Integer.class, inquiry)).isEqualTo(3);
		assertThat(get(API + "/" + inquiry, tutor).get("contactNoticeCount").asInt()).isEqualTo(3);
		// the count is kinds only: never the text that matched
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiry_notices where inquiry_id = ?", Integer.class, inquiry)).isEqualTo(3);
	}

	@Test
	void repeatedFirstContactWithManyParentsOfChildrenIsFlaggedToThePlatformQueue() throws Exception {
		platformSetting("tutor_inquiry.flag.minor_first_replies_per_week", 2);
		Persona tutor = listedTutor("r14-flag-tutor");
		for (int i = 0; i < 2; i++) {
			UUID inquiry = inquire(adult("r14-flag-parent-" + i), tutor, "Hello, my child is 12.");
			sendTo(tutor, inquiry, "Hello, sure.", 201);
		}
		// an adult learner does not count
		UUID adultLearner = UUID.fromString(start(adult("r14-flag-learner"), tutor, "LEARNER", "ADULT", "Hello", 201).get("summary").get("id").asString());
		sendTo(tutor, adultLearner, "Hello", 201);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject("""
				select count(*) from moderation_cases where target_type = 'TUTOR_PROFILE' and target_id = ? and queue = 'PLATFORM' and school_id is null
				   and source = 'AUTOMATED' and priority = 'HIGH'""", Integer.class, tutor.userId())).isEqualTo(1));
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiry_flags where tutor_id = ?", Integer.class, tutor.userId())).isEqualTo(1);
	}

	// --- R14.1, R14.9: no school ------------------------------------------------------------------------------------------

	@Test
	void noSchoolStaffCanReadATutorConversation() throws Exception {
		Msg m = school("r14-noschool");
		Persona tutor = listedTutor("r14-noschool-tutor");
		UUID inquiry = inquire(m.g1(), tutor, "A question about my son.");
		UUID conversation = conversationOf(inquiry);
		assertThat(this.jdbc.queryForObject("select school_id is null from conversations where id = ?", Boolean.class, conversation)).isTrue();
		Persona lead = this.personas.safeguardingLead(m.schoolId(), "r14-noschool-lead");
		for (Persona staff : List.of(m.admin(), m.lead(), m.staff(), lead, this.personas.platformAdmin())) {
			assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry, staff, null)).as(staff.toString()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry + "/messages", staff, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, "/api/v1/conversations/" + conversation, staff, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, "/api/v1/conversations/" + conversation + "/messages", staff, null)).isEqualTo(404);
		}
		// the school's review never lists or reads it
		assertThat(get(m.api() + "/review/conversations", m.admin()).toString()).doesNotContain(conversation.toString());
		assertThat(statusOf(HttpMethod.POST, m.api() + "/review/conversations/" + conversation + "/read", m.admin(),
				body("reason", "a routine safeguarding check"))).isEqualTo(404);
		// nor does the guardian's school inbox: the tutor conversation is only in the tutor inquiry API
		assertThat(inbox(m.g1()).toString()).doesNotContain(conversation.toString());
		assertThat(call(HttpMethod.GET, API + "?role=INQUIRER", m.g1(), null, 200).toString()).contains(inquiry.toString());
		// the generic conversation endpoints are 404 for the members too: no edit, delete, reaction or hide reaches a tutor conversation
		UUID message = this.jdbc.queryForObject("select id from messages where conversation_id = ?", UUID.class, conversation);
		for (Persona member : List.of(m.g1(), tutor)) {
			assertThat(statusOf(HttpMethod.GET, "/api/v1/conversations/" + conversation, member, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.PATCH, "/api/v1/conversations/" + conversation + "/messages/" + message, member, body("body", "changed")))
				.isEqualTo(404);
			assertThat(statusOf(HttpMethod.DELETE, "/api/v1/conversations/" + conversation + "/messages/" + message, member, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.PUT, "/api/v1/conversations/" + conversation + "/messages/" + message + "/reaction", member,
					body("emoji", "\uD83D\uDC4D"))).isEqualTo(404);
		}
	}

	@Test
	void studentsHaveNoTutorDirectory() throws Exception {
		Persona tutor = listedTutor("r14-dir-tutor");
		for (Name student : List.of(Name.STUDENT_A1, Name.STUDENT_A2, Name.STUDENT_B1, Name.STUDENT_FORMER_A)) {
			Persona s = this.personas.get(student);
			assertThat(statusOf(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.userId(), s, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, API + "/capabilities", s, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, API + "/blocks", s, null)).isEqualTo(404);
		}
	}

	// --- D32: nothing but messages --------------------------------------------------------------------------------------

	@Test
	void noPaymentReviewOrBookingEndpointExists() {
		List<String> forbidden = List.of("book", "booking", "lesson", "session", "payment", "pay", "checkout", "invoice", "review", "rating",
				"rate", "commission", "payout");
		for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : this.mappings.getHandlerMethods().entrySet()) {
			for (String path : entry.getKey().getPatternValues()) {
				if (!path.startsWith("/api/v1/tutor-inquiries") && !path.startsWith("/api/v1/tutor-directory")
						&& !path.startsWith("/api/v1/platform/tutor-inquiries")) {
					continue;
				}
				for (String segment : path.split("[/{}-]")) {
					assertThat(forbidden).as(path).doesNotContain(segment.toLowerCase(java.util.Locale.ROOT));
				}
			}
		}
	}

	// --- the life of an inquiry ---------------------------------------------------------------------------------------

	@Test
	void eitherSideClosesAndTheConversationBecomesReadOnly() throws Exception {
		Persona tutor = listedTutor("r14-close-tutor");
		Persona family = adult("r14-close-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		JsonNode repeated = call(HttpMethod.POST, API, family, body("tutorId", tutor.userId(), "inquirerRole", "PARENT", "ageBand", "PRIMARY", "body",
				"Hello", "clientRequestId", this.jdbc.queryForObject("select client_request_id from tutor_inquiries where id = ?", UUID.class, inquiry),
				"familyNoticeVersionId", familyNotice()), 200);
		assertThat(repeated.get("summary").get("id").asString()).isEqualTo(inquiry.toString());
		call(HttpMethod.POST, API + "/" + inquiry + "/close", tutor, null, 200);
		assertThat(code(sendTo(family, inquiry, "Are you there?", 409))).isEqualTo("messaging.conversation_closed");
		assertThat(code(sendTo(tutor, inquiry, "Bye", 409))).isEqualTo("messaging.conversation_closed");
		assertThat(messagesOfInquiry(family, inquiry).get("items")).hasSize(1);
		JsonNode view = get(API + "/" + inquiry, family);
		assertThat(view.get("canPost").asBoolean()).isFalse();
		assertThat(view.get("summary").get("closedReason").asString()).isEqualTo("TUTOR");
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(this.jdbc.queryForObject(
				"select count(*) from notifications where user_id = ? and type_code = 'TUTOR_INQUIRY_CLOSED'", Integer.class, family.userId()))
			.isEqualTo(1));
	}

	@Test
	void anInquiryWithoutMessagesClosesByItself() throws Exception {
		Persona tutor = listedTutor("r14-auto-tutor");
		Persona family = adult("r14-auto-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		this.jdbc.update("update conversations set last_message_at = now() - interval '31 days' where id = ?", conversationOf(inquiry));
		assertThat(this.maintenance.closeInactive()).isGreaterThanOrEqualTo(1);
		assertThat(statusOf(inquiry)).isEqualTo("CLOSED");
		assertThat(this.jdbc.queryForObject("select closed_reason from tutor_inquiries where id = ?", String.class, inquiry)).isEqualTo("INACTIVE");
	}

	@org.springframework.beans.factory.annotation.Autowired
	com.nemaz.school.messaging.application.TutorInquiryMaintenance maintenance;

	@Test
	void aConfirmationWhoseBasisIsGoneNeverLetsAnybodyIn() throws Exception {
		Persona tutor = listedTutor("r14-stale-tutor");
		Persona guardian = this.personas.newUser("r14-stale-guardian");
		UUID school = this.personas.newSchool("r14-stale");
		UUID link = this.personas.linkGuardian(this.personas.newStudent(school, "r14-stale-child"), guardian.userId(), "ACTIVE", false);
		UUID inquiry = inquire(guardian, tutor, "Hello");
		// the only link is revoked, and the column is left set as if a concurrent refresh had read the old state
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where id = ?", link);
		this.jdbc.update("update users set adult_confirmed_at = now() where id = ?", guardian.userId());
		assertThat(code(start(guardian, listedTutor("r14-stale-other"), "PARENT", "PRIMARY", "Hello", 403))).isEqualTo("messaging.not_allowed");
		assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry, guardian, null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, "/api/v1/tutor-directory/search?q=zz", guardian, null)).isEqualTo(403);
	}

	@Test
	void switchingTheDirectoryOffClosesExistingConversationsToo() throws Exception {
		Persona tutor = listedTutor("r14-off-tutor");
		Persona family = adult("r14-off-family");
		UUID inquiry = inquire(family, tutor, "Hello");
		clear("tutor_directory.enabled");
		for (Persona who : List.of(family, tutor)) {
			assertThat(call(HttpMethod.GET, API, who, null, 200).toString()).doesNotContain(inquiry.toString());
			assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry, who, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry + "/messages", who, null)).isEqualTo(404);
			assertThat(code(sendTo(who, inquiry, "Still there?", 404))).isEqualTo("tutor_inquiry.not_found");
		}
		directoryOn();
		sendTo(tutor, inquiry, "Yes", 201);
		assertThat(call(HttpMethod.GET, API, family, null, 200).toString()).contains(inquiry.toString());
	}

	@Test
	void onlyARelationshipThatImpliesAnAdultConfirmsAGuardian() throws Exception {
		Persona tutor = listedTutor("r14-rel-tutor");
		UUID school = this.personas.newSchool("r14-rel");
		Persona sibling = this.personas.newUser("r14-rel-sibling");
		UUID siblingLink = this.personas.linkGuardian(this.personas.newStudent(school, "r14-rel-child-1"), sibling.userId(), "ACTIVE", false);
		this.jdbc.update("update student_guardians set relationship_type = 'SIBLING' where id = ?", siblingLink);
		assertThat(this.jdbc.queryForObject("select adult_confirmed_at is null from users where id = ?", Boolean.class, sibling.userId())).isTrue();
		assertThat(code(start(sibling, tutor, "PARENT", "PRIMARY", "Hello", 403))).isEqualTo("messaging.not_allowed");
		Persona mother = this.personas.newUser("r14-rel-mother");
		this.personas.linkGuardian(this.personas.newStudent(school, "r14-rel-child-2"), mother.userId(), "ACTIVE", false);
		UUID inquiry = inquire(mother, tutor, "Hello");
		// the list is a platform setting: never a relationship that may be a minor
		for (Object unsafe : List.of(List.of("MOTHER", "SIBLING"), List.of("OTHER"), List.of("AUNT_UNCLE"))) {
			assertThat(code(call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.platformAdmin(),
					body("key", "tutor_inquiry.adult_relationships", "scope", body("type", "PLATFORM"), "value", unsafe), 409)))
				.isEqualTo("tutor_inquiry.setting_unsafe");
		}
		// the derived column follows a change of the setting, guardian by guardian in small transactions
		call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.platformAdmin(),
				body("key", "tutor_inquiry.adult_relationships", "scope", body("type", "PLATFORM"), "value", List.of("FATHER", "LEGAL_GUARDIAN")), 200);
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject(
				"select adult_confirmed_at is null from users where id = ?", Boolean.class, mother.userId())).isTrue());
		clear("tutor_inquiry.adult_relationships");
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject(
				"select adult_confirmed_at is not null from users where id = ?", Boolean.class, mother.userId())).isTrue());
		// narrowing it applies at once, also to a conversation that exists
		call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.platformAdmin(),
				body("key", "tutor_inquiry.adult_relationships", "scope", body("type", "PLATFORM"), "value", List.of("FATHER")), 200);
		try {
			assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry, mother, null)).isEqualTo(404);
		}
		finally {
			clear("tutor_inquiry.adult_relationships");
		}
		await().atMost(java.time.Duration.ofSeconds(30))
			.untilAsserted(() -> assertThat(statusOf(HttpMethod.GET, API + "/" + inquiry, mother, null)).isEqualTo(200));
	}

}
