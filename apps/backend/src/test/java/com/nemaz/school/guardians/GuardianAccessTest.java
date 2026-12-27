package com.nemaz.school.guardians;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Fixture;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a link grants: the guardian rule of class view, the roster split, the GuardianAccess API, custody restriction,
 * revocation, verifier rules, restriction-note visibility and links created by the school.
 */
@IntegrationTest
class GuardianAccessTest extends GuardianTestSupport {

	@Autowired
	GuardianAccess guardians;

	@Autowired
	ClassAccess classAccess;

	private Persona persona(Name name) {
		return this.personas.get(name);
	}

	private static CurrentUser user(Persona p) {
		return new CurrentUser(p.userId(), null, null, List.of());
	}

	@Test
	void guardianPersonasSeeExactlyTheirChildsClassAndRecord() throws Exception {
		Fixture f = this.personas.fixture();
		UUID a1 = persona(Name.STUDENT_A1).userId();
		UUID a2 = persona(Name.STUDENT_A2).userId();
		String class8A = school(f.schoolA()) + "/classes/" + f.class8A();
		Persona guardian = persona(Name.GUARDIAN_A1);

		JsonNode classView = get(class8A, guardian);
		assertThat(classView.get("name").asString()).isEqualTo("8A");
		assertThat(classView.has("myMembership")).isFalse();
		assertThat(get(class8A + "/teachers", guardian)).isNotEmpty();
		assertThat(errorCode(call(HttpMethod.GET, class8A + "/students", guardian, null, 404))).isEqualTo("class.not_found");
		assertThat(get(school(f.schoolA()) + "/students/" + a1, guardian).get("accessLevel").asString()).isEqualTo("FULL");
		call(HttpMethod.GET, school(f.schoolA()) + "/students/" + a2, guardian, null, 404);
		call(HttpMethod.GET, school(f.schoolA()) + "/classes/" + f.class7B(), guardian, null, 404);
		// a classmate of the child would be BASIC for a student: a guardian gets nothing
		UUID classmate = this.personas.newStudent(f.schoolA(), "classmate");
		UUID shared = this.personas.newClass(f.schoolA(), "Shared");
		this.personas.addStudentToClass(f.schoolA(), shared, a1);
		this.personas.addStudentToClass(f.schoolA(), shared, classmate);
		call(HttpMethod.GET, school(f.schoolA()) + "/students/" + classmate, guardian, null, 404);
		assertThat(get(school(f.schoolA()) + "/students/" + classmate, persona(Name.STUDENT_A1)).get("accessLevel")
			.asString()).isEqualTo("BASIC");
		// unchanged for members: the student and the teacher still see the roster
		assertThat(get(class8A + "/students", persona(Name.STUDENT_A1))).isNotEmpty();
		assertThat(get(class8A + "/students", persona(Name.TEACHER_LEAD_A)).get(0).get("accessLevel").asString())
			.isEqualTo("FULL");
		assertThat(this.classAccess.canView(user(guardian), f.class8A())).isTrue();
		assertThat(this.classAccess.canViewRoster(user(guardian), f.class8A())).isFalse();
		assertThat(this.classAccess.canTeach(user(guardian), f.class8A())).isFalse();

		for (Name nobody : List.of(Name.GUARDIAN_PENDING_A1, Name.GUARDIAN_RESTRICTED_A1, Name.GUARDIAN_REVOKED_A1,
				Name.UNRELATED_ADULT)) {
			Persona p = persona(nobody);
			call(HttpMethod.GET, class8A, p, null, 404);
			call(HttpMethod.GET, school(f.schoolA()) + "/students/" + a1, p, null, 404);
			assertThat(get("/api/v1/me/children", p).get("children")).as(nobody.name()).isEmpty();
			assertThat(get("/api/v1/me", p).get("memberships")).as(nobody.name()).isEmpty();
			assertThat(this.guardians.isActiveGuardian(p.userId(), a1)).as(nobody.name()).isFalse();
		}
		// the pending persona's own link to A1 (the authorization matrix may leave it other pending links to children of its own)
		List<String> pendingChildren = new java.util.ArrayList<>();
		get("/api/v1/me/children", persona(Name.GUARDIAN_PENDING_A1)).get("pending")
			.forEach((link) -> pendingChildren.add(link.get("childFirstName").asString()));
		assertThat(pendingChildren).containsOnlyOnce("student-a1");
		assertThat(pendingChildren).allMatch((name) -> name.equals("student-a1") || name.startsWith("matrix-"));
		// the authorization matrix may leave this persona pending links to children of its own ("matrix-..."): none to A1
		List<String> restrictedPending = new java.util.ArrayList<>();
		get("/api/v1/me/children", persona(Name.GUARDIAN_RESTRICTED_A1)).get("pending")
			.forEach((link) -> restrictedPending.add(link.get("childFirstName").asString()));
		assertThat(restrictedPending).allMatch((name) -> name.startsWith("matrix-"));
		assertThat(get("/api/v1/me", guardian).get("memberships").get(0).get("type").asString()).isEqualTo("GUARDIAN");

		// GuardianAccess
		assertThat(this.guardians.isActiveGuardian(guardian.userId(), a1)).isTrue();
		assertThat(this.guardians.can(guardian.userId(), a1, GuardianPermission.GIVE_CONSENT)).isTrue();
		assertThat(this.guardians.guardiansOf(a1)).extracting(GuardianAccess.GuardianGrant::guardianId)
			.containsExactly(guardian.userId());
		assertThat(this.guardians.childrenOf(guardian.userId())).extracting(GuardianAccess.GuardianGrant::studentId)
			.containsExactly(a1);
	}

	@Test
	void flagsCustodyRestrictionAndRevocationApplyToTheNextRequest() throws Exception {
		Setup s = setup("Access change school");
		UUID adult = this.personas.newUser("parent").userId();
		UUID link = this.personas.linkGuardian(s.studentId(), adult, "ACTIVE", false);
		Persona guardian = as(adult);
		String classUrl = school(s.schoolId()) + "/classes/" + s.classId();
		String linkUrl = school(s.schoolId()) + "/guardian-links/" + link;
		get(classUrl, guardian);

		// without can_view_academics: no class, but still the child and its record
		this.jdbc.update("update student_guardians set can_view_academics = false where id = ?", link);
		call(HttpMethod.GET, classUrl, guardian, null, 404);
		assertThat(get("/api/v1/me/children", guardian).get("children").get(0).get("schools").get(0).get("classes"))
			.isEmpty();
		call(HttpMethod.PATCH, linkUrl, s.admin(), Map.of("permissions", Map.of("canViewAcademics", true)), 200);
		get(classUrl, guardian);

		// a custody restriction grants nothing at all, whatever the flags
		JsonNode restricted = call(HttpMethod.PATCH, linkUrl, s.admin(),
				Map.of("custodyRestricted", true, "restrictionNote", "Court order 12/2026"), 200);
		assertThat(restricted.get("restrictionNote").asString()).isEqualTo("Court order 12/2026");
		call(HttpMethod.GET, classUrl, guardian, null, 404);
		call(HttpMethod.GET, school(s.schoolId()) + "/students/" + s.studentId(), guardian, null, 404);
		assertThat(get("/api/v1/me/children", guardian).get("children")).isEmpty();
		assertThat(this.guardians.guardiansOf(s.studentId())).isEmpty();
		assertThat(this.guardians.can(adult, s.studentId(), GuardianPermission.GIVE_CONSENT)).isFalse();

		// teachers never see a custody-restricted link, not even that it exists; administrators see all of it
		String guardiansUrl = school(s.schoolId()) + "/students/" + s.studentId() + "/guardians";
		assertThat(get(guardiansUrl, s.lead())).isEmpty();
		JsonNode forAdmin = get(guardiansUrl, s.admin()).get(0);
		assertThat(forAdmin.get("restrictionNote").asString()).isEqualTo("Court order 12/2026");
		assertThat(forAdmin.get("custodyRestricted").asBoolean()).isTrue();
		assertThat(this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs"
				+ " where target_id = ?", String.class, link)).isNotEmpty()
			.noneMatch((row) -> row.contains("Court order"));
		// ...not even by its id: a teacher who tries to change it is told it does not exist
		call(HttpMethod.PATCH, linkUrl, s.lead(), Map.of("custodyRestricted", false), 404);

		call(HttpMethod.PATCH, linkUrl, s.admin(), Map.of("custodyRestricted", false), 200);
		get(classUrl, guardian);
		// lifted: teachers see names, relationship and status again, but never the note or contact details
		JsonNode forTeacher = get(guardiansUrl, s.lead()).get(0);
		assertThat(forTeacher.has("restrictionNote")).isFalse();
		assertThat(forTeacher.has("guardianPhone")).isFalse();
		assertThat(forTeacher.get("custodyRestricted").asBoolean()).isFalse();
		assertThat(forTeacher.get("guardianName").asString()).isEqualTo("parent");
		post(linkUrl + "/revoke", s.admin(), null, 200);
		call(HttpMethod.GET, classUrl, guardian, null, 404);
		assertThat(get("/api/v1/me", guardian).get("memberships")).isEmpty();
		call(HttpMethod.PATCH, linkUrl, s.admin(), Map.of("primary", true), 409);
	}

	@Test
	void aTeacherNeverApprovesOrRejectsARequestFromTheirOwnInvitation() throws Exception {
		Setup s = setup("Four eyes school");
		String phone = newPhone();
		String token = inviteBySms(s, s.lead(), phone);
		acceptWithCode(token(token), phone, Map.of("displayName", "Almaz Bekele", "preferredLanguage", "en"));
		String base = school(s.schoolId()) + "/guardian-links/" + linkOf(s.studentId(), userByPhone(phone)).get("id").asString();
		assertThat(errorCode(post(base + "/approve", s.lead(), null, 403))).isEqualTo("guardian_link.verify_own_invitation");
		assertThat(errorCode(post(base + "/reject", s.lead(), Map.of("note", "x"), 403)))
			.isEqualTo("guardian_link.verify_own_invitation");
		assertThat(linkOf(s.studentId(), userByPhone(phone)).get("status").asString()).isEqualTo("PENDING");
		// another lead teacher of the same student may decide it
		UUID otherLead = this.personas.newTeacher(s.schoolId(), "four-eyes-other-lead");
		UUID otherClass = this.personas.newClass(s.schoolId(), "1A art");
		this.personas.addTeacherToClass(s.schoolId(), otherClass, otherLead, "LEAD", null);
		this.personas.addStudentToClass(s.schoolId(), otherClass, s.studentId());
		assertThat(post(base + "/approve", as(otherLead), null, 200).get("status").asString()).isEqualTo("ACTIVE");

		// an administrator still verifies an invitation of their own
		String second = newPhone();
		String adminToken = inviteBySms(s, s.admin(), second);
		acceptWithCode(token(adminToken), second, Map.of("displayName", "Hana Bekele", "preferredLanguage", "en"));
		String secondLink = linkOf(s.studentId(), userByPhone(second)).get("id").asString();
		post(school(s.schoolId()) + "/guardian-links/" + secondLink + "/approve", s.admin(), null, 200);
	}

	@Test
	void aCustodyRestrictedRequestIsInvisibleToTeachersEvenByItsId() throws Exception {
		Setup s = setup("Restricted request school");
		UUID co = this.personas.newTeacher(s.schoolId(), "restricted-co");
		this.personas.addTeacherToClass(s.schoolId(), s.classId(), co, "CO_TEACHER", null);
		UUID link = this.personas.linkGuardian(s.studentId(), this.personas.newUser("restricted-adult").userId(), "PENDING", true);
		String base = school(s.schoolId()) + "/guardian-links/" + link;
		for (Persona teacher : List.of(s.lead(), as(co))) {
			assertThat(errorCode(post(base + "/approve", teacher, null, 404))).isEqualTo("guardian_link.not_found");
			assertThat(errorCode(post(base + "/reject", teacher, Map.of("note", "x"), 404))).isEqualTo("guardian_link.not_found");
		}
		post(base + "/reject", s.admin(), Map.of("note", "Restricted"), 200);
	}

	@Test
	void onlyLeadTeachersVerifyAndTheSettingLeavesItToAdministrators() throws Exception {
		Setup s = setup("Verifier school");
		UUID coTeacher = this.personas.newTeacher(s.schoolId(), "co");
		this.personas.addTeacherToClass(s.schoolId(), s.classId(), coTeacher, "CO_TEACHER", null);
		UUID first = this.personas.linkGuardian(s.studentId(), this.personas.newUser("p1").userId(), "PENDING", false);
		String approve = school(s.schoolId()) + "/guardian-links/" + first + "/approve";
		assertThat(errorCode(post(approve, as(coTeacher), null, 403))).isEqualTo("guardian.access_denied");
		call(HttpMethod.GET, school(s.schoolId()) + "/guardian-links", as(coTeacher), null, 403);
		post(approve, s.lead(), null, 200);
		assertThat(errorCode(post(approve, s.lead(), null, 409))).isEqualTo("guardian_link.not_pending");

		setting(s.schoolId(), "guardians.teachers_can_verify", false);
		UUID second = this.personas.linkGuardian(s.studentId(), this.personas.newUser("p2").userId(), "PENDING", false);
		post(school(s.schoolId()) + "/guardian-links/" + second + "/approve", s.lead(), null, 403);
		call(HttpMethod.GET, school(s.schoolId()) + "/guardian-links", s.lead(), null, 403);
		JsonNode rejected = post(school(s.schoolId()) + "/guardian-links/" + second + "/reject", s.admin(),
				Map.of("note", "Not a parent"), 200);
		assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
		UUID rejectedAdult = UUID.fromString(rejected.get("guardianId").asString());
		assertThat(this.jdbc.queryForObject(
				"select title from notifications where user_id = ? and type_code = 'GUARDIAN_LINK_REJECTED'", String.class,
				rejectedAdult)).isEqualTo("Link request not approved");
		// another school's administrator cannot see the link
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Other verifier school"), "other-admin");
		post(school(s.schoolId()) + "/guardian-links/" + first + "/revoke", otherAdmin, null, 404);
	}

	@Test
	void theSchoolLinksAnAdultItKnowsAndOnlyOnePrimaryGuardian() throws Exception {
		Setup s = setup("Admin link school");
		String phone = newPhone();
		JsonNode link = post(school(s.schoolId()) + "/students/" + s.studentId() + "/guardians", s.admin(),
				Map.of("phone", "0" + phone.substring(4), "name", "Hirut Tesfaye", "relationshipType", "MOTHER"), 201);
		assertThat(link.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(link.get("verificationMethod").asString()).isEqualTo("SCHOOL_VERIFIED");
		assertThat(link.get("requestedVia").asString()).isEqualTo("ADMIN");
		assertThat(this.messages.awaitMessage(phone)).contains("Admin link school");
		UUID adult = userByPhone(phone);
		assertThat(get("/api/v1/me/children", as(adult)).get("children")).hasSize(1);
		// the same adult again: the same link
		JsonNode again = post(school(s.schoolId()) + "/students/" + s.studentId() + "/guardians", s.admin(),
				Map.of("phone", phone, "name", "Hirut", "relationshipType", "MOTHER"), 201);
		assertThat(again.get("id").asString()).isEqualTo(link.get("id").asString());

		UUID other = this.personas.linkGuardian(s.studentId(), this.personas.newUser("father").userId(), "ACTIVE", false);
		call(HttpMethod.PATCH, school(s.schoolId()) + "/guardian-links/" + link.get("id").asString(), s.admin(),
				Map.of("primary", true), 200);
		call(HttpMethod.PATCH, school(s.schoolId()) + "/guardian-links/" + other, s.admin(), Map.of("primary", true), 200);
		assertThat(this.jdbc.queryForList("select id from student_guardians where student_id = ? and is_primary", UUID.class,
				s.studentId())).containsExactly(other);
		// a teacher cannot create links
		post(school(s.schoolId()) + "/students/" + s.studentId() + "/guardians", s.lead(),
				Map.of("phone", newPhone(), "name", "X", "relationshipType", "OTHER"), 403);
	}

	@Test
	void theAnswerToALinkShowsOnlyWhatWasTyped() throws Exception {
		Setup s = setup("Typed link school");
		String url = school(s.schoolId()) + "/students/" + s.studentId() + "/guardians";
		Persona existing = this.personas.newUser("Real Guardian Account");
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, existing.userId());
		this.jdbc.update("update users set email = ?, email_verified_at = now() where id = ?", "hidden-guardian@example.com",
				existing.userId());
		JsonNode found = post(url, s.admin(), Map.of("phone", phone, "name", "Typed Name", "relationshipType", "MOTHER"), 201);
		assertThat(found.get("guardianName").asString()).isEqualTo("Typed Name");
		assertThat(found.toString()).doesNotContain("Real Guardian Account").doesNotContain("hidden-guardian");
		assertThat(found.has("guardianEmail") && !found.get("guardianEmail").isNull()).isFalse();
		// the answer shows the typed phone when the account was found by e-mail
		UUID byEmail = this.personas.newUser("Found By Email").userId();
		this.jdbc.update("update users set email = ?, email_verified_at = now() where id = ?", "guardian-found@example.com", byEmail);
		String typedPhone = newPhone();
		JsonNode typed = post(url, s.admin(), Map.of("email", "guardian-found@example.com", "phone", typedPhone, "name", "Typed Three",
				"relationshipType", "AUNT_UNCLE"), 201);
		assertThat(typed.get("guardianPhone").asString()).isEqualTo(typedPhone.substring(0, 5) + "****" + typedPhone.substring(typedPhone.length() - 3));
	}

	@Test
	void anAccountThatIsNotActiveIsNeverLinkedAsAGuardianAndTheRefusalIsAuditedAndCounted() throws Exception {
		Setup s = setup("Refused link school");
		String url = school(s.schoolId()) + "/students/" + s.studentId() + "/guardians";
		UUID locked = this.personas.createUser("Locked Guardian", "LOCKED");
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, locked);
		for (int i = 0; i < 10; i++) {
			JsonNode refused = post(url, s.admin(), Map.of("phone", phone, "name", "Typed Two", "relationshipType", "FATHER"), 409);
			assertThat(errorCode(refused)).isEqualTo("user.contact_unavailable");
			assertThat(refused.toString()).doesNotContain("Locked Guardian");
		}
		assertThat(errorCode(post(url, s.admin(), Map.of("phone", phone, "name", "Typed Two", "relationshipType", "FATHER"), 429)))
			.isEqualTo("auth.rate_limited");
		// past the limit an unknown contact and an active account answer the same 429
		assertThat(errorCode(post(url, s.admin(), Map.of("phone", newPhone(), "name", "Unknown", "relationshipType", "FATHER"), 429)))
			.isEqualTo("auth.rate_limited");
		UUID activeUser = this.personas.newUser("active-guardian").userId();
		String activePhone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, activeUser);
		assertThat(errorCode(post(url, s.admin(), Map.of("phone", activePhone, "name", "Active", "relationshipType", "FATHER"), 429)))
			.isEqualTo("auth.rate_limited");
		assertThat(this.jdbc.queryForObject("select count(*) from student_guardians where guardian_id = ?", Integer.class, activeUser)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from student_guardians where guardian_id = ?", Integer.class, locked)).isZero();
		assertThat(this.jdbc.queryForObject("select status from users where id = ?", String.class, locked)).isEqualTo("LOCKED");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'user.attach_refused' and school_id = ? and actor_user_id = ?",
				Integer.class, s.schoolId(), s.admin().userId())).as("one per refusal; the answers past the limit are not refusals").isEqualTo(10);
	}

	@Test
	void guardiansSeeTheirChildrensAvatarsOnly() throws Exception {
		Setup s = setup("Avatar school");
		UUID adult = this.personas.newUser("avatar-parent").userId();
		this.personas.linkGuardian(s.studentId(), adult, "ACTIVE", false);
		UUID otherChild = this.personas.newStudent(s.schoolId(), "Other child");
		UUID mine = avatar(s.studentId());
		UUID theirs = avatar(otherChild);
		get("/api/v1/media/" + mine, as(adult));
		call(HttpMethod.GET, "/api/v1/media/" + theirs, as(adult), null, 404);
	}

	/** A READY avatar of the user (row only: reads are authorized from the row). */
	private UUID avatar(UUID userId) {
		UUID id = com.nemaz.school.common.id.Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind,
				                   size_bytes, status, width, height, created_at)
				values (?, ?, 'AVATAR', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, 'READY', 10, 10, ?)""",
				id, userId, userId, "users/" + userId + "/avatar/" + id + "/original", Timestamp.from(Instant.now()));
		return id;
	}

}
