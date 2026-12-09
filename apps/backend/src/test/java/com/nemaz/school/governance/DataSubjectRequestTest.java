package com.nemaz.school.governance;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.application.DataSubjectRequestProcessor;
import com.nemaz.school.identity.application.TokenService.TokenPair;
import com.nemaz.school.identity.domain.AuthMethod;
import com.nemaz.school.portfolio.PortfolioTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a data-subject requests: who may file (the person, or an ACTIVE guardian who is not custody-restricted and may give
 * consent; nobody else), the identity check, an export that holds only the person's own data, an erasure approved by every
 * school of the person (never by another school's administrator) that leaves no personal data in the hooked modules, legal holds
 * that stop a request (only the platform resumes it), and audit rows without text.
 */
@IntegrationTest
class DataSubjectRequestTest extends PortfolioTestSupport {

	private static final String MINE = "/api/v1/me/data-requests";

	private static final String PLATFORM = "/api/v1/platform/data-governance";

	@Autowired
	DataSubjectRequestProcessor processor;

	private final List<UUID> holds = new ArrayList<>();

	@AfterEach
	void switchOff() {
		try {
			this.settings.clear("governance.requests.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// was not set
		}
		this.holds.forEach((id) -> this.jdbc.update(
				"update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where id = ? and released_at is null",
				id));
	}

	private void requestsOn() {
		this.settings.set("governance.requests.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
	}

	private JsonNode file(Persona who, String type, UUID subject, int status) throws Exception {
		return post(MINE, who, (subject != null) ? body("type", type, "subjectUserId", subject) : body("type", type), status);
	}

	private static String school(Pf p) {
		return "/api/v1/schools/" + p.schoolId() + "/data-governance";
	}

	private String internalStatus(UUID request) {
		return this.jdbc.queryForObject("select status from data_subject_requests where id = ?", String.class, request);
	}

	private String download(Persona who, UUID request, int status) throws Exception {
		var response = perform(HttpMethod.GET, MINE + "/" + request + "/export", who, null).andReturn().getResponse();
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
		return response.getContentAsString();
	}

	private UUID item(Pf p, UUID student, String title, String text) {
		UUID id = insertItem(p, student, "APPROVED", "GUARDIANS", p.classId(), null);
		this.jdbc.update("update portfolio_items set title = ?, text_content = ? where id = ?", title, text, id);
		return id;
	}

	private void comment(Pf p, UUID item, UUID author, String role, String text) {
		this.jdbc.update("insert into portfolio_comments (id, item_id, school_id, author_id, author_role, body) values (?, ?, ?, ?, ?, ?)",
				Ids.newId(), item, p.schoolId(), author, role, text);
	}

	private void notification(UUID user, UUID school, String title) {
		this.jdbc.update("insert into notifications (user_id, type_code, school_id, title) values (?, 'NEW_POST', ?, ?)", user, school,
				title);
	}

	private int auditRowsContaining(String text) {
		return this.jdbc.queryForObject("""
				select count(*) from audit_logs where action like 'governance.%'
				  and (coalesce(metadata::text, '') like ? or coalesce(changes::text, '') like ?)""", Integer.class, "%" + text + "%",
				"%" + text + "%");
	}

	@Test
	void nothingCanBeFiledWhileRequestsAreSwitchedOff() throws Exception {
		Pf p = pf("dsr-off");
		assertThat(code(file(p.guardian1(), "EXPORT", p.s1(), 409))).isEqualTo("governance.requests_disabled");
		assertThat(code(file(p.guardian1(), "ERASURE", null, 409))).isEqualTo("governance.requests_disabled");
	}

	@Test
	void onlyTheChildsActiveUnrestrictedGuardianWithConsentRightsActsForTheChild() throws Exception {
		Pf p = pf("dsr-who");
		requestsOn();
		for (Persona other : List.of(p.restricted(), p.revoked(), p.pending(), p.otherGuardian(), p.guardian2(), p.lead(), p.admin(),
				p.adminB())) {
			assertThat(code(file(other, "EXPORT", p.s1(), 404))).as(other.name()).isEqualTo("governance.subject_not_found");
		}
		// a child's school-managed account files nothing itself, and never for a classmate
		assertThat(code(file(p.student1(), "EXPORT", null, 403))).isEqualTo("governance.managed_account");
		assertThat(code(file(p.student1(), "EXPORT", p.s2(), 404))).isEqualTo("governance.subject_not_found");
		// the guardian whose link does not allow consent decisions
		this.jdbc.update("update student_guardians set can_give_consent = false where guardian_id = ?", p.guardian2().userId());
		assertThat(code(file(p.guardian2(), "EXPORT", p.s2(), 404))).isEqualTo("governance.subject_not_found");
		// the right guardian: ready at once, one open request per person and type
		JsonNode created = file(p.guardian1(), "EXPORT", p.s1(), 201);
		assertThat(created.get("status").asString()).isEqualTo("READY");
		assertThat(created.get("actingAs").asString()).isEqualTo("GUARDIAN");
		assertThat(code(file(p.guardian1(), "EXPORT", p.s1(), 409))).isEqualTo("governance.request_already_open");
		// nobody else reads it
		assertThat(statusOf(HttpMethod.GET, MINE + "/" + id(created), p.guardian2(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, MINE + "/" + id(created) + "/export", p.restricted(), null)).isEqualTo(404);
	}

	@Test
	void aRequestNeedsARecentSignIn() throws Exception {
		Pf p = pf("dsr-reauth");
		requestsOn();
		TokenPair first = this.tx.execute((s) -> this.tokenService.startSession(p.guardian1().userId(), AuthMethod.OTP));
		this.clock.advance(Duration.ofMinutes(20));
		// a refresh keeps the session family: the sign-in behind it is still 20 minutes old
		TokenPair refreshed = this.tokenService.refresh(first.refreshToken());
		var response = this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(MINE).header("Authorization", "Bearer " + refreshed.accessToken())
			.contentType("application/json")
			.content("{\"type\":\"EXPORT\"}")).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(response.getContentAsString()).contains("governance.reauthentication_required");
	}

	@Test
	void anExportHoldsOnlyThePersonsOwnDataAndIsLimited() throws Exception {
		Pf p = pf("dsr-export");
		requestsOn();
		UUID own = item(p, p.s1(), "Abel volcano model", "Lava text of Abel");
		this.jdbc.update("insert into portfolio_item_tags (item_id, student_id) values (?, ?)", own, p.s2());
		comment(p, own, p.guardian2().userId(), "GUARDIAN", "A comment by another parent");
		UUID classmates = item(p, p.s2(), "Bethlehem poem", "Poem text of Bethlehem");
		this.jdbc.update("insert into portfolio_item_tags (item_id, student_id) values (?, ?)", classmates, p.s1());
		comment(p, classmates, p.s1(), "STUDENT", "Abel says well done");
		notification(p.s1(), p.schoolId(), "For Abel");
		notification(p.s2(), p.schoolId(), "For Bethlehem only");

		UUID request = id(file(p.guardian1(), "EXPORT", p.s1(), 201));
		String archive = download(p.guardian1(), request, 200);
		assertThat(archive).contains("Abel volcano model", "Lava text of Abel", "Abel says well done", "For Abel", "\"notYetIncluded\"",
				"messaging");
		assertThat(archive).doesNotContain("Bethlehem", p.s2().toString(), "A comment by another parent", p.guardian2().userId().toString(),
				p.restricted().userId().toString(), "Court order");
		JsonNode parsed = this.json.readTree(archive);
		assertThat(parsed.get("subjectUserId").asString()).isEqualTo(p.s1().toString());
		// the archive is never stored and every download is audited without content
		assertThat(auditRowsContaining("volcano")).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'governance.export.download' and target_id = ?",
				Integer.class, request)).isEqualTo(1);
		for (int i = 1; i < 5; i++) {
			download(p.guardian1(), request, 200);
		}
		assertThat(code(this.json.readTree(download(p.guardian1(), request, 409)))).isEqualTo("governance.export_download_limit");
		// a guardian who loses the link loses the export
		UUID second = id(file(p.guardian2(), "EXPORT", p.s2(), 201));
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", p.guardian2().userId());
		download(p.guardian2(), second, 404);
	}

	@Test
	void anErasureNeedsTheChildsSchoolAndAnotherSchoolsAdministratorSeesNothing() throws Exception {
		Pf p = pf("dsr-erase");
		requestsOn();
		UUID own = item(p, p.s1(), "Abel erase me", "Text to erase");
		UUID history = Ids.newId();
		this.jdbc.update("insert into portfolio_approvals (id, item_id, action, to_status, actor_id, note) values (?, ?, 'APPROVED', 'APPROVED', ?, 'Nice work Abel')",
				history, own, p.leadId());
		notification(p.s1(), p.schoolId(), "For Abel");
		JsonNode created = file(p.guardian1(), "ERASURE", p.s1(), 201);
		UUID request = id(created);
		assertThat(created.get("status").asString()).isEqualTo("IN_REVIEW");
		// another school's administrator: as if nothing existed
		assertThat(statusOf(HttpMethod.GET, school(p) + "/requests", p.adminB(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, school(p) + "/requests/" + request + "/decision", p.adminB(), body("decision", "APPROVE")))
			.isEqualTo(404);
		assertThat(get("/api/v1/schools/" + p.schoolB() + "/data-governance/requests", p.adminB()).get("items")).isEmpty();
		assertThat(statusOf(HttpMethod.POST, "/api/v1/schools/" + p.schoolB() + "/data-governance/requests/" + request + "/decision",
				p.adminB(), body("decision", "APPROVE"))).isEqualTo(404);
		// a teacher of the school is a member without the permission
		assertThat(statusOf(HttpMethod.GET, school(p) + "/requests", p.lead(), null)).isEqualTo(403);
		// the school decides
		assertThat(ids(get(school(p) + "/requests?pending=true", p.admin()))).containsExactly(request.toString());
		// the school's approver sees the name of the subject, who is a student of the school (only on the school's endpoint)
		String subjectName = this.jdbc.queryForObject("select display_name from users where id = ?", String.class, p.s1());
		assertThat(get(school(p) + "/requests?pending=true", p.admin()).get("items").get(0).get("subjectName").asString()).isEqualTo(subjectName);
		assertThat(get(PLATFORM + "/requests/" + request, this.personas.platformAdmin()).toString()).doesNotContain(subjectName);
		assertThat(code(post(school(p) + "/requests/" + request + "/decision", p.admin(), body("decision", "REFUSE"), 400)))
			.isEqualTo("governance.reason_required");
		JsonNode decided = post(school(p) + "/requests/" + request + "/decision", p.admin(), body("decision", "APPROVE"), 200);
		assertThat(decided.get("decision").asString()).isEqualTo("APPROVED");
		assertThat(code(post(school(p) + "/requests/" + request + "/decision", p.admin(), body("decision", "APPROVE"), 409)))
			.isEqualTo("governance.request_already_decided");
		assertThat(internalStatus(request)).isEqualTo("APPROVED");

		this.processor.processPending();
		assertThat(internalStatus(request)).isEqualTo("PARTIALLY_COMPLETED");
		assertThat(get(MINE + "/" + request, p.guardian1()).get("status").asString()).isEqualTo("COMPLETED");
		// the child's portfolio, its append-only history, inbox and name are gone
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_items where student_id = ?", Integer.class, p.s1())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_approvals where id = ?", Integer.class, history)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ?", Integer.class, p.s1())).isZero();
		assertThat(this.jdbc.queryForMap("select given_name, display_name, status, deleted_at is not null as erased from users where id = ?",
				p.s1()))
			.containsEntry("given_name", "—")
			.containsEntry("display_name", "—")
			.containsEntry("status", "DEACTIVATED")
			.containsEntry("erased", true);
		// the custody restriction is a safeguarding record: never changed by an erasure; every other link is revoked
		assertThat(this.jdbc.queryForObject("select status from student_guardians where guardian_id = ?", String.class,
				p.restricted().userId())).isEqualTo("ACTIVE");
		assertThat(this.jdbc.queryForObject("select status from student_guardians where guardian_id = ?", String.class,
				p.guardian1().userId())).isEqualTo("REVOKED");
		JsonNode view = get(PLATFORM + "/requests/" + request, this.personas.platformAdmin());
		Map<String, String> outcomes = new java.util.HashMap<>();
		view.get("outcomes").forEach((o) -> outcomes.put(o.get("module").asString(), o.get("outcome").asString()));
		assertThat(outcomes).containsEntry("identity", "ERASED")
			.containsEntry("portfolio", "ERASED")
			.containsEntry("notifications", "ERASED")
			.containsEntry("guardians", "PARTLY_RETAINED")
			.containsEntry("messaging", "NOT_SUPPORTED");
		assertThat(auditRowsContaining("erase me")).isZero();
		assertThat(auditRowsContaining("Nice work")).isZero();
	}

	@Test
	void anErasureOfAnAdultLeavesNoPersonalDataInTheHookedModules() throws Exception {
		Pf p = pf("dsr-adult");
		requestsOn();
		Persona g = p.guardian1();
		UUID gid = g.userId();
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, gid);
		String email = "erase-me-" + Ids.newId() + "@example.org";
		this.jdbc.update("update users set email = ?, family_name = 'Familyname', date_of_birth = '1990-01-01', gender = 'F' where id = ?",
				email, gid);
		this.jdbc.update("insert into password_credentials (user_id, password_hash) values (?, 'x')", gid);
		this.jdbc.update("insert into federated_identities (user_id, provider, provider_subject, email) values (?, 'GOOGLE', ?, ?)", gid,
				Ids.newId().toString(), email);
		this.jdbc.update("""
				insert into otp_challenges (user_id, channel, destination, purpose, code_hash, expires_at)
				values (?, 'SMS', ?, 'LOGIN', 'h', now() + interval '5 minutes')""", gid, phone);
		this.jdbc.update("insert into push_devices (user_id, platform, provider, push_token) values (?, 'ANDROID', 'EXPO', ?)", gid,
				"ExponentPushToken[" + Ids.newId() + "]");
		this.jdbc.update("insert into user_notification_settings (user_id, quiet_hours_start, quiet_hours_end) values (?, '22:00', '06:00')",
				gid);
		this.jdbc.update("insert into notification_preferences (user_id, type_code, channel, enabled) values (?, 'NEW_POST', 'PUSH', false)",
				gid);
		notification(gid, p.schoolId(), "For the guardian");
		this.jdbc.update("update guardian_profiles set preferred_contact_channel = 'SMS' where user_id = ?", gid);
		this.jdbc.update("update student_guardians set decision_note = 'Checked the ID card', verified_by_school_id = ? where guardian_id = ?",
				p.schoolId(), gid);
		UUID invitation = Ids.newId();
		this.jdbc.update("""
				insert into invitations (id, invitation_type, school_id, student_id, relationship_type, guardian_name, channel, destination_e164,
				                         token_hash, status, invited_by, accepted_by, accepted_at, expires_at, use_count)
				values (?, 'GUARDIAN_LINK', ?, ?, 'MOTHER', 'Typed guardian name', 'SMS', ?, ?, 'ACCEPTED', ?, ?, now(), now() + interval '1 day', 1)""",
				invitation, p.schoolId(), p.s1(), phone, Ids.newId().toString(), p.admin().userId(), gid);
		UUID item = item(p, p.s1(), "Child work", "Child text");
		comment(p, item, gid, "GUARDIAN", "Guardian comment text");

		UUID request = id(file(g, "ERASURE", null, 201));
		post(school(p) + "/requests/" + request + "/decision", p.admin(), body("decision", "APPROVE"), 200);
		this.processor.processPending();
		assertThat(internalStatus(request)).isIn("COMPLETED", "PARTIALLY_COMPLETED");

		// identity
		Map<String, Object> user = this.jdbc.queryForMap("""
				select email, phone_e164, username, given_name, middle_name, family_name, display_name, date_of_birth, gender, status
				from users where id = ?""", gid);
		assertThat(user).containsEntry("email", null)
			.containsEntry("phone_e164", null)
			.containsEntry("username", null)
			.containsEntry("given_name", "—")
			.containsEntry("family_name", null)
			.containsEntry("display_name", "—")
			.containsEntry("date_of_birth", null)
			.containsEntry("gender", null)
			.containsEntry("status", "DEACTIVATED");
		for (String table : List.of("password_credentials", "federated_identities", "auth_sessions", "push_devices",
				"user_notification_settings", "notification_preferences", "notifications")) {
			assertThat(this.jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, gid)).as(table).isZero();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from otp_challenges where destination = ?", Integer.class, phone)).isZero();
		// guardians
		assertThat(this.jdbc.queryForMap("select status, decision_note from student_guardians where guardian_id = ?", gid))
			.containsEntry("status", "REVOKED")
			.containsEntry("decision_note", null);
		assertThat(this.jdbc.queryForMap("select destination_e164, guardian_name from invitations where id = ?", invitation))
			.containsEntry("destination_e164", null)
			.containsEntry("guardian_name", null);
		assertThat(this.jdbc.queryForObject("select preferred_contact_channel from guardian_profiles where user_id = ?", String.class, gid))
			.isNull();
		// portfolio: the comment's text is gone, the child's own work stays (it is the child's)
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_comments where author_id = ? and body is not null",
				Integer.class, gid)).isZero();
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, item)).isEqualTo("Child work");
		// the token of the erased account no longer works
		assertThat(statusOf(HttpMethod.GET, "/api/v1/me", g, null)).isEqualTo(401);
		assertThat(auditRowsContaining(email)).isZero();
		assertThat(auditRowsContaining("Guardian comment text")).isZero();
	}

	@Test
	void aLegalHoldStopsTheRequestAndOnlyThePlatformResumesIt() throws Exception {
		Pf p = pf("dsr-hold");
		requestsOn();
		Persona platform = this.personas.platformAdmin();
		JsonNode hold = post(PLATFORM + "/legal-holds", platform,
				body("targetType", "USER", "targetId", p.s1(), "reasonCode", "LITIGATION", "note", "Court order 4711 concerning the child"),
				201);
		this.holds.add(id(hold));
		UUID request = id(file(p.guardian1(), "EXPORT", p.s1(), 201));
		assertThat(get(MINE + "/" + request, p.guardian1()).get("status").asString()).as("a hold is never named").isEqualTo("IN_REVIEW");
		assertThat(internalStatus(request)).isEqualTo("HELD");
		assertThat(code(this.json.readTree(download(p.guardian1(), request, 409)))).isEqualTo("governance.export_not_ready");
		assertThat(code(post(PLATFORM + "/requests/" + request + "/decision", platform, body("decision", "RESUME"), 409)))
			.isEqualTo("governance.still_held");
		post(PLATFORM + "/legal-holds/" + id(hold) + "/release", platform, null, 200);
		assertThat(post(PLATFORM + "/requests/" + request + "/decision", platform, body("decision", "RESUME"), 200).get("status").asString())
			.isEqualTo("READY");
		download(p.guardian1(), request, 200);
		// the note lives only on the hold
		assertThat(auditRowsContaining("Court order")).isZero();
		assertThat(get(PLATFORM + "/legal-holds", platform).toString()).contains("4711");
	}

	@Test
	void aSchoolHoldPlacedAfterTheApprovalStopsTheErasureBeforeAnythingIsErased() throws Exception {
		Pf p = pf("dsr-school-hold");
		requestsOn();
		UUID own = item(p, p.s1(), "Kept by the hold", "Kept text");
		UUID request = id(file(p.guardian1(), "ERASURE", p.s1(), 201));
		post(school(p) + "/requests/" + request + "/decision", p.admin(), body("decision", "APPROVE"), 200);
		JsonNode hold = post(school(p) + "/legal-holds", p.admin(), body("targetType", "SCHOOL", "targetId", p.schoolId(), "reasonCode",
				"INVESTIGATION"), 201);
		this.holds.add(id(hold));
		this.processor.processPending();
		assertThat(internalStatus(request)).isEqualTo("HELD");
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, own)).isEqualTo("Kept by the hold");
		assertThat(this.jdbc.queryForObject("select given_name from users where id = ?", String.class, p.s1())).isEqualTo("Abel");
		post(school(p) + "/legal-holds/" + id(hold) + "/release", p.admin(), null, 200);
		// a held moderation case or incident of the person holds a new request too (docs/Safeguarding_Rules.md S6.3)
		UUID heldCase = Ids.newId();
		this.jdbc.update("""
				insert into moderation_cases (id, school_id, queue, target_type, target_id, subject_user_id, status, legal_hold)
				values (?, ?, 'SCHOOL', 'USER', ?, ?, 'OPEN', true)""", heldCase, p.schoolId(), p.s2(), p.s2());
		try {
			assertThat(file(p.guardian2(), "EXPORT", p.s2(), 201).get("status").asString()).isEqualTo("IN_REVIEW");
		}
		finally {
			this.jdbc.update("delete from moderation_cases where id = ?", heldCase);
		}
	}

	@Test
	void aSchoolHoldsOnlyItselfAndItsOwnPeopleAndLiftsOnlyItsOwnHolds() throws Exception {
		Pf p = pf("dsr-school-scope");
		JsonNode hold = post(school(p) + "/legal-holds", p.admin(), body("targetType", "USER", "targetId", p.s1(), "reasonCode", "OTHER",
				"note", "Police letter ABC123"), 201);
		this.holds.add(id(hold));
		assertThat(code(post(school(p) + "/legal-holds", p.admin(), body("targetType", "USER", "targetId", p.studentB().userId(),
				"reasonCode", "OTHER"), 404))).isEqualTo("governance.subject_not_found");
		assertThat(code(post(school(p) + "/legal-holds", p.admin(), body("targetType", "SCHOOL", "targetId", p.schoolB(), "reasonCode",
				"OTHER"), 403))).isEqualTo("governance.hold_other_school");
		assertThat(statusOf(HttpMethod.POST, school(p) + "/legal-holds", p.adminB(), body("targetType", "SCHOOL", "targetId",
				p.schoolId(), "reasonCode", "OTHER"))).isEqualTo(404);
		String schoolB = "/api/v1/schools/" + p.schoolB() + "/data-governance";
		assertThat(get(schoolB + "/legal-holds", p.adminB()).get("items")).isEmpty();
		assertThat(statusOf(HttpMethod.POST, schoolB + "/legal-holds/" + id(hold) + "/release", p.adminB(), null)).isEqualTo(404);
		assertThat(ids(get(school(p) + "/legal-holds?active=true", p.admin()))).containsExactly(id(hold).toString());
		post(PLATFORM + "/legal-holds/" + id(hold) + "/release", this.personas.platformAdmin(), null, 200);
		assertThat(code(post(school(p) + "/legal-holds/" + id(hold) + "/release", p.admin(), null, 409)))
			.isEqualTo("governance.hold_already_released");
		assertThat(code(post(school(p) + "/legal-holds", p.admin(), body("targetType", "USER", "targetId", p.s1(), "reasonCode", "OTHER",
				"note", "x".repeat(501)), 400))).isEqualTo("governance.note_too_long");
		assertThat(auditRowsContaining("ABC123")).isZero();
	}

	@Test
	void schoolAdministratorsReadTheirEffectivePoliciesAndThePlatformSetsThem() throws Exception {
		Pf p = pf("dsr-policy");
		JsonNode policies = get(school(p) + "/retention-policies", p.admin());
		assertThat(policies.get("enabled").asBoolean()).isFalse();
		assertThat(policies.findValuesAsString("category")).contains("NOTIFICATIONS", "PORTFOLIO_DELETED_ITEMS", "GUARDIAN_INVITATIONS");
		Persona platform = this.personas.platformAdmin();
		JsonNode set = call(HttpMethod.PUT, PLATFORM + "/retention-policies", platform, body("scopeType", "SCHOOL", "schoolId", p.schoolId(),
				"category", "NOTIFICATIONS", "retentionDays", 730, "action", "DELETE"), 200);
		try {
			assertThat(code(call(HttpMethod.PUT, PLATFORM + "/retention-policies", platform, body("scopeType", "PLATFORM", "category",
					"NOTIFICATIONS", "retentionDays", 30, "action", "ANONYMIZE"), 422))).isEqualTo("governance.action_not_supported");
			assertThat(code(call(HttpMethod.PUT, PLATFORM + "/retention-policies", platform, body("scopeType", "PLATFORM", "category",
					"NO_SUCH_THING", "retentionDays", 30, "action", "DELETE"), 422))).isEqualTo("governance.unknown_category");
			JsonNode after = get(school(p) + "/retention-policies", p.admin());
			after.get("policies").forEach((row) -> {
				if (row.get("category").asString().equals("NOTIFICATIONS")) {
					assertThat(row.get("retentionDays").asInt()).isEqualTo(730);
					assertThat(row.get("source").asString()).isEqualTo("SCHOOL");
				}
			});
			String platformRow = this.jdbc.queryForObject(
					"select id::text from retention_policies where scope_type = 'PLATFORM' and data_category = 'NOTIFICATIONS'", String.class);
			assertThat(code(call(HttpMethod.DELETE, PLATFORM + "/retention-policies/" + platformRow, platform, null, 409)))
				.isEqualTo("governance.platform_policy_required");
		}
		finally {
			call(HttpMethod.DELETE, PLATFORM + "/retention-policies/" + id(set), platform, null, 204);
		}
		assertThat(statusOf(HttpMethod.GET, school(p) + "/retention-policies", p.adminB(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, PLATFORM + "/retention-policies", p.admin(), null)).isEqualTo(403);
	}

}
