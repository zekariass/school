package com.nemaz.school.tutors;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M25 onboarding: the directory ships off, who may become a tutor (adults only, never a student), a tutor's profile is their own,
 * and the profile data (subjects, languages, qualifications, text and photo).
 */
@IntegrationTest
class TutorOnboardingTest extends TutorTestSupport {

	private static final String CREATE = TUTORS + "/me";

	private JsonNode create(Persona who, int status) throws Exception {
		return call(HttpMethod.POST, CREATE, who, map("countryCode", COUNTRY, "adultConfirmed", true), status);
	}

	// --- shipped off ------------------------------------------------------------------------------------------------

	@Test
	void theDirectoryShipsOffAndNothingAboutTutorsIsAvailableWhileItIs() throws Exception {
		clearSetting(com.nemaz.school.tenancy.SettingScope.platform());
		Persona user = adult("off-user");
		JsonNode capabilities = call(HttpMethod.GET, TUTORS + "/capabilities", user, null, 200);
		assertThat(capabilities.get("enabled").asBoolean()).isFalse();
		assertThat(capabilities.get("eligible").asBoolean()).isFalse();
		assertThat(code(create(user, 403))).isEqualTo("tutor.directory_disabled");
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_profiles where user_id = ?", Integer.class, user.userId())).isZero();
		// a tutor made while it was on meets the same wall when it is switched off again
		setDirectory(true);
		Persona tutor = tutor("off-tutor");
		setDirectory(false);
		for (String path : List.of("/me", "/me/verification")) {
			assertThat(code(call(HttpMethod.GET, TUTORS + path, tutor, null, 403))).isEqualTo("tutor.directory_disabled");
		}
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 403))).isEqualTo("tutor.directory_disabled");
		// identity documents cannot be uploaded either
		assertThat(requestUpload(tutor, "VERIFICATION_DOC", "id.pdf", "application/pdf", 100, java.util.Map.of("type", "USER", "id", tutor.userId().toString()))
			.andReturn().getResponse().getStatus()).isEqualTo(403);
		assertThat(call(HttpMethod.GET, TUTORS + "/capabilities", tutor, null, 200).get("enabled").asBoolean()).isFalse();
	}

	@Test
	void aCountryCanOpenTheDirectoryOnItsOwn() throws Exception {
		clearSetting(com.nemaz.school.tenancy.SettingScope.platform());
		Persona user = adult("country-switch");
		this.settings.set("tutor_directory.enabled", com.nemaz.school.tenancy.SettingScope.country(COUNTRY), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		try {
			create(user, 201);
		}
		finally {
			clearSetting(com.nemaz.school.tenancy.SettingScope.country(COUNTRY));
		}
	}

	// --- who may be a tutor -----------------------------------------------------------------------------------------

	@Test
	void anAdultWithAnActiveVerifiedAccountCreatesAProfileOnce() throws Exception {
		Persona user = adult("onboard-adult");
		JsonNode capabilities = call(HttpMethod.GET, TUTORS + "/capabilities", user, null, 200);
		assertThat(capabilities.get("enabled").asBoolean()).isTrue();
		assertThat(capabilities.get("eligible").asBoolean()).isTrue();
		assertThat(capabilities.get("hasProfile").asBoolean()).isFalse();
		JsonNode profile = call(HttpMethod.POST, CREATE, user, map("countryCode", COUNTRY, "adultConfirmed", true, "headline", "  Maths  ",
				"bio", "I teach maths.", "yearsExperience", 6), 201);
		assertThat(id(profile, "tutorId")).isEqualTo(user.userId());
		assertThat(profile.get("headline").asString()).isEqualTo("Maths");
		assertThat(profile.get("verificationStatus").asString()).isEqualTo("UNVERIFIED");
		assertThat(profile.get("listingStatus").asString()).isEqualTo("DRAFT");
		assertThat(code(create(user, 409))).isEqualTo("tutor.profile_exists");
		assertThat(call(HttpMethod.GET, TUTORS + "/capabilities", user, null, 200).get("hasProfile").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, CREATE, user, null, 200).get("yearsExperience").asInt()).isEqualTo(6);
	}

	@Test
	void theDeclarationOfBeingAnAdultIsRequiredAndTheCountryMustBeOpenForTutors() throws Exception {
		Persona user = adult("onboard-declare");
		assertThat(code(call(HttpMethod.POST, CREATE, user, map("countryCode", COUNTRY, "adultConfirmed", false), 400)))
			.isEqualTo("tutor.adult_confirmation_required");
		assertThat(call(HttpMethod.POST, CREATE, user, map("countryCode", COUNTRY), 400).path("code").asString()).isNotEqualTo("tutor.profile_exists");
		// a country without verification requirements cannot onboard tutors
		assertThat(code(call(HttpMethod.POST, CREATE, user, map("countryCode", "KE", "adultConfirmed", true), 400))).isEqualTo("tutor.country_not_available");
		assertThat(code(call(HttpMethod.POST, CREATE, user, map("countryCode", "ZZ", "adultConfirmed", true), 400))).isEqualTo("tutor.country_not_available");
	}

	@Test
	void studentsAndAnyoneWhoWasOneAreRefused() throws Exception {
		for (Name student : List.of(Name.STUDENT_A1, Name.STUDENT_A2, Name.STUDENT_FORMER_A, Name.STUDENT_B1)) {
			assertThat(code(create(this.personas.get(student), 403))).as(student.name()).isEqualTo("tutor.not_eligible");
			assertThat(code(call(HttpMethod.GET, CREATE, this.personas.get(student), null, 404))).isEqualTo("tutor.profile_not_found");
			assertThat(call(HttpMethod.GET, TUTORS + "/capabilities", this.personas.get(student), null, 200).get("eligible").asBoolean()).isFalse();
		}
		// a standard account that has a student profile (an older student who got their own account) is refused too
		Persona once = adult("onboard-once-a-student");
		this.jdbc.update("insert into student_profiles (user_id) values (?)", once.userId());
		assertThat(code(create(once, 403))).isEqualTo("tutor.not_eligible");
	}

	@Test
	void aKnownDateOfBirthMustShowEighteenAndThePhoneMustBeVerified() throws Exception {
		Persona young = adult("onboard-young");
		this.personas.setDateOfBirth(young.userId(), LocalDate.now().minusYears(18).plusDays(1));
		assertThat(code(create(young, 403))).isEqualTo("tutor.not_eligible");
		Persona eighteen = adult("onboard-eighteen");
		this.personas.setDateOfBirth(eighteen.userId(), LocalDate.now().minusYears(18));
		create(eighteen, 201);
		Persona unverified = adult("onboard-unverified");
		this.jdbc.update("update users set phone_verified_at = null where id = ?", unverified.userId());
		assertThat(code(create(unverified, 403))).isEqualTo("tutor.not_eligible");
		Persona locked = adult("onboard-locked");
		this.jdbc.update("update users set status = 'LOCKED' where id = ?", locked.userId());
		call(HttpMethod.GET, CREATE, locked, null, 401);
	}

	@Test
	void everyAccountWithoutAProfileMeetsTheSameNotFound() throws Exception {
		Persona tutor = tutor("own-profile");
		for (Name name : List.of(Name.PLAIN_USER, Name.TEACHER_LEAD_A, Name.GUARDIAN_A1, Name.SCHOOL_ADMIN_A, Name.PLATFORM_ADMIN, Name.STUDENT_A1)) {
			assertThat(code(call(HttpMethod.GET, CREATE, this.personas.get(name), null, 404))).as(name.name()).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.PUT, CREATE + "/subjects", this.personas.get(name), map("subjects", List.of("Maths")), 404)))
				.isEqualTo("tutor.profile_not_found");
		}
		// the profile answered is always the caller's: there is no way to name another tutor
		assertThat(id(call(HttpMethod.GET, CREATE, tutor, null, 200), "tutorId")).isEqualTo(tutor.userId());
	}

	// --- the profile ---------------------------------------------------------------------------------------------------

	@Test
	void textSubjectsAndLanguagesAreCleanedAndBounded() throws Exception {
		Persona tutor = tutor("data-tutor");
		JsonNode updated = call(HttpMethod.PATCH, CREATE, tutor, map("headline", "Physics‮ tutor", "bio", "Plain text <b>only</b>", "yearsExperience", 12), 200);
		assertThat(updated.get("headline").asString()).isEqualTo("Physics tutor");
		assertThat(updated.get("bio").asString()).isEqualTo("Plain text <b>only</b>");
		call(HttpMethod.PATCH, CREATE, tutor, map("headline", "x".repeat(121)), 400);
		JsonNode subjects = call(HttpMethod.PUT, CREATE + "/subjects", tutor, map("subjects", List.of("Maths", "maths", " Physics ")), 200);
		assertThat(subjects.get("subjects").findValuesAsString("subjectName")).containsExactly("Maths", "Physics");
		assertThat(code(call(HttpMethod.PUT, CREATE + "/subjects", tutor, map("subjects", List.of("\u200B\u200B")), 400))).isEqualTo("tutor.subject_invalid");
		call(HttpMethod.PUT, CREATE + "/subjects", tutor, map("subjects", java.util.stream.IntStream.range(0, 21).mapToObj((i) -> "Subject " + i).toList()), 400);
		JsonNode languages = call(HttpMethod.PUT, CREATE + "/languages", tutor,
				map("languages", List.of(map("languageCode", "en", "proficiency", "FLUENT"), map("languageCode", "am", "proficiency", "NATIVE"))), 200);
		assertThat(languages.get("languages").findValuesAsString("languageCode")).containsExactly("am", "en");
		assertThat(code(call(HttpMethod.PUT, CREATE + "/languages", tutor,
				map("languages", List.of(map("languageCode", "en", "proficiency", "FLUENT"), map("languageCode", "en", "proficiency", "NATIVE"))), 400)))
			.isEqualTo("tutor.language_invalid");
		assertThat(code(call(HttpMethod.PUT, CREATE + "/languages", tutor, map("languages", List.of(map("languageCode", "xx", "proficiency", "NATIVE"))), 400)))
			.isEqualTo("tutor.language_invalid");
	}

	@Test
	void theListingPhotoIsTheTutorsOwnAvatarUploadAndOnlyReadyFilesAttach() throws Exception {
		Persona tutor = tutor("photo-tutor");
		Persona other = tutor("photo-other");
		UUID mine = avatar(tutor, "READY");
		UUID scanning = avatar(tutor, "PROCESSING");
		UUID theirs = avatar(other, "READY");
		JsonNode updated = call(HttpMethod.PATCH, CREATE, tutor, map("photoMediaId", mine), 200);
		assertThat(id(updated, "photoMediaId")).isEqualTo(mine);
		call(HttpMethod.PATCH, CREATE, tutor, map("photoMediaId", scanning), 409);
		// somebody else's upload is invisible
		assertThat(code(call(HttpMethod.PATCH, CREATE, tutor, map("photoMediaId", theirs), 404))).isEqualTo("media.not_found");
		assertThat(absent(call(HttpMethod.PATCH, CREATE, tutor, map("clearPhoto", true), 200), "photoMediaId")).isTrue();
	}

	@Test
	void aChangeOfTheListingTextRaisesItsRevisionAndNothingElseDoes() throws Exception {
		Persona tutor = tutor("rev-tutor");
		int start = call(HttpMethod.GET, CREATE, tutor, null, 200).get("contentRev").asInt();
		assertThat(call(HttpMethod.PATCH, CREATE, tutor, map("yearsExperience", 3), 200).get("contentRev").asInt()).isEqualTo(start);
		assertThat(call(HttpMethod.PATCH, CREATE, tutor, map("headline", "A new headline"), 200).get("contentRev").asInt()).isEqualTo(start + 1);
		// the same text again changes nothing
		assertThat(call(HttpMethod.PATCH, CREATE, tutor, map("headline", "A new headline"), 200).get("contentRev").asInt()).isEqualTo(start + 1);
	}

	@Test
	void theCountryChangesOnlyBeforeAFirstSubmission() throws Exception {
		Persona tutor = tutor("country-tutor");
		call(HttpMethod.PATCH, CREATE, tutor, map("countryCode", "KE"), 400);
		call(HttpMethod.PATCH, CREATE, tutor, map("countryCode", COUNTRY), 200);
		Submitted s = submitted("country-submitted");
		assertThat(code(call(HttpMethod.PATCH, CREATE, s.tutor(), map("countryCode", "KE"), 409))).isEqualTo("tutor.country_locked");
	}

	// --- qualifications ---------------------------------------------------------------------------------------------

	@Test
	void qualificationsAreTheTutorsOwnWithAtMostTwentyAndAnOptionalDocument() throws Exception {
		Persona tutor = tutor("qual-tutor");
		Persona other = tutor("qual-other");
		UUID doc = readyDocument(tutor);
		JsonNode added = call(HttpMethod.POST, CREATE + "/qualifications", tutor,
				map("type", "DEGREE", "title", "BSc Mathematics", "institution", "Addis Ababa University", "yearAwarded", 2014, "documentMediaId", doc), 201);
		JsonNode q = added.get("qualifications").get(0);
		assertThat(q.get("status").asString()).isEqualTo("PENDING");
		assertThat(id(q, "documentMediaId")).isEqualTo(doc);
		UUID qualification = id(q, "id");
		// the same file cannot serve twice, and another tutor's file is invisible
		assertThat(code(call(HttpMethod.POST, CREATE + "/qualifications", tutor, map("type", "DIPLOMA", "title", "Again", "documentMediaId", doc), 409)))
			.isEqualTo("tutor.document_in_use");
		assertThat(code(call(HttpMethod.POST, CREATE + "/qualifications", other, map("type", "DIPLOMA", "title", "Theirs", "documentMediaId", doc), 404)))
			.isEqualTo("media.not_found");
		JsonNode changed = call(HttpMethod.PATCH, CREATE + "/qualifications/" + qualification, tutor, map("title", "MSc Mathematics"), 200);
		assertThat(changed.get("qualifications").get(0).get("title").asString()).isEqualTo("MSc Mathematics");
		// another tutor can neither change nor remove it
		assertThat(code(call(HttpMethod.PATCH, CREATE + "/qualifications/" + qualification, other, map("title", "Mine now"), 404)))
			.isEqualTo("tutor.qualification_not_found");
		assertThat(code(call(HttpMethod.DELETE, CREATE + "/qualifications/" + qualification, other, null, 404))).isEqualTo("tutor.qualification_not_found");
		call(HttpMethod.DELETE, CREATE + "/qualifications/" + qualification, tutor, null, 204);
		assertThat(call(HttpMethod.GET, CREATE, tutor, null, 200).get("qualifications")).isEmpty();
		for (int i = 0; i < 20; i++) {
			call(HttpMethod.POST, CREATE + "/qualifications", tutor, map("type", "CERTIFICATE", "title", "Certificate " + i), 201);
		}
		assertThat(code(call(HttpMethod.POST, CREATE + "/qualifications", tutor, map("type", "CERTIFICATE", "title", "One too many"), 409)))
			.isEqualTo("tutor.qualification_limit");
	}

	// --- helpers -----------------------------------------------------------------------------------------------------

	private UUID avatar(Persona owner, String status) {
		UUID id = com.nemaz.school.common.id.Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, width, height)
				values (?, ?, 'AVATAR', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, ?, 10, 10)""", id, owner.userId(), owner.userId(),
				"users/" + owner.userId() + "/avatar/" + id + "/original", status);
		return id;
	}

}
