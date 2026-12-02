package com.nemaz.school.idcards;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.attendance.QrTestSupport;
import com.nemaz.school.support.IdCardsSwitch;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ID cards of M35: issue, reissue and revoke with the QR being the M7e attendance credential (a random token, never the student
 * number, shown once), the scanner's verdict on a revoked card, templates, expiry, staff cards, the printing batch, who may read and
 * who may change what, and that nothing ships on.
 */
@IntegrationTest
class IdCardApiTest extends QrTestSupport {

	@Autowired
	PlatformConfigurationService configuration;

	private Setup cardsSchool(String label) {
		Setup s = setup(label);
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, s.schoolId());
		methods(s, ALL_METHODS.toArray(String[]::new));
		atNoon();
		return s;
	}

	private JsonNode template(Setup s, Map<String, Object> body) throws Exception {
		return call(HttpMethod.POST, s.api() + "/id-card-templates", s.admin(), body, 201);
	}

	private JsonNode issueCard(Setup s, UUID student) throws Exception {
		return call(HttpMethod.POST, s.api() + "/students/" + student + "/id-cards", s.admin(), null, 201);
	}

	private static String token(JsonNode issued) {
		return issued.get("qrPayload").asString();
	}

	private static UUID cardId(JsonNode issued) {
		return UUID.fromString(issued.get("card").get("id").asString());
	}

	private Map<String, Object> credentialOf(UUID cardId) {
		return this.jdbc.queryForMap("select id, student_id, staff_id, token_hash, revoked_at, revoked_reason, expires_at from attendance_credentials where id_card_id = ?",
				cardId);
	}

	// --- the card and its QR -------------------------------------------------------------------------------

	@Test
	void aCardCarriesARandomQrThatIsNotTheStudentNumberAndIsShownOnce() throws Exception {
		Setup s = cardsSchool("Card issue school");
		this.jdbc.update("update school_students set student_number = 'S-100' where student_id = ?", s.s1());
		template(s, Map.of("name", "Pupil card"));
		MockHttpServletResponse response = perform(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		JsonNode issued = this.json.readTree(response.getContentAsString());
		String qr = token(issued);
		// 128 random bits as base64url: not the number, not derived from it, not the card number
		assertThat(qr).matches("^[A-Za-z0-9_-]{22}$").isNotEqualTo("S-100").doesNotContain("S-100");
		JsonNode card = issued.get("card");
		assertThat(card.get("cardNo").asString()).isEqualTo("ID-000001");
		assertThat(card.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(card.get("hasQr").asBoolean()).isTrue();
		assertThat(card.get("displayName").asString()).isEqualTo("Abel");
		assertThat(card.get("studentNumber").asString()).isEqualTo("S-100");
		assertThat(card.get("classNames")).hasSize(1);
		assertThat(card.get("classNames").get(0).asString()).isEqualTo("1A");
		assertThat(card.get("validUntil").asString()).isEqualTo(today().plusMonths(12).toString());
		assertThat(card.get("subjectType").asString()).isEqualTo("STUDENT");
		assertThat(response.getContentAsString()).doesNotContain("token_hash");

		// the QR is the attendance credential of M7e: stored as a keyed hash only, linked both ways, expiring with the card
		Map<String, Object> credential = credentialOf(cardId(issued));
		assertThat(credential.get("student_id")).isEqualTo(s.s1());
		assertThat(credential.get("revoked_at")).isNull();
		assertThat((String) credential.get("token_hash")).isEqualTo(tokenHash(PEPPER_T1, qr)).doesNotContain(qr);
		assertThat(this.jdbc.queryForObject("select credential_id from id_cards where id = ?", UUID.class, cardId(issued))).isEqualTo(credential.get("id"));
		assertThat(((java.sql.Timestamp) credential.get("expires_at")).toInstant())
			.isEqualTo(today().plusMonths(12).plusDays(1).atStartOfDay(ADDIS).toInstant());

		// the scanner accepts it like any attendance card (first name and avatar only)
		JsonNode scanned = scan(s, s.lead(), qr, 200);
		assertThat(scanned.get("result").asString()).isEqualTo("ACCEPTED");
		assertThat(scanned.get("person").get("firstName").asString()).isEqualTo("Abel");

		// one live card: a second issue is refused, the list never shows the QR
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 409))).contains("idcard.card_exists");
		String listing = get(s.api() + "/students/" + s.s1() + "/id-cards", s.admin()).toString();
		assertThat(listing).doesNotContain(qr).contains("ID-000001");
		assertThat(get(cards(s) + "/" + cardId(issued), s.admin()).toString()).doesNotContain(qr);
	}

	private String cards(Setup s) {
		return s.api() + "/id-cards";
	}

	@Test
	void reissuingRevokesTheOldCardAndItsCredentialInOneTransactionAndTheOldQrFailsAtTheScanner() throws Exception {
		Setup s = cardsSchool("Card reissue school");
		template(s, Map.of("name", "Pupil card"));
		JsonNode first = issueCard(s, s.s1());
		JsonNode second = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards/reissue", s.admin(), Map.of("reason", "LOST"), 201);
		assertThat(token(second)).isNotEqualTo(token(first));
		assertThat(second.get("card").get("cardNo").asString()).isEqualTo("ID-000002");
		assertThat(this.jdbc.queryForMap("select status, revoked_reason, revoked_by from id_cards where id = ?", cardId(first)))
			.containsEntry("status", "REPLACED")
			.containsEntry("revoked_reason", "LOST")
			.containsEntry("revoked_by", s.admin().userId());
		assertThat(credentialOf(cardId(first))).containsEntry("revoked_reason", "LOST");
		assertThat(credentialOf(cardId(first)).get("revoked_at")).isNotNull();
		assertThat(credentialOf(cardId(second)).get("revoked_at")).isNull();
		assertThat(count("select count(*) from id_cards where student_id = ? and status = 'ACTIVE'", s.s1())).isEqualTo(1);
		assertThat(count("select count(*) from attendance_credentials where student_id = ? and revoked_at is null", s.s1())).isEqualTo(1);

		JsonNode refused = scan(s, s.lead(), token(first), 409);
		assertThat(refused.get("result").asString()).isEqualTo("REJECTED_REVOKED");
		assertThat(scan(s, s.lead(), token(second), 200).get("result").asString()).isEqualTo("ACCEPTED");
		// the old card shows as replaced; the reason a card ended is a code
		JsonNode old = get(cards(s) + "/" + cardId(first), s.admin());
		assertThat(old.get("state").asString()).isEqualTo("REPLACED");
		assertThat(old.get("revokedReason").asString()).isEqualTo("LOST");
		// leaving the school is not a reason to reissue, and a reissue without a live card just issues
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards/reissue", s.admin(), Map.of("reason", "LEFT_SCHOOL"), 400)))
			.contains("idcard.invalid_reason");
		call(HttpMethod.POST, s.api() + "/students/" + s.s2() + "/id-cards/reissue", s.admin(), null, 201);
	}

	@Test
	void aRevokedCardFailsAtTheScannerAndCanBeIssuedAgain() throws Exception {
		Setup s = cardsSchool("Card revoke school");
		template(s, Map.of("name", "Pupil card"));
		JsonNode issued = issueCard(s, s.s1());
		JsonNode revoked = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards/revoke", s.admin(), Map.of("reason", "SUSPECTED_COPY"), 200);
		assertThat(revoked.get("state").asString()).isEqualTo("REVOKED");
		assertThat(revoked.get("revokedReason").asString()).isEqualTo("SUSPECTED_COPY");
		assertThat(credentialOf(cardId(issued))).containsEntry("revoked_reason", "SUSPECTED_COPY");
		assertThat(scan(s, s.lead(), token(issued), 409).get("result").asString()).isEqualTo("REJECTED_REVOKED");
		assertThat(this.jdbc.queryForObject("select result from attendance_checkins where student_id = ?", String.class, s.s1())).isEqualTo("REJECTED_REVOKED");
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards/revoke", s.admin(), Map.of("reason", "LOST"), 404)))
			.contains("idcard.card_not_found");
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards/revoke", s.admin(), Map.of(), 400))).isNotBlank();
		// a new card works (the history keeps the old one)
		JsonNode again = issueCard(s, s.s1());
		assertThat(scan(s, s.lead(), token(again), 200).get("result").asString()).isEqualTo("ACCEPTED");
		assertThat(get(s.api() + "/students/" + s.s1() + "/id-cards", s.admin())).hasSize(2);
	}

	@Test
	void aTemplateWithoutAQrIssuesACardWithoutACredentialAndTheDefaultPhotoRulesApply() throws Exception {
		Setup s = cardsSchool("Card noqr school");
		JsonNode t = template(s, Map.of("name", "Plain", "showsQr", false, "showsPhoto", false, "validityMonths", 6));
		assertThat(t.get("layout").get("fields")).hasSize(4);
		JsonNode issued = issueCard(s, s.s1());
		assertThat(issued.has("qrPayload") && !issued.get("qrPayload").isNull()).isFalse();
		assertThat(issued.get("card").get("hasQr").asBoolean()).isFalse();
		assertThat(issued.get("card").get("validUntil").asString()).isEqualTo(today().plusMonths(6).toString());
		assertThat(count("select count(*) from attendance_credentials where student_id = ?", s.s1())).isZero();
	}

	@Test
	void aCardPastItsValidityShowsAsExpiredAndIsReplacedByTheNextIssue() throws Exception {
		Setup s = cardsSchool("Card expiry school");
		template(s, Map.of("name", "Short", "validityMonths", 1));
		JsonNode issued = issueCard(s, s.s1());
		assertThat(get(cards(s) + "/" + cardId(issued), s.admin()).get("state").asString()).isEqualTo("ACTIVE");
		moveClockTo("2027-01-15T09:00:05Z");
		JsonNode expired = get(cards(s) + "/" + cardId(issued), s.admin());
		assertThat(expired.get("state").asString()).isEqualTo("EXPIRED");
		assertThat(get(cards(s) + "?state=EXPIRED", s.admin()).get("items")).hasSize(1);
		assertThat(get(cards(s) + "?state=ACTIVE", s.admin()).get("items")).isEmpty();
		// the school can issue a new one without revoking: the expired card is closed
		JsonNode next = issueCard(s, s.s1());
		assertThat(this.jdbc.queryForObject("select status from id_cards where id = ?", String.class, cardId(issued))).isEqualTo("EXPIRED");
		assertThat(this.jdbc.queryForObject("select status from id_cards where id = ?", String.class, cardId(next))).isEqualTo("ACTIVE");
		assertThat(next.get("card").get("validUntil").asString()).isEqualTo("2027-02-15");
	}

	// --- templates -----------------------------------------------------------------------------------------

	@Test
	void aTemplateLayoutIsAClosedVocabularyAndAnInactiveOrForeignTemplateCannotBeUsed() throws Exception {
		Setup s = cardsSchool("Card template school");
		String url = s.api() + "/id-card-templates";
		JsonNode created = template(s, Map.of("name", "Custom", "layout", Map.of("fields", List.of("NAME", "CARD_NO"), "accent", "NEUTRAL", "showLogo", false)));
		assertThat(created.get("layout").get("accent").asString()).isEqualTo("NEUTRAL");
		assertThat(created.get("layout").get("size").asString()).isEqualTo("CR80");
		assertThat(created.get("layout").get("showLogo").asBoolean()).isFalse();
		assertThat(created.get("validityMonths").asInt()).isEqualTo(12);
		// anything outside the vocabulary: unknown keys, free text, colours, urls, other fields
		for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("title", "Hello"), Map.of("accent", "#ff0000"), Map.of("fields", List.of("PHONE")),
				Map.of("fields", List.of("NAME", "NAME")), Map.of("size", "A4"), Map.of("logoUrl", "https://x.example/y.png"), Map.of("showLogo", "yes"))) {
			assertThat(errorCode(call(HttpMethod.POST, url, s.admin(), Map.of("name", "Bad", "layout", bad), 400))).as(bad.toString()).contains("idcard.template_invalid");
		}
		assertThat(errorCode(call(HttpMethod.POST, url, s.admin(), Map.of("name", "Bad", "validityMonths", 0), 400))).contains("idcard.invalid_validity");
		assertThat(errorCode(call(HttpMethod.POST, url, s.admin(), Map.of("name", "Bad", "validityMonths", 37), 400))).contains("idcard.invalid_validity");
		call(HttpMethod.POST, url, s.admin(), Map.of(), 400);
		// no template at all: the card cannot be issued
		UUID id = UUID.fromString(created.get("id").asString());
		call(HttpMethod.PATCH, url + "/" + id, s.admin(), Map.of("active", false), 200);
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 409))).contains("idcard.template_required");
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), Map.of("templateId", id), 409))).contains("idcard.template_inactive");
		// a template for staff is not for students, and another school's template does not exist here
		JsonNode staff = template(s, Map.of("name", "Staff", "subjectType", "STAFF"));
		assertThat(staff.get("layout").get("fields").get(1).asString()).isEqualTo("JOB_TITLE");
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), Map.of("templateId", staff.get("id").asString()), 409)))
			.contains("idcard.template_mismatch");
		Setup other = cardsSchool("Card template other school");
		JsonNode foreign = template(other, Map.of("name", "Foreign"));
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), Map.of("templateId", foreign.get("id").asString()), 404)))
			.contains("idcard.template_not_found");
		call(HttpMethod.PATCH, url + "/" + foreign.get("id").asString(), s.admin(), Map.of("name", "Mine now"), 404);
		// the card keeps pointing at its template when it is retired
		call(HttpMethod.PATCH, url + "/" + id, s.admin(), Map.of("active", true, "name", "Custom 2", "validityMonths", 24), 200);
		assertThat(issueCard(s, s.s1()).get("card").get("validUntil").asString()).isEqualTo(today().plusMonths(24).toString());
	}

	// --- who may do what -----------------------------------------------------------------------------------

	@Test
	void onlyTheSchoolsManagersManageCardsAndNothingWorksWhileTheFeatureIsOff() throws Exception {
		Setup s = cardsSchool("Card access school");
		template(s, Map.of("name", "Pupil card"));
		String issue = s.api() + "/students/" + s.s1() + "/id-cards";
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Card access other school"), "card-other-admin");
		// class teachers (the lead too), students and guardians have no say; another school's administrator does not even see the school
		for (Persona denied : List.of(s.lead(), s.subject(), s.assistant(), s.student1())) {
			assertThat(statusOf(HttpMethod.POST, issue, denied)).as(denied.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, issue, denied)).as(denied.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, cards(s), denied)).as(denied.name()).isEqualTo(403);
		}
		for (Persona hidden : List.of(s.guardian1(), otherAdmin)) {
			assertThat(statusOf(HttpMethod.POST, issue, hidden)).as(hidden.name()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, cards(s), hidden)).as(hidden.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.POST, issue, null)).isEqualTo(401);
		// ... and another school's administrator cannot reach a student of this school through their own school's address
		UUID otherSchool = this.personas.newSchool("Card access other school 2");
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, otherSchool);
		Persona otherManager = this.personas.schoolAdmin(otherSchool, "card-other-manager");
		assertThat(errorCode(call(HttpMethod.POST, "/api/v1/schools/" + otherSchool + "/students/" + s.s1() + "/id-cards", otherManager, null, 404))).contains("student.not_found");
		assertThat(statusOf(HttpMethod.GET, "/api/v1/schools/" + otherSchool + "/id-cards/" + UUID.randomUUID(), otherManager)).isEqualTo(404);
		// a student who is not enrolled, an unknown student
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + UUID.randomUUID() + "/id-cards", s.admin(), null, 404))).contains("student.not_found");
		this.jdbc.update("update school_students set status = 'WITHDRAWN' where student_id = ?", s.s3());
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s3() + "/id-cards", s.admin(), null, 409))).contains("idcard.person_not_active");

		// off by default: switch the feature off and even the administrator is told so; nobody reads a card either
		JsonNode issued = issueCard(s, s.s1());
		IdCardsSwitch.off(this.configuration, this.personas, s.schoolId());
		assertThat(errorCode(call(HttpMethod.POST, issue, s.admin(), null, 403))).contains("idcard.feature_disabled");
		assertThat(errorCode(call(HttpMethod.GET, cards(s), s.admin(), null, 403))).contains("idcard.feature_disabled");
		assertThat(errorCode(call(HttpMethod.GET, s.api() + "/id-card-templates", s.admin(), null, 403))).contains("idcard.feature_disabled");
		assertThat(get("/api/v1/me/id-cards", s.student1())).isEmpty();
		assertThat(get("/api/v1/me/children/" + s.s1() + "/id-cards", s.guardian1())).isEmpty();
		assertThat(cardId(issued)).isNotNull();
	}

	@Test
	void aStudentAndTheirActiveGuardiansSeeTheirOwnCardsOnlyAndNeverTheQr() throws Exception {
		Setup s = cardsSchool("Card family school");
		template(s, Map.of("name", "Pupil card"));
		JsonNode a = issueCard(s, s.s1());
		JsonNode b = issueCard(s, s.s2());
		Persona restricted = this.personas.newUser("card-restricted");
		this.personas.linkGuardian(s.s1(), restricted.userId(), "ACTIVE", true);
		Persona revoked = this.personas.newUser("card-revoked");
		this.personas.linkGuardian(s.s1(), revoked.userId(), "REVOKED", false);
		Persona pending = this.personas.newUser("card-pending");
		this.personas.linkGuardian(s.s1(), pending.userId(), "PENDING", false);

		// the student sees their own card (state and dates, no QR); nobody else's
		JsonNode mine = get("/api/v1/me/id-cards", s.student1());
		assertThat(mine).hasSize(1);
		assertThat(mine.get(0).get("id").asString()).isEqualTo(cardId(a).toString());
		assertThat(mine.toString()).doesNotContain(token(a)).doesNotContain(token(b)).doesNotContain(cardId(b).toString());
		// both active guardians of the child see the child's card, and only that child's
		for (Persona guardian : List.of(s.guardian1(), s.guardian2())) {
			JsonNode child = get("/api/v1/me/children/" + s.s1() + "/id-cards", guardian);
			assertThat(child).hasSize(1);
			assertThat(child.get(0).get("id").asString()).isEqualTo(cardId(a).toString());
			assertThat(child.toString()).doesNotContain(token(a)).doesNotContain(cardId(b).toString());
			assertThat(statusOf(HttpMethod.GET, "/api/v1/me/children/" + s.s2() + "/id-cards", guardian)).isEqualTo(404);
		}
		assertThat(get("/api/v1/me/children/" + s.s2() + "/id-cards", s.guardianOfS2())).hasSize(1);
		assertThat(statusOf(HttpMethod.GET, "/api/v1/me/children/" + s.s1() + "/id-cards", s.guardianOfS2())).isEqualTo(404);
		// a restricted, revoked or pending guardian, a teacher, another student and a stranger get the answer of an unknown child
		for (Persona denied : List.of(restricted, revoked, pending, s.lead(), s.admin(), s.otherTeacher(), this.personas.newUser("card-stranger"))) {
			assertThat(statusOf(HttpMethod.GET, "/api/v1/me/children/" + s.s1() + "/id-cards", denied)).as(denied.name()).isEqualTo(404);
		}
		assertThat(get("/api/v1/me/id-cards", s.guardian1())).isEmpty();
		assertThat(get("/api/v1/me/id-cards", s.lead())).isEmpty();
		// and the student of another card does not see this one
		assertThat(get("/api/v1/me/id-cards", this.personas.personaFor("card-bethlehem", s.s2()))).hasSize(1);
	}

	// --- staff cards ---------------------------------------------------------------------------------------

	@Test
	void aStaffMemberGetsACardWithTheSameFlowAndSeesItThemselves() throws Exception {
		Setup s = cardsSchool("Card staff school");
		template(s, Map.of("name", "Staff card", "subjectType", "STAFF"));
		UUID staffId = this.jdbc.queryForObject("select id from school_staff where user_id = ? and school_id = ?", UUID.class, s.leadId(), s.schoolId());
		this.jdbc.update("update school_staff set job_title = 'Head of Maths' where id = ?", staffId);
		String base = s.api() + "/staff/" + staffId + "/id-cards";
		JsonNode issued = call(HttpMethod.POST, base, s.admin(), null, 201);
		assertThat(issued.get("card").get("subjectType").asString()).isEqualTo("STAFF");
		assertThat(issued.get("card").get("jobTitle").asString()).isEqualTo("Head of Maths");
		assertThat(token(issued)).matches("^[A-Za-z0-9_-]{22}$");
		assertThat(credentialOf(cardId(issued)).get("staff_id")).isEqualTo(staffId);
		assertThat(errorCode(call(HttpMethod.POST, base, s.admin(), null, 409))).contains("idcard.card_exists");
		// the person sees their own card, a colleague does not, and a teacher cannot manage staff cards
		assertThat(get("/api/v1/me/id-cards", s.lead())).hasSize(1);
		assertThat(get("/api/v1/me/id-cards", s.subject())).isEmpty();
		assertThat(statusOf(HttpMethod.POST, base, s.lead())).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, base, s.subject())).isEqualTo(403);
		JsonNode second = call(HttpMethod.POST, base + "/reissue", s.admin(), Map.of("reason", "DAMAGED"), 201);
		assertThat(this.jdbc.queryForObject("select revoked_reason from id_cards where id = ?", String.class, cardId(issued))).isEqualTo("DAMAGED");
		assertThat(credentialOf(cardId(issued)).get("revoked_at")).isNotNull();
		assertThat(credentialOf(cardId(second)).get("revoked_at")).isNull();
		assertThat(call(HttpMethod.POST, base + "/revoke", s.admin(), Map.of("reason", "LOST"), 200).get("state").asString()).isEqualTo("REVOKED");
		// an unknown staff id and one of another school
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/staff/" + UUID.randomUUID() + "/id-cards", s.admin(), null, 404))).contains("idcard.staff_not_found");
		// a staff member who leaves loses the card (after the commit, through the event) and its QR is refused
		JsonNode live = call(HttpMethod.POST, base, s.admin(), null, 201);
		call(HttpMethod.POST, s.api() + "/staff/" + staffId + "/deactivate", s.admin(), null, 200);
		org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
				this.jdbc.queryForObject("select status from id_cards where id = ?", String.class, cardId(live))).isEqualTo("REVOKED"));
		assertThat(this.jdbc.queryForObject("select revoked_reason from id_cards where id = ?", String.class, cardId(live))).isEqualTo("LEFT_SCHOOL");
		assertThat(credentialOf(cardId(live)).get("revoked_at")).isNotNull();
	}

	// --- the batch -----------------------------------------------------------------------------------------

	@Test
	void aBatchIssuesTheCardsOfAClassOnceAndSkipsTheOnesThatHaveOne() throws Exception {
		Setup s = cardsSchool("Card batch school");
		template(s, Map.of("name", "Pupil card"));
		JsonNode first = issueCard(s, s.s2());
		MockHttpServletResponse response = perform(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("classId", s.classId())).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		JsonNode sheet = this.json.readTree(response.getContentAsString());
		assertThat(sheet.get("items")).hasSize(2);
		assertThat(sheet.get("skipped")).hasSize(1);
		assertThat(sheet.get("skipped").get(0).get("studentId").asString()).isEqualTo(s.s2().toString());
		assertThat(sheet.get("skipped").get(0).get("reason").asString()).isEqualTo("ALREADY_ISSUED");
		Set<String> tokens = new HashSet<>();
		List<String> names = new ArrayList<>();
		for (JsonNode item : sheet.get("items")) {
			assertThat(tokens.add(item.get("qrPayload").asString())).isTrue();
			names.add(item.get("card").get("displayName").asString());
		}
		assertThat(names).containsExactly("Abel", "Chala");
		for (String token : tokens) {
			assertThat(scan(s, s.lead(), token, 200).get("result").asString()).isEqualTo("ACCEPTED");
		}
		// with replaceExisting everybody gets a new one and the old ones end as REPLACED
		JsonNode again = call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("classId", s.classId(), "replaceExisting", true), 200);
		assertThat(again.get("items")).hasSize(3);
		assertThat(again.get("skipped")).isEmpty();
		assertThat(count("select count(*) from id_cards where school_id = ? and status = 'ACTIVE'", s.schoolId())).isEqualTo(3);
		assertThat(count("select count(*) from id_cards where school_id = ? and status = 'REPLACED'", s.schoolId())).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select status from id_cards where id = ?", String.class, cardId(first))).isEqualTo("REPLACED");
		// narrowing, validation and the limits
		JsonNode one = call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("studentIds", List.of(s.s1())), 200);
		assertThat(one.get("items")).isEmpty();
		assertThat(one.get("skipped")).hasSize(1);
		assertThat(errorCode(call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("classId", s.classId(), "studentIds", List.of(UUID.randomUUID())), 409)))
			.contains("idcard.student_not_in_class");
		call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of(), 400);
		call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("classId", UUID.randomUUID()), 404);
		List<UUID> tooMany = new ArrayList<>();
		for (int i = 0; i < 501; i++) {
			tooMany.add(UUID.randomUUID());
		}
		call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("studentIds", tooMany), 400);
		// printed: once for each live card
		List<String> ids = this.jdbc.queryForList("select cast(id as text) from id_cards where school_id = ? and status = 'ACTIVE'", String.class, s.schoolId());
		assertThat(call(HttpMethod.POST, cards(s) + "/printed", s.admin(), Map.of("cardIds", ids), 200).get("marked").asInt()).isEqualTo(3);
		assertThat(call(HttpMethod.POST, cards(s) + "/printed", s.admin(), Map.of("cardIds", ids), 200).get("marked").asInt()).isZero();
		call(HttpMethod.POST, cards(s) + "/printed", s.admin(), Map.of("cardIds", List.of()), 400);
		// a teacher cannot print a batch, not even for their own class
		assertThat(statusOf(HttpMethod.POST, cards(s) + "/sheet", s.lead(), Map.of("classId", s.classId()))).isEqualTo(403);
	}

	@Test
	void theSchoolsListIsFilteredAndPagedNewestFirst() throws Exception {
		Setup s = cardsSchool("Card list school");
		template(s, Map.of("name", "Pupil card"));
		template(s, Map.of("name", "Staff card", "subjectType", "STAFF"));
		issueCard(s, s.s1());
		issueCard(s, s.s2());
		issueCard(s, s.s3());
		UUID staffId = this.jdbc.queryForObject("select id from school_staff where user_id = ? and school_id = ?", UUID.class, s.leadId(), s.schoolId());
		call(HttpMethod.POST, s.api() + "/staff/" + staffId + "/id-cards", s.admin(), null, 201);
		call(HttpMethod.POST, s.api() + "/students/" + s.s3() + "/id-cards/revoke", s.admin(), Map.of("reason", "LOST"), 200);
		assertThat(get(cards(s), s.admin()).get("items")).hasSize(4);
		assertThat(get(cards(s) + "?subjectType=STAFF", s.admin()).get("items")).hasSize(1);
		assertThat(get(cards(s) + "?state=REVOKED", s.admin()).get("items")).hasSize(1);
		assertThat(get(cards(s) + "?state=ACTIVE", s.admin()).get("items")).hasSize(3);
		call(HttpMethod.GET, cards(s) + "?state=BOGUS", s.admin(), null, 400);
		JsonNode page = get(cards(s) + "?limit=3", s.admin());
		assertThat(page.get("items")).hasSize(3);
		JsonNode rest = get(cards(s) + "?limit=3&cursor=" + page.get("nextCursor").asString(), s.admin());
		assertThat(rest.get("items")).hasSize(1);
		assertThat(page.get("items").get(0).get("cardNo").asString()).isEqualTo("ID-000004");
		call(HttpMethod.GET, cards(s) + "/" + UUID.randomUUID(), s.admin(), null, 404);
	}

	// --- nothing secret leaks -------------------------------------------------------------------------------

	@Test
	void theQrTokenIsNeverInTheAuditLogTheEventsTheNotificationsOrAnyList() throws Exception {
		Setup s = cardsSchool("Card leak school");
		template(s, Map.of("name", "Pupil card"));
		List<String> secrets = new ArrayList<>();
		JsonNode a = issueCard(s, s.s1());
		secrets.add(token(a));
		JsonNode b = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards/reissue", s.admin(), Map.of("reason", "LOST"), 201);
		secrets.add(token(b));
		JsonNode sheet = call(HttpMethod.POST, cards(s) + "/sheet", s.admin(), Map.of("classId", s.classId()), 200);
		sheet.get("items").forEach((item) -> secrets.add(item.get("qrPayload").asString()));
		call(HttpMethod.POST, s.api() + "/students/" + s.s2() + "/id-cards/revoke", s.admin(), Map.of("reason", "LOST"), 200);
		scan(s, s.lead(), token(b), 200);
		scan(s, s.lead(), token(a), 409);
		for (String secret : secrets) {
			String like = "%" + secret + "%";
			assertThat(count("select count(*) from audit_logs where cast(metadata as text) like ? or cast(changes as text) like ?", like, like)).as("audit").isZero();
			assertThat(count("select count(*) from event_publication where serialized_event like ?", like)).as("events").isZero();
			assertThat(count("select count(*) from notifications where cast(data as text) like ?", like)).as("notifications").isZero();
			assertThat(count("select count(*) from id_cards where card_no like ?", like)).isZero();
			assertThat(count("select count(*) from attendance_credentials where token_hash = ?", secret)).as("stored in the clear").isZero();
		}
		// the audit rows carry ids, kinds and reasons
		assertThat(this.jdbc.queryForList("select action from audit_logs where school_id = ? and action like 'idcard.%' order by action", String.class, s.schoolId()))
			.contains("idcard.issue", "idcard.replace", "idcard.revoke", "idcard.sheet", "idcard.template.create");
		// the issued answers redact themselves
		assertThat(new com.nemaz.school.idcards.application.IdCardModels.IssuedIdCard(null, "secret-token").toString()).doesNotContain("secret-token");
		assertThat(new com.nemaz.school.idcards.application.IdCardModels.IdCardSheetItem(UUID.randomUUID(), null, "secret-token").toString()).doesNotContain("secret-token");
		assertThat(new com.nemaz.school.idcards.application.IdCardModels.IdCardSheet(List.of(), List.of()).toString()).isEqualTo("IdCardSheet[redacted]");
	}

	private int statusOf(HttpMethod method, String url, Persona as) throws Exception {
		return statusOf(method, url, as, (method == HttpMethod.POST) ? Map.of() : null);
	}

	private int statusOf(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

	private LocalDate unused() {
		return today();
	}

}
