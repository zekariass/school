package com.nemaz.school.identity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Administrator provisioning of users: creation, duplicates, exact lookup, audit and sign-in. */
@IntegrationTest
class UserProvisioningApiTest extends AuthTestSupport {

	private static final String URL = "/api/v1/platform/users";

	private ResultActions create(Persona as, Map<String, Object> body) throws Exception {
		return this.mvc.perform(post(URL).with(as.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body)));
	}

	/** The phone or e-mail address goes in the body, never in a URL. */
	private org.springframework.test.web.servlet.RequestBuilder lookup(Persona as, Map<String, String> criterion) throws Exception {
		return post(URL + "/lookup").with(as.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(criterion));
	}

	@Test
	void createsAnActiveUserWithAVerifiedPhoneWhoCanSignInWithACode() throws Exception {
		Persona admin = this.personas.platformAdmin();
		String phone = Personas.newPhone();
		String national = "0" + phone.substring(4);
		JsonNode created = this.json.readTree(create(admin,
				Map.of("phone", national, "givenName", "Abebe", "familyName", "Kebede", "preferredLanguage", "am"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.displayName").value("Abebe Kebede"))
			.andExpect(jsonPath("$.maskedPhone").value(phone.substring(0, 5) + "****" + phone.substring(phone.length() - 3)))
			.andReturn()
			.getResponse()
			.getContentAsString());
		UUID id = UUID.fromString(created.get("id").asString());

		Map<String, Object> row = this.jdbc.queryForMap(
				"select phone_e164, phone_verified_at is not null as verified, status, account_type, given_name, family_name, "
						+ "preferred_language_code from users where id = ?", id);
		assertThat(row).containsEntry("phone_e164", phone)
			.containsEntry("verified", true)
			.containsEntry("status", "ACTIVE")
			.containsEntry("account_type", "STANDARD")
			.containsEntry("given_name", "Abebe")
			.containsEntry("family_name", "Kebede")
			.containsEntry("preferred_language_code", "am");

		// the new user can sign in by code: the request is accepted and a challenge exists
		requestOtp(phone).andExpect(status().isAccepted());
		assertThat(this.jdbc.queryForObject("select count(*) from otp_challenges where user_id = ?", Integer.class, id))
			.isEqualTo(1);

		assertThat(this.jdbc.queryForList(
				"select metadata::text from audit_logs where action = 'user.create' and target_id = ?", String.class, id))
			.singleElement()
			.satisfies((m) -> assertThat(m).doesNotContain(phone).contains("****"));
	}

	@Test
	void createsAUserByEmailAndNormalizesIt() throws Exception {
		Persona admin = this.personas.platformAdmin();
		String email = "New.Person." + UUID.randomUUID() + "@Example.com";
		create(admin, Map.of("email", email, "givenName", "Sara", "displayName", "Teacher Sara"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.displayName").value("Teacher Sara"));
		assertThat(this.jdbc.queryForObject(
				"select email_verified_at is not null from users where email = ?", Boolean.class, email.toLowerCase()))
			.isTrue();
	}

	@Test
	void rejectsDuplicatesAndBadInput() throws Exception {
		Persona admin = this.personas.platformAdmin();
		String phone = Personas.newPhone();
		create(admin, Map.of("phone", phone, "givenName", "Dup")).andExpect(status().isCreated());
		create(admin, Map.of("phone", phone, "givenName", "Dup2")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.phone_taken"));
		String email = "dup-" + UUID.randomUUID() + "@example.com";
		create(admin, Map.of("email", email, "givenName", "Dup")).andExpect(status().isCreated());
		create(admin, Map.of("email", email.toUpperCase(), "givenName", "Dup2")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.email_taken"));

		create(admin, Map.of("givenName", "Nobody")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.contact_required"));
		create(admin, Map.of("phone", "12", "givenName", "Bad")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.invalid_phone"));
		create(admin, Map.of("email", "not-an-email", "givenName", "Bad")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.invalid_email"));
		create(admin, Map.of("phone", Personas.newPhone(), "givenName", "Bad", "preferredLanguage", "zz"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("language.unknown"));
		Map<String, Object> noName = new HashMap<>();
		noName.put("phone", Personas.newPhone());
		create(admin, noName).andExpect(status().isBadRequest());
		// localized message
		this.mvc.perform(post(URL).with(admin.bearer()).header("Accept-Language", "am")
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("phone", phone, "givenName", "Dup"))))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("በዚህ ስልክ ቁጥር የተመዘገበ መለያ አስቀድሞ አለ።"));
	}

	@Test
	void creationIsIdempotentPerKey() throws Exception {
		Persona admin = this.personas.platformAdmin();
		String body = this.json.writeValueAsString(Map.of("phone", Personas.newPhone(), "givenName", "Once"));
		String key = UUID.randomUUID().toString();
		String first = this.mvc.perform(post(URL).with(admin.bearer()).header("Idempotency-Key", key)
			.contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		this.mvc.perform(post(URL).with(admin.bearer()).header("Idempotency-Key", key)
			.contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isCreated())
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
				.string("Idempotent-Replayed", "true"))
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json(first));
	}

	@Test
	void lookupIsAnExactMatchWithMaskedDestination() throws Exception {
		Persona admin = this.personas.platformAdmin();
		Persona target = this.personas.newUser("lookup-target");
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class,
				target.userId());
		this.mvc.perform(lookup(admin, Map.of("phone", phone)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(target.userId().toString()))
			.andExpect(jsonPath("$.displayName").value("lookup-target"))
			.andExpect(jsonPath("$.maskedDestination").value(phone.substring(0, 5) + "****" + phone.substring(phone.length() - 3)))
			.andExpect(jsonPath("$.status").value("ACTIVE"));
		// national format works too
		this.mvc.perform(lookup(admin, Map.of("phone", "0" + phone.substring(4))))
			.andExpect(status().isOk());
		// a prefix is not a match
		this.mvc.perform(lookup(admin, Map.of("phone", phone.substring(0, phone.length() - 1))))
			.andExpect(status().is4xxClientError());
		this.mvc.perform(lookup(admin, Map.of("phone", Personas.newPhone())))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("user.not_found"));
		this.mvc.perform(lookup(admin, Map.of())).andExpect(status().isBadRequest());
		this.mvc.perform(lookup(admin, Map.of("phone", phone, "email", "a@b.co")))
			.andExpect(status().isBadRequest());
		// by email
		String email = "lookup-" + UUID.randomUUID() + "@example.com";
		create(admin, Map.of("email", email, "givenName", "Mail")).andExpect(status().isCreated());
		this.mvc.perform(lookup(admin, Map.of("email", email.toUpperCase())))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.maskedDestination").value("l***" + email.substring(email.indexOf('@'))));
	}

	@Test
	void aUserIsReadableByIdWithAMaskedDestination() throws Exception {
		Persona admin = this.personas.platformAdmin();
		Persona target = this.personas.newUser("by-id");
		this.mvc.perform(get(URL + "/" + target.userId()).with(admin.bearer()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.displayName").value("by-id"))
			.andExpect(jsonPath("$.maskedDestination").value(org.hamcrest.Matchers.containsString("****")));
		this.mvc.perform(get(URL + "/" + UUID.randomUUID()).with(admin.bearer())).andExpect(status().isNotFound());
	}

	private String phoneOf(UUID userId) {
		return this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, userId);
	}

	@Test
	void anAdministratorBelowThePlatformFindsOnlyPeopleInsideTheirOwnScope() throws Exception {
		Persona platform = this.personas.platformAdmin();
		Persona orgAdmin = this.personas.get(Name.ORG_ADMIN);
		Persona countryAdminKe = this.personas.get(Name.COUNTRY_ADMIN_KE);
		// a teacher of a school that belongs to no organization, and a person who belongs to no school at all
		UUID otherSchool = this.personas.newSchool("lookup-other-school");
		UUID outsider = this.personas.newTeacher(otherSchool, "lookup-outsider");
		UUID nobody = this.personas.newUser("lookup-nobody").userId();
		for (UUID hidden : new UUID[] { outsider, nobody }) {
			// the organization administrator finds neither by phone nor by id: the answer is the one of an unknown person
			this.mvc.perform(lookup(orgAdmin, Map.of("phone", phoneOf(hidden)))).andExpect(status().isNotFound());
			this.mvc.perform(get(URL + "/" + hidden).with(orgAdmin.bearer())).andExpect(status().isNotFound());
			this.mvc.perform(lookup(countryAdminKe, Map.of("phone", phoneOf(hidden)))).andExpect(status().isNotFound());
			this.mvc.perform(get(URL + "/" + hidden).with(countryAdminKe.bearer())).andExpect(status().isNotFound());
			// the platform administrator finds them
			this.mvc.perform(lookup(platform, Map.of("phone", phoneOf(hidden)))).andExpect(status().isOk());
			this.mvc.perform(get(URL + "/" + hidden).with(platform.bearer())).andExpect(status().isOk());
		}
		// ... the same person as seen by an administrator whose scope covers the school
		Persona schoolOfOutsiderCountry = this.personas.get(Name.COUNTRY_ADMIN_ET);
		this.mvc.perform(lookup(schoolOfOutsiderCountry, Map.of("phone", phoneOf(outsider)))).andExpect(status().isOk());
		this.mvc.perform(get(URL + "/" + outsider).with(schoolOfOutsiderCountry.bearer())).andExpect(status().isOk());
	}

	@Test
	void anOrganizationAdministratorFindsPeopleWhoHoldARoleOrAMembershipInTheirOrganization() throws Exception {
		Persona orgAdmin = this.personas.get(Name.ORG_ADMIN);
		Persona schoolAdminA = this.personas.get(Name.SCHOOL_ADMIN_A);
		Persona teacherA = this.personas.get(Name.TEACHER_LEAD_A);
		Persona studentA = this.personas.get(Name.STUDENT_A1);
		Persona schoolAdminB = this.personas.get(Name.SCHOOL_ADMIN_B);
		for (Persona inside : new Persona[] { schoolAdminA, teacherA, studentA, schoolAdminB }) {
			if (phoneOf(inside.userId()) != null) {
				this.mvc.perform(lookup(orgAdmin, Map.of("phone", phoneOf(inside.userId())))).andExpect(status().isOk());
			}
			this.mvc.perform(get(URL + "/" + inside.userId()).with(orgAdmin.bearer())).andExpect(status().isOk());
		}
		// the independent school of the other country is outside the organization
		Persona keAdmin = this.personas.get(Name.COUNTRY_ADMIN_KE);
		this.mvc.perform(get(URL + "/" + keAdmin.userId()).with(orgAdmin.bearer())).andExpect(status().isNotFound());
		// every answer is audited with ids only
		assertThat(this.jdbc.queryForObject(
				"select count(*) from audit_logs where action = 'user.lookup' and actor_user_id = ? and target_id = ?", Integer.class,
				orgAdmin.userId(), teacherA.userId())).isGreaterThanOrEqualTo(2);
		assertThat(this.jdbc.queryForObject(
				"select count(*) from audit_logs where action = 'user.lookup' and coalesce(metadata::text, '') like ?", Integer.class,
				"%" + phoneOf(teacherA.userId()) + "%")).isZero();
	}

	@Test
	void creatingAUserWhoseContactExistsAnswersLikeANewAccountForAdministratorsBelowThePlatform() throws Exception {
		Persona platform = this.personas.platformAdmin();
		Persona orgAdmin = this.personas.get(Name.ORG_ADMIN);
		UUID outsider = this.personas.newTeacher(this.personas.newSchool("create-outsider-school"), "Real Name Of Outsider");
		String phone = phoneOf(outsider);
		String national = "0" + phone.substring(4);
		String masked = phone.substring(0, 5) + "****" + phone.substring(phone.length() - 3);
		// a new contact: 201 with the typed name and the masked contact
		JsonNode fresh = this.json.readTree(create(orgAdmin, Map.of("phone", Personas.newPhone(), "givenName", "Typed", "familyName", "Name"))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		// an existing contact: the same status and shape, the existing id, nothing of the account but the typed values
		JsonNode found = this.json.readTree(create(orgAdmin, Map.of("phone", national, "givenName", "Typed", "familyName", "Name"))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		assertThat(found.get("id").asString()).isEqualTo(outsider.toString());
		assertThat(found.get("displayName").asString()).isEqualTo("Typed Name");
		assertThat(found.get("maskedPhone").asString()).isEqualTo(masked);
		assertThat(found.size()).isEqualTo(fresh.size());
		assertThat(found.toString()).doesNotContain("Real Name Of Outsider");
		assertThat(this.jdbc.queryForObject("select display_name from users where id = ?", String.class, outsider))
			.isEqualTo("Real Name Of Outsider");
		// found by e-mail while another phone is typed: the typed phone is what is shown
		String email = "create-existing-" + UUID.randomUUID() + "@example.com";
		this.jdbc.update("update users set email = ?, email_verified_at = now() where id = ?", email, outsider);
		String typedPhone = Personas.newPhone();
		JsonNode byEmail = this.json.readTree(create(orgAdmin, Map.of("email", email, "phone", typedPhone, "givenName", "Typed"))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		assertThat(byEmail.get("maskedPhone").asString()).isEqualTo(typedPhone.substring(0, 5) + "****" + typedPhone.substring(typedPhone.length() - 3));
		// the platform administrator keeps the plain answer
		create(platform, Map.of("phone", national, "givenName", "Typed")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.phone_taken"));
		// it is charged to the lookup limit: 30 per 15 minutes
		Persona busy = this.personas.withRole("create-busy-org-admin", "ORGANIZATION_ADMIN",
				com.nemaz.school.common.security.AccessScope.organization(this.personas.fixture().organization()));
		for (int i = 0; i < 30; i++) {
			create(busy, Map.of("phone", national, "givenName", "Typed")).andExpect(status().isCreated());
		}
		create(busy, Map.of("phone", national, "givenName", "Typed")).andExpect(status().isTooManyRequests());
	}

	@Test
	void creatingAUserWhoseAccountIsNotActiveIsRefusedNeutrallyAndAudited() throws Exception {
		Persona orgAdmin = this.personas.get(Name.ORG_ADMIN);
		UUID locked = this.personas.createUser("Locked Person", "LOCKED");
		create(orgAdmin, Map.of("phone", "0" + phoneOf(locked).substring(4), "givenName", "Typed")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.contact_unavailable"));
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'user.attach_refused' and actor_user_id = ? and target_id = ?",
				Integer.class, orgAdmin.userId(), locked)).isEqualTo(1);
	}

	@Test
	void lookupMissesAndOutOfScopeAnswersAreAuditedToo() throws Exception {
		Persona orgAdmin = this.personas.get(Name.ORG_ADMIN);
		UUID outsider = this.personas.newTeacher(this.personas.newSchool("audit-outsider-school"), "audit-outsider");
		this.mvc.perform(lookup(orgAdmin, Map.of("phone", Personas.newPhone()))).andExpect(status().isNotFound());
		this.mvc.perform(lookup(orgAdmin, Map.of("phone", phoneOf(outsider)))).andExpect(status().isNotFound());
		this.mvc.perform(get(URL + "/" + outsider).with(orgAdmin.bearer())).andExpect(status().isNotFound());
		assertThat(this.jdbc.queryForList("select metadata->>'result' from audit_logs where action = 'user.lookup' and outcome = 'FAILURE' and actor_user_id = ? order by occurred_at desc limit 3",
				String.class, orgAdmin.userId())).containsExactlyInAnyOrder("NOT_FOUND", "OUT_OF_SCOPE", "OUT_OF_SCOPE");
	}

	@Test
	void aSchoolAdminWithoutRoleManagementCannotCreateOrLookUp() throws Exception {
		Persona schoolAdmin = this.personas.get(Name.SCHOOL_ADMIN_A);
		create(schoolAdmin, Map.of("phone", Personas.newPhone(), "givenName", "No")).andExpect(status().isForbidden());
		this.mvc.perform(lookup(schoolAdmin, Map.of("phone", Personas.newPhone())))
			.andExpect(status().isForbidden());
	}

}
