package com.nemaz.school.engagement;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.CertificatesSwitch;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The certificate of an earned badge (rule book C1, C3, C4, C6, D75): who may print it (families only after the school opts in), when
 * there is none, which template applies, the language, the class sheet and the flags the clients use.
 */
@IntegrationTest
class CertificateReadApiTest extends CertificateTestSupport {

	private record World(Feed f, UUID badge) {
	}

	/** A certificate school with a badge earned by s1 (Abel) and s2 (Bethlehem). */
	private World world(String label) throws Exception {
		Feed f = certificateSchool(label);
		UUID badge = badge(f, "star", "Star of the term");
		award(f, f.s1(), badge);
		award(f, f.s2(), badge);
		return new World(f, badge);
	}

	private int status(Persona who, World w, UUID student) throws Exception {
		return statusOf(HttpMethod.GET, certificateUrl(w.f(), student, w.badge()), who, null);
	}

	private JsonNode certificate(World w, UUID student, String query) throws Exception {
		return call(HttpMethod.GET, certificateUrl(w.f(), student, w.badge()) + query, w.f().admin(), null, 200);
	}

	// --- who may print (C3) -------------------------------------------------------------------

	@Test
	void c3StaffMayPrintAndFamiliesNeedTheSchoolToOptIn() throws Exception {
		World w = world("Cert read who");
		Feed f = w.f();
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Cert read who other school"), "cert-read-who-other-admin");
		// staff: points readers and the student's teachers
		for (Persona staff : new Persona[] { f.admin(), f.lead(), f.co(), f.subject() }) {
			assertThat(status(staff, w, f.s1())).as(staff.name()).isEqualTo(200);
		}
		// a teacher of another class, the other school's administrator, a stranger
		assertThat(status(f.otherTeacher(), w, f.s1())).isEqualTo(404);
		assertThat(status(otherAdmin, w, f.s1())).isEqualTo(404);
		assertThat(status(null, w, f.s1())).isEqualTo(401);
		// families: off by default (the owner's decision): a refusal they can understand (403) for the child and the live guardian, none for others
		assertThat(this.jdbc.queryForObject("select count(*) from settings where key = 'engagement.certificates.families_enabled'", Integer.class)).isNotNull();
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), f.student1(), null, 403))).isEqualTo("points.access_denied");
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), f.guardian1(), null, 403))).isEqualTo("points.access_denied");
		setFamilies(f, true);
		assertThat(status(f.student1(), w, f.s1())).isEqualTo(200);
		assertThat(status(f.guardian1(), w, f.s1())).isEqualTo(200);
		// never somebody else's child: a classmate (403), another child's guardian, a custody-restricted or revoked guardian, another class's student
		assertThat(status(f.student1(), w, f.s2())).isEqualTo(403);
		assertThat(status(f.student2(), w, f.s1())).isEqualTo(403);
		assertThat(status(f.guardian2(), w, f.s1())).isEqualTo(404);
		assertThat(status(f.restricted(), w, f.s1())).isEqualTo(404);
		assertThat(status(f.revoked(), w, f.s1())).isEqualTo(404);
		assertThat(status(f.otherGuardian(), w, f.s1())).isEqualTo(404);
		assertThat(status(f.otherStudent(), w, f.s1())).isEqualTo(404);
		// switched off again: the staff still print, families are refused again
		setFamilies(f, false);
		assertThat(status(f.admin(), w, f.s1())).isEqualTo(200);
		assertThat(status(f.lead(), w, f.s1())).isEqualTo(200);
		assertThat(status(f.student1(), w, f.s1())).isEqualTo(403);
		assertThat(status(f.guardian1(), w, f.s1())).isEqualTo(403);
	}

	@Test
	void c2FeatureOffAndBadgesOffAreRefusedAfterTheAccessCheck() throws Exception {
		World w = world("Cert read switches");
		Feed f = w.f();
		setFamilies(f, true);
		CertificatesSwitch.off(this.configuration, this.personas, f.schoolId());
		for (Persona who : new Persona[] { f.admin(), f.lead(), f.student1(), f.guardian1() }) {
			assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), who, null, 403))).as(who.name()).isEqualTo("certificate.feature_disabled");
		}
		// the access check comes first: somebody who may not see the child is not told about the feature
		assertThat(status(f.otherStudent(), w, f.s1())).isEqualTo(404);
		assertThat(status(f.student1(), w, f.s2())).isEqualTo(403);
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), f.guardian2(), null, 404))).isNotEqualTo("certificate.feature_disabled");
		CertificatesSwitch.on(this.configuration, this.personas, f.schoolId());
		assertThat(status(f.student1(), w, f.s1())).isEqualTo(200);
		setting(f.schoolId(), "engagement.badges.enabled", false);
		for (Persona who : new Persona[] { f.admin(), f.lead(), f.student1() }) {
			assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), who, null, 409))).as(who.name()).isEqualTo("points.badges_disabled");
		}
		assertThat(code(call(HttpMethod.GET, sheetUrl(f, f.classId(), w.badge()), f.lead(), null, 409))).isEqualTo("points.badges_disabled");
	}

	// --- what a certificate is for (C1) -------------------------------------------------------

	@Test
	void c13ARevokedAwardNoAwardAndAnotherSchoolsBadgeHaveNoCertificateButADeactivatedBadgeKeepsIt() throws Exception {
		World w = world("Cert read none");
		Feed f = w.f();
		// s3 never earned it
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s3(), w.badge()), f.admin(), null, 404))).isEqualTo("certificate.not_found");
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), UUID.randomUUID()), f.admin(), null, 404))).isEqualTo("certificate.not_found");
		Feed other = certificateSchool("Cert read none other");
		UUID foreign = badge(other, "other_star", "Other star");
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), foreign), f.admin(), null, 404))).isEqualTo("certificate.not_found");
		// revoked: no certificate for anybody, the points view lists no badge either
		revoke(f, f.s2(), w.badge());
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s2(), w.badge()), f.admin(), null, 404))).isEqualTo("certificate.not_found");
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s2(), w.badge()), f.lead(), null, 404))).isEqualTo("certificate.not_found");
		// a badge switched off after it was earned keeps its certificate (the award stands)
		call(HttpMethod.PATCH, f.api() + "/badges/" + w.badge(), f.admin(), Map.of("active", false), 200);
		JsonNode kept = certificate(w, f.s1(), "");
		assertThat(kept.get("badge").get("id").asString()).isEqualTo(w.badge().toString());
	}

	@Test
	void c1HomePointsNeverEarnABadgeSoNeverACertificate() throws Exception {
		Feed f = certificateSchool("Cert read home points");
		// a POINTS_TOTAL badge of one point: a guardian's HOME award does not reach it (D2), so there is nothing to print
		JsonNode badge = call(HttpMethod.POST, f.api() + "/badges", f.admin(), Map.of("code", "first_point", "names", Map.of("en", "First point"), "criteriaType", "POINTS_TOTAL",
				"criteria", Map.of("threshold", 1)), 201);
		JsonNode homeCategory = null;
		for (JsonNode c : call(HttpMethod.GET, f.api() + "/point-categories?context=HOME", f.admin(), null, 200)) {
			homeCategory = c;
			break;
		}
		if (homeCategory != null) {
			call(HttpMethod.POST, f.api() + "/students/" + f.s1() + "/home-points", f.guardian1(), Map.of("categoryId", homeCategory.get("id").asString()), 201);
		}
		assertThat(count("select count(*) from student_badges where student_id = ? and school_id = ?", f.s1(), f.schoolId())).isZero();
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), uuid(badge, "id")), f.admin(), null, 404))).isEqualTo("certificate.not_found");
	}

	// --- the certificate (C4, C6) -------------------------------------------------------------

	@Test
	void c6TheViewHasEverythingTheWebDrawsAndTheBuiltInTemplateWhenNothingIsConfigured() throws Exception {
		World w = world("Cert read view");
		Feed f = w.f();
		JsonNode c = certificate(w, f.s1(), "");
		assertThat(c.get("studentId").asString()).isEqualTo(f.s1().toString());
		assertThat(c.get("studentName").asString()).isEqualTo(this.jdbc.queryForObject("select display_name from users where id = ?", String.class, f.s1()));
		assertThat(c.get("awardedAt").asString()).isNotBlank();
		assertThat(c.get("badge").get("id").asString()).isEqualTo(w.badge().toString());
		assertThat(c.get("badge").get("name").asString()).isEqualTo("Star of the term");
		assertThat(c.get("badge").get("icon").asString()).isEqualTo("star");
		assertThat(c.get("badge").get("names").get("en").asString()).isEqualTo("Star of the term");
		JsonNode school = c.get("school");
		assertThat(school.get("id").asString()).isEqualTo(f.schoolId().toString());
		assertThat(school.get("name").asString()).isEqualTo("Cert read view");
		assertThat(school.get("timeZone").asString()).isEqualTo(this.jdbc.queryForObject("select timezone from schools where id = ?", String.class, f.schoolId()));
		assertThat(school.get("calendarCode").asString()).isEqualTo(this.jdbc.queryForObject("select default_calendar_code from schools where id = ?", String.class, f.schoolId()));
		assertThat(school.has("logoMediaId") && !school.get("logoMediaId").isNull()).isFalse();
		List<String> languages = strings(c.get("languages"));
		assertThat(languages).isNotEmpty().doesNotHaveDuplicates();
		assertThat(languages.getFirst()).isEqualTo(this.jdbc.queryForObject("select default_language_code from schools where id = ?", String.class, f.schoolId()));
		assertThat(c.get("language").asString()).isIn(languages);
		JsonNode t = c.get("template");
		assertThat(t.has("id") && !t.get("id").isNull()).isFalse(); // built in
		assertThat(t.get("design").asString()).isEqualTo("CLASSIC");
		assertThat(t.get("palette").asString()).isEqualTo("GRAPE");
		assertThat(t.get("pageSize").asString()).isEqualTo("A4");
		assertThat(t.get("orientation").asString()).isEqualTo("LANDSCAPE");
		assertThat(t.get("options").get("showLogo").asBoolean()).isTrue();
		assertThat(t.get("options").get("showBadgeDescription").asBoolean()).isFalse();
		assertThat(t.get("options").get("showDate").asBoolean()).isTrue();
		assertThat(t.get("signatures")).isEmpty();
		assertThat(t.get("texts").size()).isZero();
		// the logo is the school's when it has a READY one
		UUID logo = artUpload(f.admin(), f.schoolId());
		this.jdbc.update("update schools set logo_media_id = ? where id = ?", logo, f.schoolId());
		assertThat(certificate(w, f.s1(), "").get("school").get("logoMediaId").asString()).isEqualTo(logo.toString());
	}

	@Test
	void c4TheBadgesTemplateThenTheDefaultThenTheBuiltInOne() throws Exception {
		World w = world("Cert read templates");
		Feed f = w.f();
		UUID other = badge(f, "other", "Other badge");
		award(f, f.s1(), other);
		JsonNode def = template(f, map("name", "Default", "design", "MODERN", "palette", "SKY", "isDefault", true));
		JsonNode own = template(f, map("name", "Own", "design", "STARS", "palette", "CORAL", "pageSize", "LETTER", "orientation", "PORTRAIT", "badgeIds", List.of(w.badge())));
		// the badge's own, the default for another badge
		assertThat(certificate(w, f.s1(), "").get("template").get("id").asString()).isEqualTo(own.get("id").asString());
		assertThat(certificate(w, f.s1(), "").get("template").get("design").asString()).isEqualTo("STARS");
		assertThat(certificate(w, f.s1(), "").get("template").get("pageSize").asString()).isEqualTo("LETTER");
		JsonNode viaDefault = call(HttpMethod.GET, certificateUrl(f, f.s1(), other), f.admin(), null, 200);
		assertThat(viaDefault.get("template").get("id").asString()).isEqualTo(def.get("id").asString());
		assertThat(viaDefault.get("template").get("design").asString()).isEqualTo("MODERN");
		// the badge's template switched off: the default takes over
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + own.get("id").asString(), f.admin(), map("active", false), 200);
		assertThat(certificate(w, f.s1(), "").get("template").get("id").asString()).isEqualTo(def.get("id").asString());
		// the default switched off too: the built-in one prints, for both badges
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + def.get("id").asString(), f.admin(), map("active", false), 200);
		assertThat(certificate(w, f.s1(), "").get("template").get("design").asString()).isEqualTo("CLASSIC");
		assertThat(certificate(w, f.s1(), "").get("template").has("id") && !certificate(w, f.s1(), "").get("template").get("id").isNull()).isFalse();
		// the badge's own wins again when it is back
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + own.get("id").asString(), f.admin(), map("active", true), 200);
		assertThat(certificate(w, f.s1(), "").get("template").get("id").asString()).isEqualTo(own.get("id").asString());
		// the same for a class sheet and for a family's own print
		setFamilies(f, true);
		assertThat(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), f.guardian1(), null, 200).get("template").get("design").asString()).isEqualTo("STARS");
	}

	@Test
	void c4TextsTitlesAndArtAreResolvedForTheLanguageAndInactiveArtIsLeftOut() throws Exception {
		World w = world("Cert read language");
		Feed f = w.f();
		List<String> languages = strings(certificate(w, f.s1(), "").get("languages"));
		String first = languages.getFirst();
		String second = languages.size() > 1 ? languages.get(1) : null;
		UUID background = artId(f, "BACKGROUND", "Frame");
		UUID signature = artId(f, "SIGNATURE", "Signature");
		UUID emblem = artId(f, "EMBLEM", "Seal");
		Map<String, Object> texts = new java.util.LinkedHashMap<>();
		texts.put(first, Map.of("headline", "First headline", "closing", "First closing"));
		Map<String, Object> titles = new java.util.LinkedHashMap<>();
		titles.put(first, "First title");
		if (second != null) {
			texts.put(second, Map.of("presented", "Second presented"));
			titles.put(second, "Second title");
		}
		template(f, map("name", "T", "texts", texts, "backgroundArtId", background, "emblemArtId", emblem, "isDefault", true,
				"signatures", List.of(map("name", "A. Principal", "titles", titles, "artId", signature), map("name", "No art"))));
		JsonNode c = certificate(w, f.s1(), "?language=" + first);
		assertThat(c.get("language").asString()).isEqualTo(first);
		JsonNode t = c.get("template");
		assertThat(t.get("texts").get("headline").asString()).isEqualTo("First headline");
		assertThat(t.get("texts").get("closing").asString()).isEqualTo("First closing");
		assertThat(t.get("texts").has("presented") && !t.get("texts").get("presented").isNull()).isFalse();
		assertThat(t.get("backgroundMediaId").asString()).isEqualTo(this.jdbc.queryForObject("select media_id from certificate_art where id = ?", UUID.class, background).toString());
		assertThat(t.get("emblemMediaId").asString()).isNotBlank();
		assertThat(t.get("signatures")).hasSize(2);
		assertThat(t.get("signatures").get(0).get("name").asString()).isEqualTo("A. Principal");
		assertThat(t.get("signatures").get(0).get("title").asString()).isEqualTo("First title");
		assertThat(t.get("signatures").get(0).get("artMediaId").asString()).isNotBlank();
		assertThat(t.get("signatures").get(1).has("artMediaId") && !t.get("signatures").get(1).get("artMediaId").isNull()).isFalse();
		if (second != null) {
			JsonNode other = certificate(w, f.s1(), "?language=" + second);
			assertThat(other.get("language").asString()).isEqualTo(second);
			assertThat(other.get("template").get("texts").get("presented").asString()).isEqualTo("Second presented");
			assertThat(other.get("template").get("texts").has("headline") && !other.get("template").get("texts").get("headline").isNull()).isFalse();
			assertThat(other.get("template").get("signatures").get(0).get("title").asString()).isEqualTo("Second title");
		}
		// a language the school does not offer
		assertThat(code(call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()) + "?language=zz", f.admin(), null, 400))).isEqualTo("certificate.language_unsupported");
		// without a language: the viewer's when the school offers it (the test client's is English), else the school's default
		assertThat(certificate(w, f.s1(), "").get("language").asString()).isEqualTo(languages.contains("en") ? "en" : first);
		// art switched off since: its media is left out (families could no longer read it)
		call(HttpMethod.PATCH, certificates(f) + "/art/" + background, f.admin(), map("active", false), 200);
		call(HttpMethod.PATCH, certificates(f) + "/art/" + signature, f.admin(), map("active", false), 200);
		JsonNode after = certificate(w, f.s1(), "?language=" + first).get("template");
		assertThat(after.has("backgroundMediaId") && !after.get("backgroundMediaId").isNull()).isFalse();
		assertThat(after.get("emblemMediaId").asString()).isNotBlank();
		assertThat(after.get("signatures").get(0).has("artMediaId") && !after.get("signatures").get(0).get("artMediaId").isNull()).isFalse();
	}

	// --- the class sheet (C3.5) ---------------------------------------------------------------

	@Test
	void c35TheClassSheetIsForTheClassTeachersAndThePointsManagersAndNeverForFamilies() throws Exception {
		World w = world("Cert read sheet");
		Feed f = w.f();
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Cert read sheet other school"), "cert-read-sheet-other-admin");
		setFamilies(f, true);
		String url = sheetUrl(f, f.classId(), w.badge());
		for (Persona allowed : new Persona[] { f.admin(), f.lead(), f.co(), f.subject() }) {
			JsonNode sheet = call(HttpMethod.GET, url, allowed, null, 200);
			assertThat(sheet.get("certificates")).as(allowed.name()).hasSize(2);
			assertThat(sheet.get("truncated").asBoolean()).isFalse();
			assertThat(sheet.get("classId").asString()).isEqualTo(f.classId().toString());
		}
		for (Persona denied : new Persona[] { f.student1(), f.student2(), f.guardian1() }) {
			assertThat(statusOf(HttpMethod.GET, url, denied, null)).as(denied.name()).isIn(403, 404);
		}
		assertThat(statusOf(HttpMethod.GET, url, f.otherTeacher(), null)).isIn(403, 404);
		assertThat(statusOf(HttpMethod.GET, url, otherAdmin, null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, url, null, null)).isEqualTo(401);
		assertThat(statusOf(HttpMethod.GET, sheetUrl(f, UUID.randomUUID(), w.badge()), f.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, sheetUrl(f, f.otherClassId(), w.badge()).replace(f.schoolId().toString(), f.schoolId().toString()), f.lead(), null)).isIn(403, 404);
		assertThat(code(call(HttpMethod.GET, sheetUrl(f, f.classId(), UUID.randomUUID()), f.lead(), null, 404))).isEqualTo("points.badge_not_found");
		// ordered by name, only active students of the class who hold it (s3 and the other class's student do not), no revoked ones
		JsonNode sheet = call(HttpMethod.GET, url, f.lead(), null, 200);
		assertThat(sheet.get("certificates").get(0).get("studentName").asString()).isEqualTo(this.jdbc.queryForObject("select display_name from users where id = ?", String.class, f.s1()));
		assertThat(sheet.get("certificates").get(1).get("studentId").asString()).isEqualTo(f.s2().toString());
		award(f, f.s3(), w.badge());
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now(), left_reason = 'TRANSFERRED_CLASS' where class_id = ? and student_id = ?", f.classId(), f.s3());
		revoke(f, f.s2(), w.badge());
		JsonNode again = call(HttpMethod.GET, url, f.lead(), null, 200);
		assertThat(again.get("certificates")).hasSize(1);
		assertThat(again.get("certificates").get(0).get("studentId").asString()).isEqualTo(f.s1().toString());
		// a language the school does not offer; the feature off
		assertThat(code(call(HttpMethod.GET, url + "?language=zz", f.lead(), null, 400))).isEqualTo("certificate.language_unsupported");
		CertificatesSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(code(call(HttpMethod.GET, url, f.lead(), null, 403))).isEqualTo("certificate.feature_disabled");
	}

	@Test
	void c73TheSheetIsAuditedWithTheClassTheBadgeAndACountOnly() throws Exception {
		World w = world("Cert read sheet audit");
		Feed f = w.f();
		call(HttpMethod.GET, sheetUrl(f, f.classId(), w.badge()), f.lead(), null, 200);
		call(HttpMethod.GET, certificateUrl(f, f.s1(), w.badge()), f.lead(), null, 200); // reading one is not audited
		List<Map<String, Object>> rows = this.jdbc.queryForList("select action, target_type, target_id, actor_user_id, metadata::text as metadata from audit_logs where school_id = ? and action like 'certificate.%'",
				f.schoolId());
		assertThat(rows).hasSize(1);
		assertThat(rows.getFirst().get("action")).isEqualTo("certificate.sheet");
		assertThat(rows.getFirst().get("target_id")).isEqualTo(f.classId());
		assertThat(rows.getFirst().get("actor_user_id")).isEqualTo(f.lead().userId());
		assertThat(rows.getFirst().get("metadata").toString()).contains("\"count\": 2").contains(w.badge().toString());
		assertThat(rows.getFirst().get("metadata").toString()).doesNotContain("Abel", "Bethlehem", "Star of the term");
	}

	@Test
	void c35TheClassSheetStopsAtTwoHundredAndSaysWhenThereAreMore() throws Exception {
		World w = world("Cert read sheet cap");
		Feed f = w.f();
		// s1 and s2 hold the badge already; 198 more make exactly 200 holders, one more makes 201
		for (int i = 0; i < 199; i++) {
			if (i == 198) {
				JsonNode full = call(HttpMethod.GET, sheetUrl(f, f.classId(), w.badge()), f.lead(), null, 200);
				assertThat(full.get("certificates")).hasSize(200);
				assertThat(full.get("truncated").asBoolean()).isFalse();
			}
			UUID student = this.personas.newStudent(f.schoolId(), "Cap holder " + i);
			this.personas.addStudentToClass(f.schoolId(), f.classId(), student);
			this.jdbc.update("insert into student_badges (badge_id, student_id, school_id) values (?, ?, ?)", w.badge(), student, f.schoolId());
		}
		JsonNode sheet = call(HttpMethod.GET, sheetUrl(f, f.classId(), w.badge()), f.lead(), null, 200);
		assertThat(sheet.get("certificates")).hasSize(200);
		assertThat(sheet.get("truncated").asBoolean()).isTrue();
	}

	// --- the flags the clients use ------------------------------------------------------------

	@Test
	void theFlagsOfTheStudentAndClassPointsViewsFollowTheFeatureBadgesAndWhoMayPrint() throws Exception {
		World w = world("Cert read flags");
		Feed f = w.f();
		String student = f.api() + "/students/" + f.s1() + "/points";
		String clazz = f.classApi() + "/points";
		// staff and teachers: yes; families: only after the opt-in
		assertThat(call(HttpMethod.GET, student, f.admin(), null, 200).get("certificatesAvailable").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, student, f.lead(), null, 200).get("certificatesAvailable").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, student, f.student1(), null, 200).get("certificatesAvailable").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, student, f.guardian1(), null, 200).get("certificatesAvailable").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, clazz, f.lead(), null, 200).get("canPrintCertificates").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, clazz, f.admin(), null, 200).get("canPrintCertificates").asBoolean()).isTrue();
		setFamilies(f, true);
		assertThat(call(HttpMethod.GET, student, f.student1(), null, 200).get("certificatesAvailable").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, student, f.guardian1(), null, 200).get("certificatesAvailable").asBoolean()).isTrue();
		// badges off, then the feature off: nobody
		setting(f.schoolId(), "engagement.badges.enabled", false);
		assertThat(call(HttpMethod.GET, student, f.admin(), null, 200).get("certificatesAvailable").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, clazz, f.lead(), null, 200).get("canPrintCertificates").asBoolean()).isFalse();
		setting(f.schoolId(), "engagement.badges.enabled", true);
		CertificatesSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(call(HttpMethod.GET, student, f.admin(), null, 200).get("certificatesAvailable").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, student, f.student1(), null, 200).get("certificatesAvailable").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, clazz, f.lead(), null, 200).get("canPrintCertificates").asBoolean()).isFalse();
		// a school that never switched it on
		Feed never = feed("Cert read flags never");
		assertThat(call(HttpMethod.GET, never.classApi() + "/points", never.lead(), null, 200).get("canPrintCertificates").asBoolean()).isFalse();
	}

}
