package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.support.DomainEventRecorder;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutors.application.TutorDocumentExpiry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Adding and retiring verification requirements per country, and the validity period of a document (U-62, D51, D58): a police clearance
 * that expires stops the tutor being offered for teaching children until a renewed document is accepted; a mandatory document that
 * expires sends the tutor back to be verified again. Nothing here changes a tutor except at the day the document stops counting.
 */
@IntegrationTest
class TutorRequirementsClearanceTest extends TutorTestSupport {

	private static final String POLICE = "POLICE_CLEARANCE";

	private static final String NATIONAL_ID = "NATIONAL_ID";

	private static final String REQUIREMENTS = "/api/v1/platform/tutors/requirements/";

	@Autowired
	TutorSafeguardingChecks safeguarding;

	@Autowired
	TutorDocumentExpiry job;

	@Autowired
	DomainEventRecorder events;

	/** The reference rows are shared by every test class: put them back as the seed has them, and remove what the tests added. */
	@AfterEach
	void restoreTheSeededRequirements() {
		this.jdbc.update("delete from tutor_verification_documents where requirement_id in (select id from verification_requirements where code like 'TST\\_%')");
		this.jdbc.update("delete from verification_requirements where code like 'TST\\_%'");
		this.jdbc.update("""
				update verification_requirements set is_mandatory = true, sort_order = 10, required_for_minors = false, active = true, retired_at = null,
				       validity_months = null where country_code = 'ET' and code = ?""", NATIONAL_ID);
		this.jdbc.update("""
				update verification_requirements set is_mandatory = false, sort_order = 20, required_for_minors = true, active = true, retired_at = null,
				       validity_months = null where country_code = 'ET' and code = ?""", POLICE);
		this.jdbc.update("delete from verification_requirements where country_code = 'KE'");
		try {
			this.settings.clear(TutorDocumentExpiry.REMINDER_DAYS_KEY, SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
	}

	// --- helpers -------------------------------------------------------------------------------------------------------

	private Persona admin() {
		return this.personas.platformAdmin();
	}

	private JsonNode create(String country, Object body, int status) throws Exception {
		return call(HttpMethod.POST, REQUIREMENTS + country, admin(), body, status);
	}

	private JsonNode patch(String code, Object body, int status) throws Exception {
		return call(HttpMethod.PATCH, REQUIREMENTS + "ET/" + code, admin(), body, status);
	}

	private JsonNode retire(String code, int status) throws Exception {
		return call(HttpMethod.POST, REQUIREMENTS + "ET/" + code + "/retire", admin(), null, status);
	}

	private JsonNode restore(String code, int status) throws Exception {
		return call(HttpMethod.POST, REQUIREMENTS + "ET/" + code + "/restore", admin(), null, status);
	}

	private JsonNode list() throws Exception {
		return call(HttpMethod.GET, REQUIREMENTS + "ET", admin(), null, 200);
	}

	private static List<String> codes(JsonNode list) {
		java.util.ArrayList<String> codes = new java.util.ArrayList<>();
		list.forEach((r) -> codes.add(r.get("code").asString()));
		return codes;
	}

	private JsonNode verification(Persona tutor) throws Exception {
		return call(HttpMethod.GET, TUTORS + "/me/verification", tutor, null, 200);
	}

	private static List<String> requirementCodes(JsonNode verification) {
		return codes(verification.get("requirements"));
	}

	private ZoneId zone() {
		return ZoneId.of(this.jdbc.queryForObject("select default_timezone from countries where code = 'ET'", String.class));
	}

	/** Today in the country, by the test clock. */
	private LocalDate today() {
		return LocalDate.now(this.clock.withZone(zone()));
	}

	private void moveTo(LocalDate day) {
		this.clock.moveTo(day.atStartOfDay(zone()).toInstant().plus(Duration.ofHours(10)));
	}

	private void setValidity(String code, int months) throws Exception {
		patch(code, Map.of("validityMonths", months), 200);
	}

	private void accept(Persona reviewer, UUID request, String requirement, LocalDate issuedOn, int status) throws Exception {
		Map<String, Object> body = (issuedOn == null) ? map("decision", "ACCEPTED") : map("decision", "ACCEPTED", "issuedOn", issuedOn.toString());
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + requirement, reviewer, body, status);
	}

	private JsonNode decide(Persona reviewer, UUID request, Object body, int status) throws Exception {
		return call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, body, status);
	}

	private UUID submit(Persona tutor) throws Exception {
		return id(call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200), "requestId");
	}

	/**
	 * A VERIFIED tutor with an accepted police clearance issued on {@code issuedOn} (the police clearance has a twelve month validity). The
	 * verified request is returned.
	 */
	private Cleared verifiedWithClearance(String label, LocalDate issuedOn) throws Exception {
		setValidity(POLICE, 12);
		Persona tutor = tutor(label);
		attach(tutor, NATIONAL_ID, readyDocument(tutor), 200);
		attach(tutor, POLICE, readyDocument(tutor), 200);
		UUID request = submit(tutor);
		Persona reviewer = reviewer(label + "-reviewer");
		accept(reviewer, request, NATIONAL_ID, null, 200);
		accept(reviewer, request, POLICE, issuedOn, 200);
		decide(reviewer, request, map("decision", "VERIFY"), 200);
		return new Cleared(tutor, request, expiryOf(request, POLICE));
	}

	/** A verified tutor, the verified request and the day the police clearance stops counting. */
	private record Cleared(Persona tutor, UUID request, LocalDate expires) {
	}

	private LocalDate expiryOf(UUID request, String requirement) {
		return this.jdbc.queryForObject("""
				select d.expires_on from tutor_verification_documents d join verification_requirements q on q.id = d.requirement_id
				 where d.request_id = ? and q.code = ?""", LocalDate.class, request, requirement);
	}

	private int notices(UUID user, String type) {
		return this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = ?", Integer.class, user, type);
	}

	private String status(Persona tutor) {
		return profileColumn(tutor, "verification_status");
	}

	// --- adding requirements -------------------------------------------------------------------------------------------

	@Test
	void aPlatformAdministratorAddsARequirementToACountryAndItIsAskedFromTheNextTutor() throws Exception {
		Persona drafting = tutor("rq-drafting");
		Persona verified = verified("rq-verified").tutor();
		JsonNode created = create("ET", map("code", "TST_VETTING", "names", map("en", "Vetting letter", "am", "የምርመራ ደብዳቤ"), "mandatory", true), 201);
		assertThat(created.get("code").asString()).isEqualTo("TST_VETTING");
		assertThat(created.get("name").asString()).isEqualTo("Vetting letter");
		assertThat(created.get("names").get("am").asString()).isEqualTo("የምርመራ ደብዳቤ");
		assertThat(created.get("mandatory").asBoolean()).isTrue();
		assertThat(created.get("requiresDocument").asBoolean()).isTrue();
		assertThat(created.get("requiredForMinors").asBoolean()).isFalse();
		assertThat(created.get("active").asBoolean()).isTrue();
		assertThat(absent(created, "validityMonths")).isTrue();
		// it goes after the last one by default
		assertThat(created.get("sortOrder").asInt()).isEqualTo(30);
		assertThat(codes(list())).containsExactly(NATIONAL_ID, POLICE, "TST_VETTING");
		// the next submission needs it; a verified tutor is not touched
		assertThat(requirementCodes(verification(drafting))).contains("TST_VETTING");
		attach(drafting, NATIONAL_ID, readyDocument(drafting), 200);
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/verification/submit", drafting, null, 409))).isEqualTo("tutor.documents_missing");
		attach(drafting, "TST_VETTING", readyDocument(drafting), 200);
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", drafting, null, 200);
		assertThat(verification(verified).get("profileStatus").asString()).isEqualTo("VERIFIED");
		// audited with ids and codes, never the names
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'tutor.requirement.create' order by id desc limit 1", String.class);
		assertThat(metadata).contains("TST_VETTING").doesNotContain("Vetting letter");
	}

	@Test
	void aRequirementIsCheckedBeforeItIsAdded() throws Exception {
		create("ET", map("code", "TST_ONE", "names", map("en", "One")), 201);
		assertThat(code(create("ET", map("code", "TST_ONE", "names", map("en", "Again")), 409))).isEqualTo("tutor.requirement_exists");
		create("ET", map("code", "bad code", "names", map("en", "Bad")), 400);
		create("ET", map("code", "TST_NO_ENGLISH", "names", map("sw", "x")), 400);
		create("ET", map("code", "TST_LANG", "names", map("en", "Fine", "zz", "Unknown language")), 400);
		create("ET", map("code", "TST_LONG", "names", map("en", "x".repeat(121))), 400);
		create("ET", map("code", "TST_VALIDITY", "names", map("en", "Fine"), "validityMonths", 0), 400);
		assertThat(code(create("ET", map("code", "TST_NODOC", "names", map("en", "No document"), "requiresDocument", false, "requiredForMinors", true), 400)))
			.isEqualTo("tutor.requirement_needs_document");
		assertThat(code(create("ET", map("code", "TST_NODOC", "names", map("en", "No document"), "requiresDocument", false, "validityMonths", 12), 400)))
			.isEqualTo("tutor.requirement_needs_document");
		create("ET", map("code", "TST_NODOC_OK", "names", map("en", "Declaration"), "requiresDocument", false), 201);
		assertThat(code(create("XX", map("code", "TST_ONE", "names", map("en", "One")), 400))).isEqualTo("tutor.country_not_available");
		// a requirement can carry a validity period and the minors rule from the start
		JsonNode full = create("ET", map("code", "TST_FULL", "names", map("en", "Full"), "requiredForMinors", true, "validityMonths", 24, "sortOrder", 5), 201);
		assertThat(full.get("validityMonths").asInt()).isEqualTo(24);
		assertThat(full.get("requiredForMinors").asBoolean()).isTrue();
		assertThat(codes(list()).get(0)).isEqualTo("TST_FULL");
	}

	@Test
	void aCountryWithoutRequirementsGetsAMandatoryDocumentFirst() throws Exception {
		assertThat(this.jdbc.queryForObject("select count(*) from verification_requirements where country_code = 'KE'", Integer.class)).isZero();
		assertThat(code(create("KE", map("code", "TST_OPTIONAL", "names", map("en", "Optional")), 409))).isEqualTo("tutor.requirement_last_mandatory");
		assertThat(code(create("KE", map("code", "TST_NODOC", "names", map("en", "No document"), "mandatory", true, "requiresDocument", false), 409)))
			.isEqualTo("tutor.requirement_last_mandatory");
		create("KE", map("code", "TST_ID", "names", map("en", "National ID"), "mandatory", true), 201);
		create("KE", map("code", "TST_EXTRA", "names", map("en", "Extra")), 201);
	}

	// --- retiring requirements -----------------------------------------------------------------------------------------

	@Test
	void aRetiredRequirementIsAskedOfNobodyAndCanComeBack() throws Exception {
		Persona drafting = tutor("rt-drafting");
		Persona verified = verified("rt-verified").tutor();
		create("ET", map("code", "TST_RETIRE", "names", map("en", "Retire me"), "mandatory", true), 201);
		attach(drafting, NATIONAL_ID, readyDocument(drafting), 200);
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/verification/submit", drafting, null, 409))).isEqualTo("tutor.documents_missing");
		JsonNode retired = retire("TST_RETIRE", 200);
		assertThat(retired.get("active").asBoolean()).isFalse();
		assertThat(retired.has("retiredAt")).isTrue();
		assertThat(codes(list()).getLast()).isEqualTo("TST_RETIRE");
		// the tutor is not asked for it any more, cannot attach to it, and the submission goes through
		assertThat(requirementCodes(verification(drafting))).doesNotContain("TST_RETIRE");
		assertThat(code(call(HttpMethod.PUT, TUTORS + "/me/verification/documents/TST_RETIRE", drafting, map("mediaId", readyDocument(drafting)), 404)))
			.isEqualTo("tutor.requirement_not_found");
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", drafting, null, 200);
		assertThat(verification(verified).get("profileStatus").asString()).isEqualTo("VERIFIED");
		// retiring again changes nothing (no second audit row); a retired requirement cannot be edited, only restored
		int audited = this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutor.requirement.retire'", Integer.class);
		retire("TST_RETIRE", 200);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutor.requirement.retire'", Integer.class)).isEqualTo(audited);
		assertThat(code(patch("TST_RETIRE", map("mandatory", false), 409))).isEqualTo("tutor.requirement_retired");
		JsonNode back = restore("TST_RETIRE", 200);
		assertThat(back.get("active").asBoolean()).isTrue();
		assertThat(back.get("mandatory").asBoolean()).isTrue();
		assertThat(requirementCodes(verification(tutor("rt-new")))).contains("TST_RETIRE");
		assertThat(code(retire("NOTHING", 404))).isEqualTo("tutor.requirement_not_found");
		assertThat(code(restore("NOTHING", 404))).isEqualTo("tutor.requirement_not_found");
	}

	@Test
	void aCountryKeepsAMandatoryDocumentWhenRequirementsAreRetired() throws Exception {
		assertThat(code(retire(NATIONAL_ID, 409))).isEqualTo("tutor.requirement_last_mandatory");
		// an optional one can be retired, and a second mandatory document lets the first go
		retire(POLICE, 200);
		create("ET", map("code", "TST_SECOND", "names", map("en", "Second"), "mandatory", true), 201);
		retire(NATIONAL_ID, 200);
		assertThat(code(retire("TST_SECOND", 409))).isEqualTo("tutor.requirement_last_mandatory");
		assertThat(code(patch("TST_SECOND", map("mandatory", false), 409))).isEqualTo("tutor.requirement_last_mandatory");
		// a retired mandatory requirement does not count: nothing else is left once the second goes
		restore(NATIONAL_ID, 200);
		retire("TST_SECOND", 200);
		assertThat(code(retire(NATIONAL_ID, 409))).isEqualTo("tutor.requirement_last_mandatory");
	}

	@Test
	void documentsAlreadyAcceptedForARetiredRequirementStayOnRecord() throws Exception {
		Cleared cleared = verifiedWithClearance("rr-tutor", today().minusMonths(1));
		UUID request = cleared.request();
		Persona tutor = cleared.tutor();
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
		retire(POLICE, 200);
		assertThat(this.jdbc.queryForObject("""
				select count(*) from tutor_verification_documents d join verification_requirements q on q.id = d.requirement_id
				 where d.request_id = ? and q.code = ? and d.status = 'ACCEPTED' and d.expires_on is not null""", Integer.class, request, POLICE)).isEqualTo(1);
		// a reviewer still reads it, marked retired; the tutor no longer sees it
		JsonNode detail = call(HttpMethod.GET, REVIEW + "/verification-requests/" + request, reviewer("rr-reader"), null, 200);
		JsonNode police = detail.get("documents").valueStream().filter((d) -> POLICE.equals(d.get("requirementCode").asString())).findFirst().orElseThrow();
		assertThat(police.get("retired").asBoolean()).isTrue();
		assertThat(police.get("status").asString()).isEqualTo("ACCEPTED");
		assertThat(requirementCodes(verification(tutor))).doesNotContain(POLICE);
		// nothing asks for the retired clearance for children: a tutor without one passes, and the verified one stays verified
		assertThat(this.safeguarding.mayTeachMinors(verified("rr-other").tutor().userId())).isTrue();
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		restore(POLICE, 200);
		assertThat(this.safeguarding.mayTeachMinors(verified("rr-third").tutor().userId())).isFalse();
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
	}

	// --- the validity period -------------------------------------------------------------------------------------------

	@Test
	void aValidityPeriodIsSetChangedAndClearedByAnAdministrator() throws Exception {
		assertThat(patch(POLICE, map("validityMonths", 12), 200).get("validityMonths").asInt()).isEqualTo(12);
		assertThat(list().get(1).get("validityMonths").asInt()).isEqualTo(12);
		patch(POLICE, map("validityMonths", 0), 400);
		patch(POLICE, map("validityMonths", 121), 400);
		assertThat(patch(POLICE, map("validityMonths", 6), 200).get("validityMonths").asInt()).isEqualTo(6);
		assertThat(absent(patch(POLICE, map("clearValidity", true), 200), "validityMonths")).isTrue();
		this.jdbc.update("update verification_requirements set requires_document = false where country_code = 'ET' and code = ?", POLICE);
		try {
			assertThat(code(patch(POLICE, map("validityMonths", 12), 400))).isEqualTo("tutor.requirement_needs_document");
		}
		finally {
			this.jdbc.update("update verification_requirements set requires_document = true where country_code = 'ET' and code = ?", POLICE);
		}
		Persona moderator = this.personas.withRole("vp-moderator", RoleCodes.PLATFORM_MODERATOR, com.nemaz.school.common.security.AccessScope.platform());
		call(HttpMethod.PATCH, REQUIREMENTS + "ET/" + POLICE, moderator, map("validityMonths", 3), 403);
	}

	@Test
	void theReviewerRecordsTheIssueDateAndTheDocumentCountsUntilIssueDatePlusTheValidity() throws Exception {
		setValidity(POLICE, 12);
		Persona tutor = tutor("vd-tutor");
		attach(tutor, NATIONAL_ID, readyDocument(tutor), 200);
		attach(tutor, POLICE, readyDocument(tutor), 200);
		UUID request = submit(tutor);
		Persona reviewer = reviewer("vd-reviewer");
		// the reviewer is asked for the issue date; it is the date on the document, never in the future, and it cannot be one that has expired
		JsonNode before = call(HttpMethod.GET, REVIEW + "/verification-requests/" + request, reviewer, null, 200);
		JsonNode police = before.get("documents").valueStream().filter((d) -> POLICE.equals(d.get("requirementCode").asString())).findFirst().orElseThrow();
		assertThat(police.get("validityMonths").asInt()).isEqualTo(12);
		assertThat(code(call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + POLICE, reviewer, map("decision", "ACCEPTED"), 400)))
			.isEqualTo("tutor.issue_date_required");
		assertThat(code(call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + POLICE, reviewer,
				map("decision", "ACCEPTED", "issuedOn", today().plusDays(1).toString()), 400))).isEqualTo("tutor.issue_date_invalid");
		assertThat(code(call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + POLICE, reviewer,
				map("decision", "ACCEPTED", "issuedOn", today().minusMonths(12).toString()), 409))).isEqualTo("tutor.document_expired");
		LocalDate issued = today().minusMonths(3).minusDays(5);
		JsonNode accepted = call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + POLICE, reviewer,
				map("decision", "ACCEPTED", "issuedOn", issued.toString()), 200);
		JsonNode document = accepted.get("documents").valueStream().filter((d) -> POLICE.equals(d.get("requirementCode").asString())).findFirst().orElseThrow();
		assertThat(document.get("issuedOn").asString()).isEqualTo(issued.toString());
		assertThat(document.get("expiresOn").asString()).isEqualTo(issued.plusMonths(12).toString());
		// a document of a requirement without a validity period needs no date and gets none
		accept(reviewer, request, NATIONAL_ID, null, 200);
		assertThat(expiryOf(request, NATIONAL_ID)).isNull();
		// a rejection takes the dates away again
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/" + POLICE, reviewer, map("decision", "REJECTED", "reasonCode", "UNREADABLE"), 200);
		assertThat(expiryOf(request, POLICE)).isNull();
		// the tutor sees the dates of an accepted document and whether it counts
		accept(reviewer, request, POLICE, issued, 200);
		decide(reviewer, request, map("decision", "VERIFY"), 200);
		JsonNode view = verification(tutor);
		JsonNode mine = view.get("requirements").valueStream().filter((r) -> POLICE.equals(r.get("code").asString())).findFirst().orElseThrow();
		assertThat(mine.get("validityMonths").asInt()).isEqualTo(12);
		assertThat(mine.get("requiredForMinors").asBoolean()).isTrue();
		assertThat(mine.get("document").get("expiresOn").asString()).isEqualTo(issued.plusMonths(12).toString());
		assertThat(mine.get("document").get("expired").asBoolean()).isFalse();
		// a new validity period changes nothing already accepted
		setValidity(POLICE, 1);
		assertThat(expiryOf(request, POLICE)).isEqualTo(issued.plusMonths(12));
	}

	@Test
	void aChangeRequestCarriesTheDatesAndAnExpiredDocumentNoLongerCountsWhenItIsVerified() throws Exception {
		Cleared cleared = verifiedWithClearance("vx-tutor", today().minusMonths(11));
		Persona tutor = cleared.tutor();
		// the tutor changes a qualification: the change request carries the accepted documents with their dates
		call(HttpMethod.POST, TUTORS + "/me/qualifications", tutor, map("type", "DEGREE", "title", "BSc"), 201);
		UUID change = id(verification(tutor), "requestId");
		assertThat(expiryOf(change, POLICE)).isEqualTo(cleared.expires());
		UUID qualification = this.jdbc.queryForObject("select id from tutor_qualifications where tutor_id = ?", UUID.class, tutor.userId());
		Persona reviewer = reviewer("vx-reviewer");
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + change + "/qualifications/" + qualification, reviewer, map("decision", "ACCEPTED"), 200);
		// on the expiry day a mandatory clearance no longer counts as accepted, so the request cannot be verified
		moveTo(cleared.expires());
		patch(POLICE, map("mandatory", true), 200);
		assertThat(code(decide(reviewer, change, map("decision", "VERIFY"), 409))).isEqualTo("tutor.documents_not_accepted");
		// when it is only needed for children the tutor is verified, and is not offered for children
		patch(POLICE, map("mandatory", false), 200);
		decide(reviewer, change, map("decision", "VERIFY"), 200);
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isFalse();
	}

	// --- reminders and expiry ------------------------------------------------------------------------------------------

	@Test
	void theTutorIsRemindedOncePerOffsetBeforeAClearanceExpiresAndToldOnceWhenItHas() throws Exception {
		Cleared cleared = verifiedWithClearance("rm-tutor", today().minusMonths(10));
		Persona tutor = cleared.tutor();
		LocalDate expires = cleared.expires();
		moveTo(expires.minusDays(40));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isZero();
		moveTo(expires.minusDays(29));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isEqualTo(1);
		moveTo(expires.minusDays(8));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isEqualTo(1);
		moveTo(expires.minusDays(7));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isEqualTo(2);
		moveTo(expires.minusDays(1));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isEqualTo(2);
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRED")).isZero();
		// the expiry day: told once, whatever the number of passes; the notices say nothing about the document
		moveTo(expires);
		this.job.run();
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRED")).isEqualTo(1);
		String texts = this.jdbc.queryForList("select title || ' ' || body from notifications where user_id = ?", String.class, tutor.userId()).toString().toLowerCase();
		assertThat(texts).doesNotContain("police").doesNotContain("clearance").doesNotContain(expires.toString());
		assertThat(this.jdbc.queryForList("select data::text from notifications where user_id = ? and type_code like 'TUTOR_DOCUMENT_%'", String.class, tutor.userId())
			.toString()).doesNotContain(POLICE);
	}

	@Test
	void theReminderOffsetsAreASetting() throws Exception {
		this.settings.set(TutorDocumentExpiry.REMINDER_DAYS_KEY, SettingScope.platform(), this.json.valueToTree(List.of(3)), admin().userId());
		Cleared cleared = verifiedWithClearance("rs-tutor", today().minusMonths(10));
		Persona tutor = cleared.tutor();
		LocalDate expires = cleared.expires();
		moveTo(expires.minusDays(20));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isZero();
		moveTo(expires.minusDays(3));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isEqualTo(1);
		// no offsets: no reminders (the expiry is still told)
		this.settings.set(TutorDocumentExpiry.REMINDER_DAYS_KEY, SettingScope.platform(), this.json.valueToTree(List.of()), admin().userId());
		moveTo(expires.minusDays(1));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isEqualTo(1);
		moveTo(expires);
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRED")).isEqualTo(1);
	}

	@Test
	void aClearanceThatExpiresStopsTheTutorBeingOfferedForChildrenUntilARenewedOneIsAccepted() throws Exception {
		Cleared cleared = verifiedWithClearance("mn-tutor", today().minusMonths(10));
		Persona tutor = cleared.tutor();
		LocalDate expires = cleared.expires();
		moveTo(expires.minusDays(1));
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
		// the rule holds the day the document stops counting, before any job ran
		moveTo(expires);
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isFalse();
		int changed = changes(tutor);
		this.job.run();
		assertThat(changes(tutor)).isEqualTo(changed + 1);
		this.job.run();
		assertThat(changes(tutor)).isEqualTo(changed + 1);
		// the clearance is not mandatory: the tutor stays verified and is shown to adults
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		assertThat(verification(tutor).get("requirements").valueStream().filter((r) -> POLICE.equals(r.get("code").asString())).findFirst().orElseThrow()
			.get("document").get("expired").asBoolean()).isTrue();
		// renewal: the tutor uploads a new document (the way back through review), a reviewer accepts it with the new issue date
		attach(tutor, POLICE, readyDocument(tutor), 200);
		JsonNode waiting = verification(tutor);
		assertThat(waiting.get("requestStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isFalse();
		UUID renewal = id(waiting, "requestId");
		Persona reviewer = reviewer("mn-reviewer");
		accept(reviewer, renewal, POLICE, today().minusDays(2), 200);
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isFalse();
		decide(reviewer, renewal, map("decision", "VERIFY"), 200);
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
		assertThat(expiryOf(renewal, POLICE)).isEqualTo(today().minusDays(2).plusMonths(12));
		// the next expiry is a new date: it is reminded again
		moveTo(expiryOf(renewal, POLICE).minusDays(6));
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isGreaterThanOrEqualTo(1);
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
	}

	@Test
	void aMandatoryDocumentThatExpiresSendsTheTutorBackToBeVerifiedAgain() throws Exception {
		setValidity(NATIONAL_ID, 6);
		// only the identity document matters here: nothing else is needed before teaching children
		patch(POLICE, map("requiredForMinors", false), 200);
		Persona tutor = tutor("md-tutor");
		attach(tutor, NATIONAL_ID, readyDocument(tutor), 200);
		UUID request = submit(tutor);
		Persona reviewer = reviewer("md-reviewer");
		accept(reviewer, request, NATIONAL_ID, today().minusMonths(2), 200);
		decide(reviewer, request, map("decision", "VERIFY"), 200);
		LocalDate expires = expiryOf(request, NATIONAL_ID);
		assertThat(expires).isEqualTo(today().minusMonths(2).plusMonths(6));
		moveTo(expires.minusDays(1));
		this.job.run();
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		moveTo(expires);
		this.job.run();
		this.job.run();
		// not verified any more: the ordinary NEEDS_INFO way, with the expired document rejected for the reason EXPIRED
		assertThat(status(tutor)).isEqualTo("PENDING_REVIEW");
		JsonNode view = verification(tutor);
		assertThat(view.get("requestStatus").asString()).isEqualTo("NEEDS_INFO");
		assertThat(view.get("origin").asString()).isEqualTo("EXPIRY");
		assertThat(view.get("reasonCode").asString()).isEqualTo("EXPIRED");
		assertThat(view.get("canEditDocuments").asBoolean()).isTrue();
		assertThat(view.get("canSubmit").asBoolean()).isFalse();
		JsonNode document = view.get("requirements").valueStream().filter((r) -> NATIONAL_ID.equals(r.get("code").asString())).findFirst().orElseThrow().get("document");
		assertThat(document.get("status").asString()).isEqualTo("REJECTED");
		assertThat(document.get("reasonCode").asString()).isEqualTo("EXPIRED");
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isFalse();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRED")).isEqualTo(1);
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 409))).isEqualTo("tutor.documents_rejected");
		// renewal: a new document, submitted, accepted with its issue date
		attach(tutor, NATIONAL_ID, readyDocument(tutor), 200);
		UUID renewal = submit(tutor);
		assertThat(renewal).isEqualTo(id(view, "requestId"));
		assertThat(code(call(HttpMethod.PUT, REVIEW + "/verification-requests/" + renewal + "/documents/" + NATIONAL_ID, reviewer, map("decision", "ACCEPTED"), 400)))
			.isEqualTo("tutor.issue_date_required");
		accept(reviewer, renewal, NATIONAL_ID, today(), 200);
		decide(reviewer, renewal, map("decision", "VERIFY"), 200);
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
		this.job.run();
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		// one request of the system, audited by ids and codes
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_verification_requests where tutor_id = ? and origin = 'EXPIRY'", Integer.class, tutor.userId())).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'tutor.document.expired' order by id desc limit 1", String.class))
			.contains("mandatory").doesNotContain("id-card");
	}

	@Test
	void aDocumentOfARequirementNothingDependsOnExpiresQuietly() throws Exception {
		setValidity(POLICE, 12);
		patch(POLICE, map("requiredForMinors", false), 200);
		Cleared cleared = verifiedWithClearance("qt-tutor", today().minusMonths(10));
		Persona tutor = cleared.tutor();
		LocalDate expires = cleared.expires();
		int changed = changes(tutor);
		moveTo(expires.minusDays(7));
		this.job.run();
		moveTo(expires);
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRING")).isZero();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRED")).isZero();
		assertThat(changes(tutor)).isEqualTo(changed);
		assertThat(status(tutor)).isEqualTo("VERIFIED");
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isTrue();
	}

	@Test
	void nobodyIsTouchedWhenTheDirectoryIsOffForTheirCountry() throws Exception {
		Cleared cleared = verifiedWithClearance("of-tutor", today().minusMonths(10));
		Persona tutor = cleared.tutor();
		moveTo(cleared.expires());
		setDirectory(false);
		this.job.run();
		assertThat(notices(tutor.userId(), "TUTOR_DOCUMENT_EXPIRED")).isZero();
		// the rule for children does not depend on the switch
		assertThat(this.safeguarding.mayTeachMinors(tutor.userId())).isFalse();
	}

	// --- who may do it -------------------------------------------------------------------------------------------------

	@Test
	void onlyThePlatformAdministratorMayAddRetireOrRestore() throws Exception {
		Persona moderator = this.personas.withRole("ar-moderator", RoleCodes.PLATFORM_MODERATOR, com.nemaz.school.common.security.AccessScope.platform());
		UUID school = this.personas.newSchool("ar-school");
		Map<String, Object> body = map("code", "TST_DENIED", "names", map("en", "Denied"));
		for (Persona who : List.of(moderator, this.personas.schoolAdmin(school, "ar-admin"), tutor("ar-tutor"), adult("ar-adult"))) {
			call(HttpMethod.POST, REQUIREMENTS + "ET", who, body, 403);
			call(HttpMethod.POST, REQUIREMENTS + "ET/" + POLICE + "/retire", who, null, 403);
			call(HttpMethod.POST, REQUIREMENTS + "ET/" + POLICE + "/restore", who, null, 403);
		}
		call(HttpMethod.POST, REQUIREMENTS + "ET", null, body, 401);
		call(HttpMethod.POST, REQUIREMENTS + "ET/" + POLICE + "/retire", null, null, 401);
		assertThat(this.jdbc.queryForObject("select count(*) from verification_requirements where code = 'TST_DENIED'", Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("select active from verification_requirements where country_code = 'ET' and code = ?", Boolean.class, POLICE)).isTrue();
	}

	private int changes(Persona tutor) {
		return (int) this.events.of(TutorListingChanged.class)
			.stream()
			.filter((e) -> e.tutorId().equals(tutor.userId()) && e.reason() == TutorListingChanged.Reason.VERIFICATION_CHANGED)
			.count();
	}

}
