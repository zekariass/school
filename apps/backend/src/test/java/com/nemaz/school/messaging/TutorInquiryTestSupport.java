package com.nemaz.school.messaging;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.consent.PlatformNotices;
import com.nemaz.school.consent.PlatformNotices.Notice;
import com.nemaz.school.support.ControllableTutorListingStatus;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * The tutor inquiry tests (Messaging_Rules R14): the directory switched on for the platform (and off again afterwards), listed
 * tutors made directly in the database (verified, approved, with two subjects and the tutor terms accepted; the onboarding has its
 * own tests in the tutors module), verified adults made like the platform makes them (a verified phone and a date of birth: the
 * database derives {@code adult_confirmed_at}), and the calls of the tutor inquiry API.
 */
public abstract class TutorInquiryTestSupport extends MessagingTestSupport {

	static final String API = "/api/v1/tutor-inquiries";

	static final String COUNTRY = "ET";

	static final List<String> SETTINGS = List.of("tutor_inquiry.daily_new_per_user", "tutor_inquiry.live_per_tutor_and_user",
			"tutor_inquiry.weekly_new_people_per_tutor", "tutor_inquiry.first_message_max_chars", "tutor_inquiry.auto_close_days",
			"tutor_inquiry.flag.minor_first_replies_per_week", "tutor_inquiry.flag.contact_notices_per_week",
			"tutor_inquiry.adult_relationships");

	@Autowired
	protected PlatformNotices notices;

	@Autowired
	protected ControllableTutorListingStatus listings;

	@BeforeEach
	void directoryOn() {
		this.settings.set("tutor_directory.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
	}

	@AfterEach
	void directoryOffAndDefaults() {
		clear("tutor_directory.enabled");
		SETTINGS.forEach(this::clear);
		this.listings.reset();
	}

	protected void clear(String key) {
		try {
			this.settings.clear(key, SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (ApiException ex) {
			// nothing to clear
		}
	}

	protected void platformSetting(String key, Object value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	// --- people -------------------------------------------------------------------------------------------------------

	/** A verified adult without any link to a school: a verified phone and a date of birth 40 years ago. */
	protected Persona adult(String label) {
		Persona p = this.personas.newUser(label);
		this.personas.setDateOfBirth(p.userId(), LocalDate.now(ZoneOffset.UTC).minusYears(40));
		return p;
	}

	/** A tutor in the directory: VERIFIED, LISTED, subscribed, accepting learners, subjects Maths and Physics, the terms in force accepted. */
	protected Persona listedTutor(String label) {
		Persona tutor = this.personas.newUser(label);
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status,
				                            listed_at, listing_content_rev, listing_approved_rev, accepting_learners)
				values (?, ?, 'Maths and physics', 'Ten years of teaching.', now(), 'VERIFIED', now(), 'LISTED', now(), 1, 1, true)""",
				tutor.userId(), COUNTRY);
		this.jdbc.update("insert into tutor_subjects (tutor_id, subject_name) values (?, 'Maths'), (?, 'Physics')", tutor.userId(), tutor.userId());
		// a live paid run of the listing subscription, as a verified payment makes it (M27 part B)
		this.jdbc.update("""
				insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
				select id, 'TUTOR', ?, 'ACTIVE', now() - interval '1 day', now() + interval '10 years', now() + interval '10 years 7 days'
				  from subscription_plans where code = 'TUTOR_PRO'""", tutor.userId());
		UUID terms = this.notices.current(Notice.TUTOR_TERMS, COUNTRY, "en").orElseThrow().versionId();
		this.notices.accept(tutor.userId(), Notice.TUTOR_TERMS, COUNTRY, terms);
		return tutor;
	}

	protected UUID familyNotice() {
		return this.notices.current(Notice.TUTOR_FAMILY_NOTICE, COUNTRY, "en").orElseThrow().versionId();
	}

	// --- calls --------------------------------------------------------------------------------------------------------

	protected JsonNode start(Persona who, Persona tutor, String role, String band, String text, int status) throws Exception {
		return call(HttpMethod.POST, API, who, body("tutorId", tutor.userId(), "inquirerRole", role, "ageBand", band, "subjectName", "Maths",
				"body", text, "clientRequestId", UUID.randomUUID(), "familyNoticeVersionId", familyNotice()), status);
	}

	/** A parent asks about a child of lower secondary age; returns the new inquiry's id. */
	protected UUID inquire(Persona who, Persona tutor, String text) throws Exception {
		return UUID.fromString(start(who, tutor, "PARENT", "LOWER_SECONDARY", text, 201).get("summary").get("id").asString());
	}

	protected JsonNode sendTo(Persona who, UUID inquiry, String text, int status) throws Exception {
		return call(HttpMethod.POST, API + "/" + inquiry + "/messages", who, body("body", text, "clientMessageId", UUID.randomUUID()), status);
	}

	protected JsonNode messagesOfInquiry(Persona who, UUID inquiry) throws Exception {
		return call(HttpMethod.GET, API + "/" + inquiry + "/messages", who, null, 200);
	}

	protected UUID conversationOf(UUID inquiry) {
		return this.jdbc.queryForObject("select conversation_id from tutor_inquiries where id = ?", UUID.class, inquiry);
	}

	protected String statusOf(UUID inquiry) {
		return this.jdbc.queryForObject("select status from tutor_inquiries where id = ?", String.class, inquiry);
	}

}
