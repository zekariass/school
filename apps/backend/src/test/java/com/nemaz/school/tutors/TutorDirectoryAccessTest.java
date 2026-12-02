package com.nemaz.school.tutors;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M26, who may use the directory (Messaging_Rules R14, Database_Design 4.27): it ships off; a student, a former student and any
 * managed account have no directory at all (404, the same answer as for an unknown tutor, whether or not the directory is on);
 * only a verified adult may browse; anonymous callers are refused; and a visitor sees the tutors of their own country only.
 */
@IntegrationTest
class TutorDirectoryAccessTest extends TutorTestSupport {

	static final String DIR = "/api/v1/tutor-directory";

	private static final UUID NOBODY = UUID.fromString("00000000-0000-7000-8000-000000000001");

	/** Every read of the directory with the caller's answer. */
	private List<String> reads(UUID tutor) {
		return List.of(DIR + "/capabilities", DIR + "/search", DIR + "/tutors/" + tutor, DIR + "/areas", DIR + "/curriculum");
	}

	// --- shipped off --------------------------------------------------------------------------------------------------

	@Test
	void theDirectoryShipsOffAndAnAdultMeetsTheSwitchNotAnError() throws Exception {
		clearSetting(SettingScope.platform());
		Persona family = family("off-family");
		JsonNode capabilities = call(HttpMethod.GET, DIR + "/capabilities", family, null, 200);
		assertThat(capabilities.get("enabled").asBoolean()).isFalse();
		assertThat(capabilities.get("mayUse").asBoolean()).isFalse();
		for (String path : List.of(DIR + "/search", DIR + "/tutors/" + NOBODY, DIR + "/areas", DIR + "/curriculum")) {
			assertThat(code(call(HttpMethod.GET, path, family, null, 403))).as(path).isEqualTo("tutor.directory_disabled");
		}
		setDirectory(true);
		assertThat(call(HttpMethod.GET, DIR + "/capabilities", family, null, 200).get("mayUse").asBoolean()).isTrue();
		call(HttpMethod.GET, DIR + "/search?q=zz", family, null, 200);
	}

	@Test
	void aCountryThatSwitchesItOffIsClosedEvenWhenThePlatformIsOn() throws Exception {
		Persona family = family("ke-off-family");
		this.jdbc.update("update users set home_country_code = 'KE' where id = ?", family.userId());
		call(HttpMethod.GET, DIR + "/search", family, null, 200);
		this.settings.set("tutor_directory.enabled", SettingScope.country("KE"), this.json.valueToTree(false), this.personas.platformAdmin().userId());
		try {
			assertThat(code(call(HttpMethod.GET, DIR + "/search", family, null, 403))).isEqualTo("tutor.directory_disabled");
			assertThat(call(HttpMethod.GET, DIR + "/capabilities", family, null, 200).get("enabled").asBoolean()).isFalse();
		}
		finally {
			this.settings.clear("tutor_directory.enabled", SettingScope.country("KE"), this.personas.platformAdmin().userId());
		}
	}

	// --- students and children have no directory ------------------------------------------------------------------------

	@Test
	void aStudentAFormerStudentAndAManagedAccountMeetTheSameNotFoundOnEveryReadWhetherOrNotItIsOn() throws Exception {
		Persona listed = listed("students-tutor");
		// an ordinary (STANDARD) account that is, or ever was, a student profile
		Persona formerStudent = adult("students-former");
		this.personas.setDateOfBirth(formerStudent.userId(), LocalDate.now(java.time.ZoneOffset.UTC).minusYears(30));
		this.jdbc.update("insert into student_profiles (user_id) values (?)", formerStudent.userId());
		List<Persona> students = List.of(this.personas.get(Name.STUDENT_A1), this.personas.get(Name.STUDENT_A2), this.personas.get(Name.STUDENT_FORMER_A),
				this.personas.get(Name.STUDENT_B1), formerStudent);
		for (boolean on : new boolean[] { true, false }) {
			setDirectory(on);
			for (Persona student : students) {
				for (String path : reads(listed.userId())) {
					assertThat(code(call(HttpMethod.GET, path, student, null, 404))).as(path + " on=" + on).isEqualTo("tutor.directory_not_found");
				}
			}
		}
		// the same answer an adult gets for a tutor who is not there at all
		setDirectory(true);
		assertThat(code(call(HttpMethod.GET, DIR + "/tutors/" + NOBODY, family("students-family"), null, 404))).isEqualTo("tutor.directory_not_found");
		// and a student never becomes a tutor either
		assertThat(code(call(HttpMethod.GET, TUTORS + "/me", students.getFirst(), null, 404))).isEqualTo("tutor.profile_not_found");
	}

	// --- verified adults only -------------------------------------------------------------------------------------------

	@Test
	void onlyAVerifiedAdultMayBrowse() throws Exception {
		Persona verifiedByBirth = family("adult-born");
		// an adult nobody has verified: a phone but no known date of birth, no school-verified link
		Persona unknown = adult("adult-unknown");
		// a known minor, even with a verified phone
		Persona minor = adult("adult-minor");
		this.personas.setDateOfBirth(minor.userId(), LocalDate.now(java.time.ZoneOffset.UTC).minusYears(16));
		// an adult by birth whose phone was never verified
		Persona noPhone = family("adult-nophone");
		this.jdbc.update("update users set phone_verified_at = null where id = ?", noPhone.userId());
		// exactly eighteen today, and a day short of eighteen
		Persona eighteen = adult("adult-18");
		this.personas.setDateOfBirth(eighteen.userId(), LocalDate.now(java.time.ZoneOffset.UTC).minusYears(18));
		Persona almost = adult("adult-17");
		this.personas.setDateOfBirth(almost.userId(), LocalDate.now(java.time.ZoneOffset.UTC).minusYears(18).plusDays(1));
		// guardians: an ACTIVE link counts (a school vouched for the adult), a pending, restricted or revoked one does not
		Persona guardian = this.personas.get(Name.GUARDIAN_A1);
		Persona pending = this.personas.get(Name.GUARDIAN_PENDING_A1);
		Persona restricted = this.personas.get(Name.GUARDIAN_RESTRICTED_A1);
		Persona revoked = this.personas.get(Name.GUARDIAN_REVOKED_A1);
		for (Persona allowed : List.of(verifiedByBirth, eighteen, guardian)) {
			call(HttpMethod.GET, DIR + "/search?q=zz", allowed, null, 200);
			assertThat(call(HttpMethod.GET, DIR + "/capabilities", allowed, null, 200).get("mayUse").asBoolean()).isTrue();
		}
		for (Persona refused : List.of(unknown, minor, noPhone, almost, pending, restricted, revoked, this.personas.get(Name.PLAIN_USER),
				this.personas.get(Name.UNRELATED_ADULT), this.personas.get(Name.TEACHER_LEAD_A))) {
			for (String path : List.of(DIR + "/search", DIR + "/tutors/" + NOBODY, DIR + "/areas", DIR + "/curriculum")) {
				assertThat(code(call(HttpMethod.GET, path, refused, null, 403))).as(path).isEqualTo("tutor.directory_not_available");
			}
			JsonNode capabilities = call(HttpMethod.GET, DIR + "/capabilities", refused, null, 200);
			assertThat(capabilities.get("mayUse").asBoolean()).isFalse();
			assertThat(capabilities.get("reason").asString()).isEqualTo("NOT_VERIFIED_ADULT");
		}
		// a guardian whose date of birth shows a minor is not an adult whatever the link says
		Persona youngGuardian = this.personas.get(Name.GUARDIAN_OF_A2);
		call(HttpMethod.GET, DIR + "/search?q=zz", youngGuardian, null, 200);
		this.personas.setDateOfBirth(youngGuardian.userId(), LocalDate.now(java.time.ZoneOffset.UTC).minusYears(15));
		try {
			call(HttpMethod.GET, DIR + "/search?q=zz", youngGuardian, null, 403);
		}
		finally {
			this.jdbc.update("update users set date_of_birth = null where id = ?", youngGuardian.userId());
		}
	}

	@Test
	void aLockedOrSuspendedAccountAndAnAnonymousCallerAreRefused() throws Exception {
		call(HttpMethod.GET, DIR + "/search", null, null, 401);
		call(HttpMethod.GET, DIR + "/capabilities", null, null, 401);
		call(HttpMethod.GET, DIR + "/tutors/" + NOBODY, null, null, 401);
		call(HttpMethod.GET, DIR + "/search", this.personas.get(Name.SUSPENDED_USER), null, 401);
	}

	@Test
	void aTutorOfAnotherCountryIsNotFoundAndACountryOnlySeesItsOwnTutors() throws Exception {
		Persona tutor = listed("country-tutor");
		Persona et = family("country-et");
		Persona ke = family("country-ke");
		this.jdbc.update("update users set home_country_code = 'KE' where id = ?", ke.userId());
		call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), et, null, 200);
		assertThat(code(call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), ke, null, 404))).isEqualTo("tutor.directory_not_found");
		// the tutor moves to the other country (a fixture: the API locks the country after a submission)
		this.jdbc.update("update tutor_profiles set country_code = 'KE' where user_id = ?", tutor.userId());
		assertThat(code(call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), et, null, 404))).isEqualTo("tutor.directory_not_found");
		call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), ke, null, 200);
	}

}
