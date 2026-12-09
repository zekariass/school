package com.nemaz.school.tutors;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.MediaTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * The tutor tests: the directory switched on for the platform (and off again afterwards, so every other test class meets the
 * shipped default), tutors made through the real API, and identity documents inserted as READY media rows (the upload pipeline has
 * its own tests; the real scan flow is covered once in {@link TutorMediaPolicyTest}).
 */
abstract class TutorTestSupport extends MediaTestSupport {

	static final String COUNTRY = "ET";

	static final String TUTORS = "/api/v1/tutors";

	static final String REVIEW = "/api/v1/platform/tutors";

	@Autowired
	protected SettingsService settings;

	@BeforeEach
	void directoryOn() {
		setDirectory(true);
	}

	/** Areas and curriculum made by the tests leave the shared reference data as they found it (other tests count regions and systems). */
	@AfterEach
	void removeReferenceRows() {
		String areas = "select id from administrative_areas where code ~ '^[TK][0-9a-f]{12}$'";
		String systems = "select id from education_systems where code ~ '^(SYS|KE)_[QS][0-9A-F]{8,10}$'";
		String versions = "select id from curriculum_versions where education_system_id in (" + systems + ")";
		this.jdbc.update("update tutor_subjects set curriculum_subject_id = null, level_from_id = null, level_to_id = null, curriculum_version_id = null"
				+ " where curriculum_version_id in (" + versions + ")");
		this.jdbc.update("delete from academic_levels where curriculum_version_id in (" + versions + ")");
		this.jdbc.update("delete from curriculum_subjects where curriculum_version_id in (" + versions + ")");
		this.jdbc.update("delete from curriculum_versions where id in (" + versions + ")");
		this.jdbc.update("delete from education_systems where id in (" + systems + ")");
		this.jdbc.update("delete from tutor_locations where administrative_area_id in (" + areas + ")");
		this.jdbc.update("delete from administrative_areas where parent_id is not null and code ~ '^[TK][0-9a-f]{12}$'");
		this.jdbc.update("delete from administrative_areas where code ~ '^[TK][0-9a-f]{12}$'");
	}

	@AfterEach
	void directoryOff() {
		clearSetting(SettingScope.platform());
		clearSetting(SettingScope.country(COUNTRY));
	}

	protected void setDirectory(boolean on) {
		this.settings.set(com.nemaz.school.tutors.application.TutorAccess.SETTING, SettingScope.platform(), this.json.valueToTree(on),
				this.personas.platformAdmin().userId());
	}

	/** Removes the override of the scope when there is one (the shipped default is off). */
	protected void clearSetting(SettingScope scope) {
		try {
			this.settings.clear(com.nemaz.school.tutors.application.TutorAccess.SETTING, scope, this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
	}

	/** The API leaves out what is null. */
	protected static boolean absent(JsonNode node, String field) {
		return node.path(field).isMissingNode() || node.path(field).isNull();
	}

	// --- calls --------------------------------------------------------------------------------------------------------

	protected ResultActions perform(HttpMethod method, String url, Persona as, Object body) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url);
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		if (as != null) {
			builder = builder.with(as.bearer());
		}
		return this.mvc.perform(builder);
	}

	/** Calls and asserts the status; returns the parsed body (null when empty). */
	protected JsonNode call(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isEqualTo(status);
		String content = response.getContentAsString();
		return content.isBlank() ? null : this.json.readTree(content);
	}

	protected static Map<String, Object> map(Object... keysAndValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keysAndValues.length; i += 2) {
			map.put((String) keysAndValues[i], keysAndValues[i + 1]);
		}
		return map;
	}

	protected static String code(JsonNode problem) {
		return problem.path("code").asString();
	}

	protected static UUID id(JsonNode node, String field) {
		return UUID.fromString(node.get(field).asString());
	}

	// --- people -------------------------------------------------------------------------------------------------------

	/** An adult account without a tutor profile. */
	protected Persona adult(String label) {
		return this.personas.newUser(label);
	}

	/** A tutor (a profile through the API), not yet verified. */
	protected Persona tutor(String label) throws Exception {
		Persona p = adult(label);
		call(HttpMethod.POST, TUTORS + "/me", p, map("countryCode", COUNTRY, "adultConfirmed", true, "headline", "Maths for everyone",
				"bio", "Ten years of teaching maths and physics."), 201);
		acceptTerms(p);
		return p;
	}

	/** M27a: the tutor accepts the tutor terms in force (needed before the listing is submitted). */
	protected void acceptTerms(Persona tutor) throws Exception {
		JsonNode terms = call(HttpMethod.GET, TUTORS + "/me/terms", tutor, null, 200);
		call(HttpMethod.POST, TUTORS + "/me/terms/accept", tutor, map("versionId", terms.get("versionId").asString()), 200);
	}

	protected Persona reviewer(String label) {
		return this.personas.platformModerator(label);
	}

	// --- documents ----------------------------------------------------------------------------------------------------

	/** A media row of the tutor's own account: purpose VERIFICATION_DOC, in the given state, uploaded by the tutor. */
	protected UUID document(Persona owner, String status) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status,
				                   original_filename, page_count)
				values (?, ?, 'VERIFICATION_DOC', 'USER', ?, 'school-media-test', ?, 'application/pdf', 'DOCUMENT', 1000, ?, 'id-card.pdf', 1)""", id,
				owner.userId(), owner.userId(), "users/" + owner.userId() + "/verification-doc/" + id + "/original", status);
		return id;
	}

	protected UUID readyDocument(Persona owner) {
		return document(owner, "READY");
	}

	protected JsonNode attach(Persona tutor, String requirement, UUID media, int status) throws Exception {
		return call(HttpMethod.PUT, TUTORS + "/me/verification/documents/" + requirement, tutor, map("mediaId", media), status);
	}

	/** A tutor who attached the mandatory identity document and submitted: returns the tutor and the request id. */
	protected Submitted submitted(String label) throws Exception {
		Persona tutor = tutor(label);
		UUID media = readyDocument(tutor);
		attach(tutor, "NATIONAL_ID", media, 200);
		JsonNode view = call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200);
		assertThat(view.get("requestStatus").asString()).isEqualTo("PENDING_REVIEW");
		return new Submitted(tutor, id(view, "requestId"), media);
	}

	record Submitted(Persona tutor, UUID requestId, UUID media) {
	}

	/** A tutor who is VERIFIED (submitted and verified by a reviewer). */
	protected Submitted verified(String label) throws Exception {
		Submitted s = submitted(label);
		Persona reviewer = reviewer(label + "-reviewer");
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + s.requestId() + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + s.requestId() + "/decision", reviewer, map("decision", "VERIFY"), 200);
		return s;
	}

	/**
	 * A tutor who is VERIFIED, whose listing (headline and bio from {@link #tutor}) a reviewer approved and who has a live listing
	 * subscription (a paid run for ten years, as a payment would have made it): in the directory. Use {@link #approved} for the same
	 * tutor without a subscription.
	 */
	protected Persona listed(String label) throws Exception {
		Persona tutor = approved(label);
		subscribe(tutor);
		return tutor;
	}

	/** A tutor who is VERIFIED and whose listing a reviewer approved, with no listing subscription: not in the directory (M27). */
	protected Persona approved(String label) throws Exception {
		Submitted s = verified(label);
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", s.tutor(), null, 200);
		approveListing(s.tutor());
		return s.tutor();
	}

	/** A live paid run of the listing subscription for ten years (the row a verified payment makes; the lifecycle tests use the API). */
	protected void subscribe(Persona tutor) {
		subscribe(tutor.userId());
	}

	protected void subscribe(UUID tutorId) {
		this.jdbc.update("""
				insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
				select id, 'TUTOR', ?, 'ACTIVE', now() - interval '1 day', now() + interval '10 years', now() + interval '10 years 7 days'
				  from subscription_plans where code = 'TUTOR_PRO'""", tutorId);
	}

	/** Approves the revision the tutor's listing is at now (it must be waiting for review). */
	protected void approveListing(Persona tutor) throws Exception {
		int rev = call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("contentRev").asInt();
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/listing/decision", reviewer("approver-" + tutor.userId().toString().substring(0, 8)),
				map("decision", "APPROVE", "contentRev", rev), 204);
	}

	/** A verified adult for the directory: a verified phone and a date of birth showing 40. */
	protected Persona family(String label) {
		Persona p = adult(label);
		this.personas.setDateOfBirth(p.userId(), java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(40));
		return p;
	}

	/** An AVATAR upload of the owner in the given status (the tutor's listing photo is one). */
	protected UUID avatar(Persona owner, String status) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, width, height)
				values (?, ?, 'AVATAR', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, ?, 10, 10)""", id, owner.userId(), owner.userId(),
				"users/" + owner.userId() + "/avatar/" + id + "/original", status);
		return id;
	}

	/** An administrative area of the tutor country (level 3) with a unique code; {@code parent} may be null. */
	protected UUID area(String name, UUID parent) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into administrative_areas (id, country_code, parent_id, level, code, name_i18n) values (?, ?, ?, 3, ?, ?::jsonb)", id, COUNTRY, parent,
				"T" + id.toString().replace("-", "").substring(20), "{\"en\": \"" + name + "\"}");
		return id;
	}

	protected UUID area(String name) {
		return area(name, null);
	}

	protected String profileColumn(Persona tutor, String column) {
		return this.jdbc.queryForObject("select " + column + "::text from tutor_profiles where user_id = ?", String.class, tutor.userId());
	}

}
