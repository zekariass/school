package com.nemaz.school.library;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Creating, validating, publishing, changing and deleting resources, the rights attestation and the licence rules, categories,
 * collections, search and browse, and who may address what.
 */
@IntegrationTest
class LibraryResourceTest extends LibraryTestSupport {

	@Test
	void staffAndManagersContributeStudentsAndGuardiansDoNot() throws Exception {
		Lib l = lib("res-who");
		for (Persona who : List.of(l.teacher5(), l.staffOnly(), l.admin())) {
			call(HttpMethod.POST, l.base() + "/resources", who, link("By " + who.name()), 201);
		}
		for (Persona who : List.of(l.s5A(), l.g5A())) {
			assertThat(failure(HttpMethod.POST, l.base() + "/resources", who, link("Nope"), 403)).as(who.name()).isEqualTo("library.contribute_denied");
		}
		for (Persona who : List.of(l.stranger(), l.otherAdmin(), l.otherTeacher(), l.gRevoked())) {
			assertThat(statusOf(HttpMethod.POST, l.base() + "/resources", who, link("Nope"))).as(who.name()).isEqualTo(404);
		}
		JsonNode caps = get(l.base() + "/capabilities", l.teacher5());
		assertThat(caps.get("canContribute").asBoolean()).isTrue();
		assertThat(caps.get("canManage").asBoolean()).isFalse();
		assertThat(get(l.base() + "/capabilities", l.admin()).get("canManage").asBoolean()).isTrue();
		assertThat(get(l.base() + "/capabilities", l.s5A()).get("canContribute").asBoolean()).isFalse();
	}

	@Test
	void aNewResourceIsADraftOwnedByItsCreator() throws Exception {
		Lib l = lib("res-create");
		JsonNode created = call(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
				link("Fractions", "description", "  Worked examples‮  ", "gradeLevelId", l.grade5(), "subjectId", l.maths()), 201);
		assertThat(created.get("status").asString()).isEqualTo("DRAFT");
		assertThat(created.get("ownerType").asString()).isEqualTo("TEACHER");
		assertThat(created.get("mine").asBoolean()).isTrue();
		assertThat(created.get("description").asString()).isEqualTo("Worked examples");
		assertThat(created.get("rightsConfirmed").asBoolean()).isTrue();
		assertThat(created.get("capabilities").get("canEdit").asBoolean()).isTrue();
		assertThat(created.get("capabilities").get("canPublish").asBoolean()).isTrue();
		// a manager's resource is the school's
		assertThat(call(HttpMethod.POST, l.base() + "/resources", l.admin(), link("Schemes of work"), 201).get("ownerType").asString()).isEqualTo("SCHOOL");
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("x", "ownerType", "SCHOOL"), 403)).isEqualTo("library.owner_type_denied");
		// another teacher cannot even see the draft, and a reader of a published resource cannot change it
		UUID id = id(created);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + id, l.staffOnly(), null)).isEqualTo(404);
		rules(l, l.teacher5(), id, rule("CLASS", "classId", l.class5A()));
		publish(l, l.teacher5(), id);
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + id, l.s5A(), Map.of("title", "Mine now"), 403)).isEqualTo("library.edit_denied");
		assertThat(failure(HttpMethod.DELETE, l.base() + "/resources/" + id, l.s5A(), null, 403)).isEqualTo("library.edit_denied");
		assertThat(get(l.base() + "/resources/" + id, l.s5A()).get("capabilities").get("canEdit").asBoolean()).isFalse();
	}

	@Test
	void linksAreHttpOrHttpsAndNothingElse() throws Exception {
		Lib l = lib("res-links");
		for (String bad : List.of("javascript:alert(1)", "data:text/html,hi", "file:///etc/passwd", "ftp://example.org/a", "//example.org/a",
				"https://user:pw@example.org/a", "https://example.org/a b", "https:///nohost", "example.org", "https://")) {
			assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("Bad", "externalUrl", bad), 422)).as(bad).isEqualTo("library.url_invalid");
		}
		call(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("Good", "externalUrl", "http://example.org/a?b=c#d"), 201);
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("Long", "externalUrl", "https://example.org/" + "a".repeat(2100)), 422))
			.isEqualTo("library.url_invalid");
	}

	@Test
	void thereIsNoHostedVideo() throws Exception {
		Lib l = lib("res-video");
		UUID pdf = uploadPdf(l.teacher5(), l.schoolId());
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
				body("title", "A film", "resourceType", "VIDEO", "mediaId", pdf), 422)).isEqualTo("library.link_only_type");
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
				body("title", "A link", "resourceType", "LINK", "mediaId", pdf), 422)).isEqualTo("library.link_only_type");
		// video files are refused at upload, whatever the context
		assertThat(requestUpload(l.teacher5(), "LIBRARY", "film.mp4", "video/mp4", 100, school(l.schoolId())).andReturn().getResponse().getStatus()).isEqualTo(400);
		// a video is shared as a link
		call(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("A film", "resourceType", "VIDEO", "externalUrl", "https://video.example.org/watch?v=1"), 201);
		// file and link together are refused
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
				body("title", "Both", "resourceType", "PDF", "mediaId", pdf, "externalUrl", "https://example.org/x"), 422)).isEqualTo("library.content_conflict");
	}

	@Test
	void publishingNeedsAKnownLicenceTheRightsAttestationAndContent() throws Exception {
		Lib l = lib("res-publish");
		UUID noContent = create(l, l.teacher5(), body("title", "Empty", "resourceType", "NOTES", "licenseType", "OWNED", "rightsConfirmed", true));
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + noContent + "/publish", l.teacher5(), null, 422)).isEqualTo("library.content_required");
		UUID unknown = create(l, l.teacher5(), body("title", "Who made it", "resourceType", "LINK", "externalUrl", "https://example.org/x", "rightsConfirmed", true));
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + unknown + "/publish", l.teacher5(), null, 422)).isEqualTo("library.license_required");
		UUID noRights = create(l, l.teacher5(), body("title", "Not sure", "resourceType", "LINK", "externalUrl", "https://example.org/x", "licenseType", "CC_BY"));
		assertThat(get(l.base() + "/resources/" + noRights, l.teacher5()).get("rightsConfirmed").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + noRights + "/publish", l.teacher5(), null, 422)).isEqualTo("library.rights_required");
		// the attestation can come with the publish call, and records who and when
		JsonNode published = call(HttpMethod.POST, l.base() + "/resources/" + noRights + "/publish", l.teacher5(), Map.of("rightsConfirmed", true), 200);
		assertThat(published.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(this.jdbc.queryForObject("select rights_confirmed_by from library_resources where id = ?", UUID.class, noRights)).isEqualTo(l.teacher5().userId());
		assertThat(this.jdbc.queryForObject("select rights_confirmed_at is not null from library_resources where id = ?", Boolean.class, noRights)).isTrue();
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + noRights + "/publish", l.teacher5(), null, 409)).isEqualTo("library.status_conflict");
	}

	@Test
	void changingTheLinkOrTheLicenceOfAPublishedResourceNeedsTheAttestationAgain() throws Exception {
		Lib l = lib("res-reattest");
		UUID r = shared(l, l.teacher5(), "Stable", rule("CLASS", "classId", l.class5A()));
		call(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("title", "Renamed", "description", "More"), 200);
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("externalUrl", "https://example.org/new"), 422)).isEqualTo("library.rights_required");
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("licenseType", "CC_BY"), 422)).isEqualTo("library.rights_required");
		JsonNode changed = call(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("externalUrl", "https://example.org/new", "rightsConfirmed", true), 200);
		assertThat(changed.get("externalUrl").asString()).isEqualTo("https://example.org/new");
		assertThat(changed.get("status").asString()).isEqualTo("PUBLISHED");
		// a published resource cannot lose its licence
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("licenseType", "UNKNOWN", "rightsConfirmed", true), 422)).isEqualTo("library.license_required");
		// a stale version is refused
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("title", "Late", "expectedVersion", 0), 409)).isEqualTo("library.version_conflict");
		// fields can be cleared
		call(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("gradeLevelId", l.grade5()), 200);
		JsonNode cleared = call(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("clear", List.of("gradeLevelId", "description")), 200);
		assertThat(cleared.hasNonNull("gradeLevelId")).isFalse();
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("clear", List.of("title")), 422)).isEqualTo("library.clear_invalid");
	}

	@Test
	void onlyAnOpenLicenceCanBeDownloadableOrPublic() throws Exception {
		Lib l = lib("res-licence");
		UUID pdf = uploadPdf(l.teacher5(), l.schoolId());
		for (String closed : List.of("LICENSED", "UNKNOWN")) {
			assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
					body("title", "Closed " + closed, "resourceType", "PDF", "mediaId", pdf, "licenseType", closed, "downloadable", true), 422))
				.as(closed).isEqualTo("library.download_not_allowed");
		}
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("A link", "downloadable", true), 422)).isEqualTo("library.download_needs_file");
		JsonNode open = call(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
				body("title", "Open", "resourceType", "PDF", "mediaId", pdf, "licenseType", "CC_BY_SA", "downloadable", true, "rightsConfirmed", true), 201);
		assertThat(open.get("downloadable").asBoolean()).isTrue();
		// public needs an open licence, and only managers can make anything public or school-wide
		UUID licensed = create(l, l.admin(), link("Licensed", "licenseType", "LICENSED"));
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + licensed + "/access", l.admin(), Map.of("rules", List.of(rule("PUBLIC"))), 422)).isEqualTo("library.public_needs_open_license");
		UUID mine = create(l, l.teacher5(), link("Mine"));
		for (Map<String, Object> wide : List.of(rule("PUBLIC"), rule("SCHOOL"), rule("USER", "userId", l.s5A().userId()))) {
			assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + mine + "/access", l.teacher5(), Map.of("rules", List.of(wide)), 403)).isEqualTo("library.audience_denied");
		}
		// a public resource cannot lose its open licence
		UUID pub = shared(l, l.admin(), "Open to all", rule("PUBLIC"));
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + pub, l.admin(), Map.of("licenseType", "LICENSED", "rightsConfirmed", true), 422)).isEqualTo("library.public_needs_open_license");
	}

	@Test
	void teachersShareOnlyWithTheirOwnClassesAndGrades() throws Exception {
		Lib l = lib("res-audience");
		UUID r = create(l, l.teacher5(), link("Sharing"));
		rules(l, l.teacher5(), r, rule("CLASS", "classId", l.class5A()), rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		// not a class they do not teach, not another grade, not another school's class
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.teacher5(), Map.of("rules", List.of(rule("CLASS", "classId", l.class6A()))), 403)).isEqualTo("library.audience_denied");
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.teacher5(), Map.of("rules", List.of(rule("GRADE_LEVEL", "gradeLevelId", l.grade6()))), 403)).isEqualTo("library.audience_denied");
		UUID otherGrade = grade(l.otherSchool(), "Foreign", 1);
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("GRADE_LEVEL", "gradeLevelId", otherGrade))), 422)).isEqualTo("library.rule_invalid");
		UUID otherClass = this.personas.newClass(l.otherSchool(), "Foreign class");
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("CLASS", "classId", otherClass))), 422)).isEqualTo("library.rule_invalid");
		// a manager addresses any class and the whole school
		call(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("CLASS", "classId", l.class6A()), rule("SCHOOL"))), 200);
		// ... after which the teacher cannot change what the manager decided
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.teacher5(), Map.of("rules", List.of(rule("CLASS", "classId", l.class5A()))), 403)).isEqualTo("library.access_managed");
		// bad rules
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("CLASS", "classId", l.class5A(), "audienceRoles", List.of("PRINCIPAL")))), 422)).isEqualTo("library.audience_role_invalid");
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("CLASS"))), 422)).isEqualTo("library.rule_invalid");
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("USER", "userId", l.stranger().userId()))), 422)).isEqualTo("library.rule_invalid");
		assertThat(failure(HttpMethod.PUT, l.base() + "/resources/" + r + "/access", l.admin(), Map.of("rules", List.of(rule("MAGIC"))), 422)).isEqualTo("library.rule_invalid");
		// who sees the rules
		assertThat(get(l.base() + "/resources/" + r + "/access", l.admin()).size()).isEqualTo(2);
		assertThat(failure(HttpMethod.GET, l.base() + "/resources/" + r + "/access", l.s5A(), null, 404)).isEqualTo("library.resource_not_found");
	}

	@Test
	void browseAndSearchByGradeSubjectCategoryTypeAndTitle() throws Exception {
		Lib l = lib("res-browse");
		JsonNode category = call(HttpMethod.POST, l.base() + "/categories", l.admin(), body("name", Map.of("en", "Revision", "am", "ክለሳ")), 201);
		UUID cat = id(category);
		UUID algebra = shared(l, l.admin(), "Algebra revision", rule("SCHOOL"));
		call(HttpMethod.PATCH, l.base() + "/resources/" + algebra, l.admin(), Map.of("gradeLevelId", l.grade5(), "subjectId", l.maths(), "categoryId", cat, "resourceType", "REVISION"), 200);
		UUID geometry = shared(l, l.admin(), "Geometry notes", rule("SCHOOL"));
		call(HttpMethod.PATCH, l.base() + "/resources/" + geometry, l.admin(), Map.of("gradeLevelId", l.grade6(), "resourceType", "NOTES"), 200);
		UUID poems = shared(l, l.admin(), "100%_Poems", rule("SCHOOL"));
		assertThat(browse(l, l.s5A(), "")).containsExactlyInAnyOrder(algebra, geometry, poems);
		assertThat(browse(l, l.s5A(), "gradeLevelId=" + l.grade5())).containsExactly(algebra);
		assertThat(browse(l, l.s5A(), "subjectId=" + l.maths())).containsExactly(algebra);
		assertThat(browse(l, l.s5A(), "categoryId=" + cat)).containsExactly(algebra);
		assertThat(browse(l, l.s5A(), "resourceType=NOTES")).containsExactly(geometry);
		assertThat(browse(l, l.s5A(), "q=algebra")).containsExactly(algebra);
		assertThat(browse(l, l.s5A(), "q=NOTES")).containsExactly(geometry);
		assertThat(browse(l, l.s5A(), "q=revison")).as("a typo still finds it (trigram similarity)").contains(algebra);
		assertThat(browse(l, l.s5A(), "q=%25")).as("wildcards are literal").isEmpty();
		assertThat(browse(l, l.s5A(), "q=100%25_")).containsExactly(poems);
		assertThat(failure(HttpMethod.GET, l.base() + "/resources?q=a", l.s5A(), null, 422)).isEqualTo("library.search_invalid");
		assertThat(failure(HttpMethod.GET, l.base() + "/resources?status=NOPE", l.s5A(), null, 400)).isEqualTo("library.status_invalid");
		// keyset paging: newest first, no repeats
		JsonNode first = get(l.base() + "/resources?limit=2", l.s5A());
		assertThat(first.get("items").size()).isEqualTo(2);
		assertThat(first.hasNonNull("nextCursor")).isTrue();
		JsonNode second = get(l.base() + "/resources?limit=2&cursor=" + first.get("nextCursor").asString(), l.s5A());
		assertThat(second.get("items").size()).isEqualTo(1);
		assertThat(second.hasNonNull("nextCursor")).isFalse();
		assertThat(id(first.get("items").get(0))).isEqualTo(poems);
		assertThat(failure(HttpMethod.GET, l.base() + "/resources?cursor=garbage", l.s5A(), null, 400)).isEqualTo("invalid_cursor");
		// my resources, with drafts
		UUID draft = create(l, l.teacher5(), link("My draft"));
		assertThat(browse(l, l.teacher5(), "mine=true&status=DRAFT")).containsExactly(draft);
		assertThat(browse(l, l.staffOnly(), "mine=true&status=DRAFT")).isEmpty();
	}

	@Test
	void categoriesAreTheManagersAndFormATreeWithoutCycles() throws Exception {
		Lib l = lib("res-categories");
		assertThat(statusOf(HttpMethod.POST, l.base() + "/categories", l.teacher5(), body("name", Map.of("en", "x")))).isEqualTo(403);
		UUID maths = id(call(HttpMethod.POST, l.base() + "/categories", l.admin(), body("name", Map.of("en", "Maths")), 201));
		UUID algebra = id(call(HttpMethod.POST, l.base() + "/categories", l.admin(), body("name", Map.of("en", "Algebra"), "parentId", maths), 201));
		assertThat(failure(HttpMethod.PATCH, l.base() + "/categories/" + maths, l.admin(), body("parentId", algebra), 422)).isEqualTo("library.category_parent_invalid");
		assertThat(failure(HttpMethod.PATCH, l.base() + "/categories/" + maths, l.admin(), body("parentId", maths), 422)).isEqualTo("library.category_parent_invalid");
		assertThat(failure(HttpMethod.POST, l.base() + "/categories", l.admin(), body("name", Map.of()), 422)).isEqualTo("library.category_name_invalid");
		assertThat(failure(HttpMethod.POST, l.base() + "/categories", l.admin(), body("name", Map.of("english!", "x")), 422)).isEqualTo("library.category_name_invalid");
		assertThat(get(l.base() + "/categories", l.s5A()).size()).isEqualTo(2);
		assertThat(failure(HttpMethod.DELETE, l.base() + "/categories/" + maths, l.admin(), null, 409)).isEqualTo("library.category_in_use");
		// another school's category is not usable
		UUID foreign = id(call(HttpMethod.POST, "/api/v1/schools/" + l.otherSchool() + "/library/categories", l.otherAdmin(), body("name", Map.of("en", "Foreign")), 201));
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("x", "categoryId", foreign), 422)).isEqualTo("library.category_invalid");
		UUID inUse = create(l, l.teacher5(), link("Uses algebra", "categoryId", algebra));
		assertThat(failure(HttpMethod.DELETE, l.base() + "/categories/" + algebra, l.admin(), null, 409)).isEqualTo("library.category_in_use");
		call(HttpMethod.DELETE, l.base() + "/resources/" + inUse, l.teacher5(), null, 204);
		call(HttpMethod.DELETE, l.base() + "/categories/" + algebra, l.admin(), null, 204);
		call(HttpMethod.DELETE, l.base() + "/categories/" + maths, l.admin(), null, 204);
	}

	@Test
	void collectionsNeverWidenAccess() throws Exception {
		Lib l = lib("res-collections");
		UUID forFive = shared(l, l.teacher5(), "Grade five", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		UUID forSix = shared(l, l.teacher6(), "Grade six", rule("GRADE_LEVEL", "gradeLevelId", l.grade6()));
		UUID draft = create(l, l.admin(), link("Hidden draft"));
		UUID collection = id(call(HttpMethod.POST, l.base() + "/collections", l.admin(), body("title", "Term one", "visibility", "SCHOOL"), 201));
		JsonNode detail = call(HttpMethod.PUT, l.base() + "/collections/" + collection + "/items", l.admin(),
				Map.of("resourceIds", List.of(forSix, forFive, draft)), 200);
		assertThat(detail.get("resources").size()).isEqualTo(3);
		assertThat(id(detail.get("resources").get(0))).isEqualTo(forSix);
		// each reader sees only what they may read, in the owner's order
		JsonNode seenBy5 = get(l.base() + "/collections/" + collection, l.s5A());
		assertThat(seenBy5.get("resources").size()).isEqualTo(1);
		assertThat(id(seenBy5.get("resources").get(0))).isEqualTo(forFive);
		assertThat(seenBy5.get("collection").get("resourceCount").asInt()).isEqualTo(1);
		assertThat(get(l.base() + "/collections/" + collection, l.s6A()).get("resources").size()).isEqualTo(1);
		assertThat(get(l.base() + "/collections", l.s5A()).get("items").get(0).get("resourceCount").asInt()).isEqualTo(1);
		// a private collection is the owner's alone
		UUID mine = id(call(HttpMethod.POST, l.base() + "/collections", l.teacher5(), body("title", "Mine"), 201));
		assertThat(failure(HttpMethod.GET, l.base() + "/collections/" + mine, l.admin(), null, 404)).isEqualTo("library.collection_not_found");
		assertThat(browseCollections(l, l.admin())).doesNotContain(mine);
		// an editor adds only what they can read
		assertThat(failure(HttpMethod.PUT, l.base() + "/collections/" + mine + "/items", l.teacher5(), Map.of("resourceIds", List.of(forSix)), 422)).isEqualTo("library.item_invalid");
		call(HttpMethod.PUT, l.base() + "/collections/" + mine + "/items", l.teacher5(), Map.of("resourceIds", List.of(forFive)), 200);
		// a reader cannot edit, a student cannot create
		assertThat(failure(HttpMethod.PUT, l.base() + "/collections/" + collection + "/items", l.teacher5(), Map.of("resourceIds", List.of()), 403)).isEqualTo("library.edit_denied");
		assertThat(failure(HttpMethod.POST, l.base() + "/collections", l.s5A(), body("title", "No"), 403)).isEqualTo("library.contribute_denied");
		// when a resource is taken down, it leaves every collection for everybody else
		call(HttpMethod.POST, l.base() + "/resources/" + forFive + "/takedown", l.admin(), Map.of("reason", "Wrong edition"), 200);
		assertThat(get(l.base() + "/collections/" + collection, l.s5A()).get("resources").size()).isZero();
		// deleting a collection leaves the resources
		call(HttpMethod.DELETE, l.base() + "/collections/" + collection, l.admin(), null, 204);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/collections/" + collection, l.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + forSix, l.s6A(), null)).isEqualTo(200);
	}

	private List<UUID> browseCollections(Lib l, Persona who) throws Exception {
		List<UUID> ids = new java.util.ArrayList<>();
		get(l.base() + "/collections?limit=100", who).get("items").forEach((n) -> ids.add(id(n)));
		return ids;
	}

	@Test
	void deletingARemovesItEverywhere() throws Exception {
		Lib l = lib("res-delete");
		UUID r = shared(l, l.teacher5(), "Doomed", rule("CLASS", "classId", l.class5A()));
		call(HttpMethod.DELETE, l.base() + "/resources/" + r, l.teacher5(), null, 204);
		for (Persona who : List.of(l.teacher5(), l.admin(), l.s5A())) {
			assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, who, null)).as(who.name()).isEqualTo(404);
		}
		assertThat(browse(l, l.admin(), "status=ARCHIVED")).doesNotContain(r);
		assertThat(statusOf(HttpMethod.DELETE, l.base() + "/resources/" + r, l.teacher5(), null)).isEqualTo(404);
	}

	@Test
	void aTeacherWhoLeftTheSchoolCannotEditTheirOldResources() throws Exception {
		Lib l = lib("res-former");
		UUID r = shared(l, l.teacher5(), "Old notes", rule("CLASS", "classId", l.class5A()));
		this.jdbc.update("update school_staff set status = 'FORMER' where user_id = ? and school_id = ?", l.teacher5().userId(), l.schoolId());
		// no longer a member of the school: the school is simply not found
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("title", "Still me"), 404)).isEqualTo("school.not_found");
		// the audience still reads it; a manager can still manage it
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + r, l.s5A(), null)).isEqualTo(200);
		call(HttpMethod.PATCH, l.base() + "/resources/" + r, l.admin(), Map.of("title", "Managed"), 200);
	}

	@Test
	void createsReplayWithAnIdempotencyKey() throws Exception {
		Lib l = lib("res-idem");
		String url = l.base() + "/resources";
		String key = UUID.randomUUID().toString();
		UUID first = UUID.fromString(this.json.readTree(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url).with(l.teacher5().bearer())
			.header("Idempotency-Key", key).contentType("application/json").content(this.json.writeValueAsString(link("Once")))).andReturn().getResponse().getContentAsString()).get("id").asString());
		UUID second = UUID.fromString(this.json.readTree(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url).with(l.teacher5().bearer())
			.header("Idempotency-Key", key).contentType("application/json").content(this.json.writeValueAsString(link("Once")))).andReturn().getResponse().getContentAsString()).get("id").asString());
		assertThat(second).isEqualTo(first);
		assertThat(this.jdbc.queryForObject("select count(*) from library_resources where school_id = ? and title = 'Once'", Integer.class, l.schoolId())).isEqualTo(1);
	}

}
