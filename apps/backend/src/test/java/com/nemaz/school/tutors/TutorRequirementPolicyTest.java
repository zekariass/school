package com.nemaz.school.tutors;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a verification requirement is mandatory is the platform's configuration (owner decision of 3 December 2026): who may change
 * it, what is audited, and that an edit changes the next submission and verification but revokes nothing.
 */
@IntegrationTest
class TutorRequirementPolicyTest extends TutorTestSupport {

	private static final String POLICE = "POLICE_CLEARANCE";

	private static final String NATIONAL_ID = "NATIONAL_ID";

	private static final String REQUIREMENTS = "/api/v1/platform/tutors/requirements/ET";

	/** The reference rows are shared by every test class: put them back as the seed has them. */
	@AfterEach
	void restoreTheSeededRequirements() {
		this.jdbc.update("update verification_requirements set is_mandatory = true, sort_order = 10 where country_code = 'ET' and code = ?", NATIONAL_ID);
		this.jdbc.update("update verification_requirements set is_mandatory = false, sort_order = 20 where country_code = 'ET' and code = ?", POLICE);
	}

	private Persona admin() {
		return this.personas.platformAdmin();
	}

	private JsonNode change(String code, Object body, int status) throws Exception {
		return call(HttpMethod.PATCH, REQUIREMENTS + "/" + code, admin(), body, status);
	}

	private boolean mandatory(String code) {
		return this.jdbc.queryForObject("select is_mandatory from verification_requirements where country_code = 'ET' and code = ?", Boolean.class, code);
	}

	@Test
	void thePlatformAdministratorListsAndChangesTheRequirementsOfACountry() throws Exception {
		JsonNode list = call(HttpMethod.GET, REQUIREMENTS, admin(), null, 200);
		assertThat(codes(list)).containsExactly(NATIONAL_ID, POLICE);
		assertThat(list.get(0).get("mandatory").asBoolean()).isTrue();
		assertThat(list.get(1).get("mandatory").asBoolean()).isFalse();
		assertThat(list.get(1).get("requiresDocument").asBoolean()).isTrue();
		assertThat(list.get(1).get("name").asString()).isEqualTo("Police clearance certificate");
		JsonNode changed = change(POLICE, Map.of("mandatory", true, "sortOrder", 5), 200);
		assertThat(changed.get("mandatory").asBoolean()).isTrue();
		assertThat(changed.get("sortOrder").asInt()).isEqualTo(5);
		assertThat(codes(call(HttpMethod.GET, REQUIREMENTS, admin(), null, 200))).containsExactly(POLICE, NATIONAL_ID);
		// a value left out stays
		assertThat(change(POLICE, Map.of("sortOrder", 30), 200).get("mandatory").asBoolean()).isTrue();
		assertThat(mandatory(POLICE)).isTrue();
		assertThat(call(HttpMethod.GET, "/api/v1/platform/tutors/requirements/XX", admin(), null, 200).size()).isZero();
		assertThat(code(change("NOTHING", Map.of("mandatory", true), 404))).isEqualTo("tutor.requirement_not_found");
		assertThat(code(call(HttpMethod.PATCH, "/api/v1/platform/tutors/requirements/XX/" + POLICE, admin(), Map.of("mandatory", true), 404)))
			.isEqualTo("tutor.requirement_not_found");
		change(POLICE, Map.of("sortOrder", -1), 400);
		change(POLICE, Map.of("sortOrder", 40000), 400);
		// nothing but these two can change, and nothing can be deleted or added
		assertThat(statusOf(HttpMethod.DELETE, REQUIREMENTS + "/" + POLICE, admin())).isIn(404, 405);
		assertThat(statusOf(HttpMethod.POST, REQUIREMENTS, admin())).isIn(404, 405);
		assertThat(this.jdbc.queryForObject("select count(*) from verification_requirements where country_code = 'ET'", Integer.class)).isEqualTo(2);
	}

	@Test
	void onlyThePlatformAdministratorMayReadOrChangeThem() throws Exception {
		Persona moderator = this.personas.withRole("tr-moderator", RoleCodes.PLATFORM_MODERATOR, com.nemaz.school.common.security.AccessScope.platform());
		UUID school = this.personas.newSchool("tr-school");
		for (Persona who : List.of(moderator, this.personas.schoolAdmin(school, "tr-admin"), tutor("tr-tutor"), adult("tr-adult"))) {
			assertThat(statusOf(HttpMethod.GET, REQUIREMENTS, who)).as(who.name()).isEqualTo(403);
			call(HttpMethod.PATCH, REQUIREMENTS + "/" + POLICE, who, Map.of("mandatory", true), 403);
		}
		assertThat(statusOf(HttpMethod.GET, REQUIREMENTS, null)).isEqualTo(401);
		assertThat(mandatory(POLICE)).isFalse();
	}

	@Test
	void aCountryAlwaysKeepsAMandatoryDocument() throws Exception {
		assertThat(code(change(NATIONAL_ID, Map.of("mandatory", false), 409))).isEqualTo("tutor.requirement_last_mandatory");
		assertThat(mandatory(NATIONAL_ID)).isTrue();
		change(POLICE, Map.of("mandatory", true), 200);
		change(NATIONAL_ID, Map.of("mandatory", false), 200);
		assertThat(code(change(POLICE, Map.of("mandatory", false), 409))).isEqualTo("tutor.requirement_last_mandatory");
	}

	@Test
	void aChangeIsAuditedWithIdsAndCodesAndAnUnchangedOneIsNot() throws Exception {
		UUID requirement = this.jdbc.queryForObject("select id from verification_requirements where country_code = 'ET' and code = ?", UUID.class, POLICE);
		String count = "select count(*) from audit_logs where action = 'tutor.requirement.update' and target_id = ?";
		int before = this.jdbc.queryForObject(count, Integer.class, requirement);
		change(POLICE, Map.of("mandatory", false, "sortOrder", 20), 200);
		change(POLICE, Map.of(), 200);
		assertThat(this.jdbc.queryForObject(count, Integer.class, requirement)).isEqualTo(before);
		change(POLICE, Map.of("mandatory", true), 200);
		assertThat(this.jdbc.queryForObject(count, Integer.class, requirement)).isEqualTo(before + 1);
		JsonNode metadata = this.json.readTree(this.jdbc.queryForObject(
				"select metadata::text from audit_logs where action = 'tutor.requirement.update' and target_id = ? order by id desc limit 1", String.class,
				requirement));
		assertThat(metadata.get("country").asString()).isEqualTo("ET");
		assertThat(metadata.get("requirement").asString()).isEqualTo(POLICE);
		assertThat(metadata.get("mandatory").asBoolean()).isTrue();
		assertThat(metadata.get("previousMandatory").asBoolean()).isFalse();
		assertThat(metadata.toString()).doesNotContain("Police clearance");
	}

	@Test
	void aNewMandatoryRequirementAppliesToTheNextSubmissionAndRevokesNobody() throws Exception {
		Persona verified = verified("tr-verified").tutor();
		Persona drafting = tutor("tr-drafting");
		attachDocument(drafting, NATIONAL_ID);
		change(POLICE, Map.of("mandatory", true), 200);
		// the verified tutor stays verified, and no request was opened for them
		JsonNode view = get(TUTORS + "/me/verification", verified);
		assertThat(view.get("profileStatus").asString()).isEqualTo("VERIFIED");
		assertThat(view.get("requestStatus").asString()).isEqualTo("VERIFIED");
		// the tutor still collecting documents must now add it
		assertThat(get(TUTORS + "/me/verification", drafting).get("canSubmit").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/verification/submit", drafting, null, 409))).isEqualTo("tutor.documents_missing");
		attachDocument(drafting, POLICE);
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", drafting, null, 200);
	}

	@Test
	void aRequestAlreadyWaitingNeedsTheNewRequirementWhenItIsVerified() throws Exception {
		Submitted waiting = submitted("tr-waiting");
		Persona tutor = waiting.tutor();
		UUID request = waiting.requestId();
		Persona reviewer = reviewer("tr-reviewer");
		accept(reviewer, request, NATIONAL_ID);
		change(POLICE, Map.of("mandatory", true), 200);
		assertThat(code(decide(reviewer, request, Map.of("decision", "VERIFY"), 409))).isEqualTo("tutor.documents_not_accepted");
		decide(reviewer, request, Map.of("decision", "NEEDS_INFO", "reasonCode", "INCOMPLETE"), 200);
		attachDocument(tutor, POLICE);
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200);
		accept(reviewer, request, POLICE);
		decide(reviewer, request, Map.of("decision", "VERIFY"), 200);
	}

	@Test
	void makingItOptionalAgainLetsAWaitingRequestBeVerifiedWithoutIt() throws Exception {
		change(POLICE, Map.of("mandatory", true), 200);
		Persona tutor = tutor("tr-optional");
		attachDocument(tutor, NATIONAL_ID);
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 409);
		change(POLICE, Map.of("mandatory", false), 200);
		JsonNode view = call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200);
		UUID request = UUID.fromString(view.get("requestId").asString());
		Persona reviewer = reviewer("tr-optional-reviewer");
		accept(reviewer, request, NATIONAL_ID);
		decide(reviewer, request, Map.of("decision", "VERIFY"), 200);
	}

	private int statusOf(HttpMethod method, String url, Persona as) throws Exception {
		return perform(method, url, as, null).andReturn().getResponse().getStatus();
	}

	private JsonNode get(String url, Persona as) throws Exception {
		return call(HttpMethod.GET, url, as, null, 200);
	}

	private void attachDocument(Persona tutor, String requirement) throws Exception {
		attach(tutor, requirement, readyDocument(tutor), 200);
	}

	private void accept(Persona reviewer, UUID request, String requirement) throws Exception {
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + requirement, reviewer, Map.of("decision", "ACCEPTED"), 200);
	}

	private JsonNode decide(Persona reviewer, UUID request, Object body, int status) throws Exception {
		return call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, body, status);
	}

	private static List<String> codes(JsonNode list) {
		java.util.ArrayList<String> codes = new java.util.ArrayList<>();
		list.forEach((r) -> codes.add(r.get("code").asString()));
		return codes;
	}

}
