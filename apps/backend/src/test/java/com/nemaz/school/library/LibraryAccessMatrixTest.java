package com.nemaz.school.library;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The access-rule matrix (R-06): whoever a rule reaches reads the resource, nobody else does, and the three questions "may I open
 * it", "is it in my list" and "is it in a collection I open" and the curriculum policy ("may I read its objectives") always get the
 * same answer, because they share one SQL predicate. Every scenario computes the readers four ways and compares them.
 */
@IntegrationTest
class LibraryAccessMatrixTest extends LibraryTestSupport {

	/** The ids of the people who can read the resource, asked four ways that must agree. */
	private Set<UUID> readers(Lib l, UUID resource, String listQuery) throws Exception {
		JsonNode collection = call(HttpMethod.POST, l.base() + "/collections", l.admin(),
				body("title", "All", "visibility", "SCHOOL"), 201);
		UUID collectionId = id(collection);
		call(HttpMethod.PUT, l.base() + "/collections/" + collectionId + "/items", l.admin(), Map.of("resourceIds", List.of(resource)), 200);
		Set<UUID> readers = new LinkedHashSet<>();
		for (Persona who : l.everyone()) {
			// somebody who is no member of the school (a stranger, another school, a revoked or restricted guardian) is 404 on the school's library
			boolean member = statusOf(HttpMethod.GET, l.base() + "/capabilities", who, null) == 200;
			boolean single = statusOf(HttpMethod.GET, l.base() + "/resources/" + resource, who, null) == 200;
			boolean inList = member && statusOf(HttpMethod.GET, l.base() + "/resources?limit=5", who, null) == 200
					&& browse(l, who, listQuery).contains(resource);
			boolean inCollection = member && get(l.base() + "/collections/" + collectionId, who).get("resources").toString().contains(resource.toString());
			boolean objectives = statusOf(HttpMethod.GET, l.base() + "/resources/" + resource + "/objectives", who, null) == 200;
			assertThat(single).as(who.name() + ": single read equals list").isEqualTo(inList);
			assertThat(single).as(who.name() + ": single read equals collection").isEqualTo(member && inCollection);
			assertThat(single).as(who.name() + ": single read equals curriculum policy").isEqualTo(objectives);
			if (single) {
				readers.add(who.userId());
			}
		}
		return readers;
	}

	private static Set<UUID> ids(Persona... people) {
		Set<UUID> ids = new LinkedHashSet<>();
		for (Persona p : people) {
			ids.add(p.userId());
		}
		return ids;
	}

	@Test
	void aGradeRuleReachesTheGradesStudentsTeachersAndGuardiansAndNobodyElse() throws Exception {
		Lib l = lib("lib-grade");
		UUID r = shared(l, l.teacher5(), "Grade five notes", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		// the grade's teachers and students, the guardian of a child of that grade; not grade 6, staff without a class, a student
		// without a class, a former member, restricted, revoked and pending guardians, strangers and another school
		assertThat(readers(l, r, "")).isEqualTo(ids(l.admin(), l.teacher5(), l.s5A(), l.s5B(), l.g5A()));
	}

	@Test
	void aClassRuleAndItsAudienceRoles() throws Exception {
		Lib l = lib("lib-class");
		UUID studentsOnly = shared(l, l.teacher5(), "For pupils", rule("CLASS", "classId", l.class5A(), "audienceRoles", List.of("STUDENT")));
		assertThat(readers(l, studentsOnly, "")).isEqualTo(ids(l.admin(), l.teacher5(), l.s5A()));
		UUID adultsOnly = shared(l, l.teacher5(), "For adults",
				rule("CLASS", "classId", l.class5A(), "audienceRoles", List.of("GUARDIAN", "TEACHER")));
		assertThat(readers(l, adultsOnly, "")).isEqualTo(ids(l.admin(), l.teacher5(), l.g5A()));
	}

	@Test
	void aSchoolRuleReachesTheRolesOfThatSchool() throws Exception {
		Lib l = lib("lib-school");
		UUID staffAndStudents = shared(l, l.admin(), "School notes", rule("SCHOOL", "audienceRoles", List.of("STUDENT", "TEACHER")));
		assertThat(readers(l, staffAndStudents, "")).isEqualTo(ids(l.admin(), l.teacher5(), l.teacher6(), l.staffOnly(), l.s5A(), l.s5B(),
				l.s6A(), l.sNone(), l.sFormer()));
		UUID everybody = shared(l, l.admin(), "For the whole school", rule("SCHOOL"));
		assertThat(readers(l, everybody, "")).isEqualTo(ids(l.admin(), l.teacher5(), l.teacher6(), l.staffOnly(), l.s5A(), l.s5B(), l.s6A(),
				l.sNone(), l.sFormer(), l.g5A()));
	}

	@Test
	void aUserRuleReachesThatPersonOnly() throws Exception {
		Lib l = lib("lib-user");
		UUID r = shared(l, l.admin(), "For one pupil", rule("USER", "userId", l.s6A().userId()));
		assertThat(readers(l, r, "")).isEqualTo(ids(l.admin(), l.s6A()));
	}

	@Test
	void withoutRulesOnlyTheOwnerAndManagersRead_andADraftIsNotShownToAnAudience() throws Exception {
		Lib l = lib("lib-private");
		UUID noRules = create(l, l.teacher5(), link("No rules"));
		publish(l, l.teacher5(), noRules);
		assertThat(readers(l, noRules, "")).isEqualTo(ids(l.admin(), l.teacher5()));
		UUID draft = create(l, l.teacher5(), link("Draft"));
		rules(l, l.teacher5(), draft, rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		assertThat(readers(l, draft, "status=DRAFT")).isEqualTo(ids(l.admin(), l.teacher5()));
		// archiving or unpublishing takes it back from the audience at once
		UUID live = shared(l, l.teacher5(), "Live", rule("CLASS", "classId", l.class5A()));
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + live, l.s5A(), null)).isEqualTo(200);
		call(HttpMethod.POST, l.base() + "/resources/" + live + "/unpublish", l.teacher5(), null, 200);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + live, l.s5A(), null)).isEqualTo(404);
		publish(l, l.teacher5(), live);
		call(HttpMethod.POST, l.base() + "/resources/" + live + "/archive", l.teacher5(), null, 200);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + live, l.s5A(), null)).isEqualTo(404);
	}

	@Test
	void accessIsLive_aRemovedStudentARevokedGuardianAndAMovedTeacherLoseItAtOnce() throws Exception {
		Lib l = lib("lib-live");
		UUID r = shared(l, l.teacher5(), "Class notes", rule("CLASS", "classId", l.class5A()));
		assertThat(readers(l, r, "")).isEqualTo(ids(l.admin(), l.teacher5(), l.s5A(), l.g5A()));
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now() where class_id = ? and student_id = ?", l.class5A(), l.s5A().userId());
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.s5A(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.g5A(), null)).isEqualTo(404);
		this.jdbc.update("update class_students set status = 'ACTIVE', left_at = null where class_id = ? and student_id = ?", l.class5A(), l.s5A().userId());
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.g5A(), null)).isEqualTo(200);
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where guardian_id = ?", l.g5A().userId());
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.g5A(), null)).isEqualTo(404);
		this.jdbc.update("update class_teachers set status = 'FORMER', left_at = now() where class_id = ? and teacher_id = ?", l.class5A(), l.teacher5().userId());
		// the creator still reads it, but is no longer a teacher of the class: the audience rule does not matter to them
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.teacher5(), null)).isEqualTo(200);
	}

	@Test
	void aPublicRuleReachesPeopleOfAnySchoolThroughThePublicEndpoints() throws Exception {
		Lib l = lib("lib-public");
		UUID r = shared(l, l.admin(), "Open textbook", rule("PUBLIC"));
		// the owning school's members read it in the school's own list, other schools' people through the public endpoints
		assertThat(browse(l, l.s5A(), "")).contains(r);
		for (Persona who : List.of(l.otherStudent(), l.otherTeacher(), l.s6A(), l.g5A())) {
			JsonNode page = get("/api/v1/library/public/resources?limit=100", who);
			assertThat(page.get("items").toString()).as(who.name()).contains(r.toString());
			assertThat(statusOf(HttpMethod.GET, "/api/v1/library/public/resources/" + r, who, null)).as(who.name()).isEqualTo(200);
		}
		// somebody who holds no role anywhere, and a guardian whose link is restricted, read nothing
		for (Persona who : List.of(l.stranger(), l.gRestricted(), l.gRevoked(), l.gPending())) {
			assertThat(get("/api/v1/library/public/resources?limit=100", who).get("items").toString()).as(who.name()).doesNotContain(r.toString());
			assertThat(statusOf(HttpMethod.GET, "/api/v1/library/public/resources/" + r, who, null)).as(who.name()).isEqualTo(404);
		}
		// a resource that is not public does not appear there
		UUID schoolOnly = shared(l, l.admin(), "School only", rule("SCHOOL"));
		assertThat(get("/api/v1/library/public/resources?limit=100", l.otherStudent()).get("items").toString()).doesNotContain(schoolOnly.toString());
		assertThat(statusOf(HttpMethod.GET, "/api/v1/library/public/resources/" + schoolOnly, l.s5A(), null)).isEqualTo(404);
		// a school that turns its library off disappears from the public list
		setFeature(l.schoolId(), false);
		assertThat(get("/api/v1/library/public/resources?limit=100", l.otherStudent()).get("items").toString()).doesNotContain(r.toString());
		assertThat(statusOf(HttpMethod.GET, "/api/v1/library/public/resources/" + r, l.otherStudent(), null)).isEqualTo(404);
	}

	@Test
	void anotherSchoolsResourcesAreNeverVisible_notEvenByIdThroughItsOwnLibrary() throws Exception {
		Lib l = lib("lib-tenant");
		Lib m = lib("lib-tenant-b");
		UUID r = shared(l, l.admin(), "Ours", rule("SCHOOL"));
		for (Persona who : List.of(m.admin(), m.teacher5(), m.s5A(), l.otherAdmin(), l.otherStudent())) {
			assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, who, null)).as(who.name() + " via our school").isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, m.base() + "/resources/" + r, who, null)).as(who.name() + " via their school").isIn(404);
			assertThat(statusOf(HttpMethod.GET, "/api/v1/library/public/resources/" + r, who, null)).isEqualTo(404);
		}
		// the other school's list holds nothing of ours
		assertThat(browse(m, m.admin(), "")).doesNotContain(r);
	}

	@Test
	void theLibraryFlagIsOffByDefaultAndNothingShowsWhileItIs() throws Exception {
		UUID school = this.personas.newSchool("lib-off");
		Persona admin = this.personas.schoolAdmin(school, "lib-off-admin");
		String base = "/api/v1/schools/" + school + "/library";
		assertThat(failure(HttpMethod.GET, base + "/capabilities", admin, null, 403)).isEqualTo("library.feature_disabled");
		assertThat(failure(HttpMethod.GET, base + "/resources", admin, null, 403)).isEqualTo("library.feature_disabled");
		assertThat(failure(HttpMethod.POST, base + "/resources", admin, link("Nope"), 403)).isEqualTo("library.feature_disabled");
		assertThat(failure(HttpMethod.POST, base + "/categories", admin, body("name", Map.of("en", "x")), 403)).isEqualTo("library.feature_disabled");
		// a stranger does not learn whether the school has it
		Persona stranger = this.personas.newUser("lib-off-stranger");
		assertThat(statusOf(HttpMethod.GET, base + "/capabilities", stranger, null)).isEqualTo(404);
		// switching it on opens it; switching it off hides what was shared
		Lib l = lib("lib-flag");
		UUID r = shared(l, l.admin(), "Shared", rule("SCHOOL"));
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.s5A(), null)).isEqualTo(200);
		setFeature(l.schoolId(), false);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.s5A(), null)).isEqualTo(403);
	}

}
