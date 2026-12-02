package com.nemaz.school.library;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * M19 step 5 and U-27: a library resource is a reportable target. Who may report (exactly who may read it), that a copyright report
 * hides it until the case is decided, what HIDE and REMOVE do to every read path, the school manager's own takedown, the evidence hold
 * on a delete, and that nothing of the resource's text leaves its tables.
 */
@IntegrationTest
class LibraryModerationTest extends LibraryTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private static final String CASES = "/api/v1/moderation/cases/";

	private static final String REASON = "Reviewed by the moderator, see the school rules";

	private JsonNode report(Persona who, UUID resource, String reason, int status) throws Exception {
		return call(HttpMethod.POST, REPORTS, who, body("targetType", "LIBRARY_RESOURCE", "targetId", resource, "reasonCode", reason), status);
	}

	private UUID caseOf(UUID resource) {
		return this.jdbc.queryForObject("select id from moderation_cases where target_type = 'LIBRARY_RESOURCE' and target_id = ? order by created_at desc limit 1",
				UUID.class, resource);
	}

	private void decide(Persona who, UUID caseId, String decision) throws Exception {
		call(HttpMethod.POST, CASES + caseId + "/decision", who, body("decision", decision, "reason", REASON), 200);
	}

	private int read(Lib l, UUID resource, Persona who) throws Exception {
		return statusOf(HttpMethod.GET, l.base() + "/resources/" + resource, who, null);
	}

	@Test
	void aPersonMayReportExactlyWhatTheyCanRead() throws Exception {
		Lib l = lib("mod-who");
		UUID r = shared(l, l.teacher5(), "Reportable", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		for (Persona who : List.of(l.s5A(), l.s5B(), l.g5A(), l.admin())) {
			assertThat(read(l, r, who)).isEqualTo(200);
		}
		report(l.s5B(), r, "INAPPROPRIATE", 201);
		report(l.g5A(), r, "SPAM", 201);
		// a person who cannot read it gets the same 404 as the content itself
		for (Persona who : List.of(l.s6A(), l.teacher6(), l.sNone(), l.sFormer(), l.gRestricted(), l.gRevoked(), l.stranger(), l.otherStudent(), l.otherAdmin())) {
			assertThat(report(who, r, "INAPPROPRIATE", 404).get("code").asString()).as(who.name()).isEqualTo("moderation.target_not_found");
		}
		// the creator cannot report their own, and a draft cannot be reported
		assertThat(report(l.teacher5(), r, "SPAM", 409).get("code").asString()).isEqualTo("moderation.cannot_report_own");
		UUID draft = create(l, l.teacher5(), link("A draft"));
		report(l.admin(), draft, "SPAM", 404);
		// the item's own flag tells clients whether to show the button
		assertThat(get(l.base() + "/resources/" + r, l.s5A()).get("capabilities").get("canReport").asBoolean()).isTrue();
		assertThat(get(l.base() + "/resources/" + r, l.teacher5()).get("capabilities").get("canReport").asBoolean()).isFalse();
		// another reason leaves it visible while the case is open
		assertThat(read(l, r, l.s5A())).isEqualTo(200);
	}

	@Test
	void aCopyrightReportHidesTheResourceUntilTheCaseIsDecided() throws Exception {
		Lib l = lib("mod-copyright");
		UUID r = shared(l, l.teacher5(), "Maybe copied", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		report(l.g5A(), r, "COPYRIGHT", 201);
		// at once, for everybody but the creator: single read, lists and the curriculum policy
		for (Persona who : List.of(l.s5A(), l.s5B(), l.g5A(), l.admin())) {
			assertThat(read(l, r, who)).as(who.name()).isEqualTo(404);
			assertThat(browse(l, who, "")).as(who.name()).doesNotContain(r);
			assertThat(browse(l, who, "status=PUBLISHED")).as(who.name()).doesNotContain(r);
		}
		JsonNode own = get(l.base() + "/resources/" + r, l.teacher5());
		assertThat(own.get("heldByModeration").asBoolean()).isTrue();
		assertThat(own.get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.PATCH, l.base() + "/resources/" + r, l.teacher5(), Map.of("title", "Quiet edit"), 409)).isEqualTo("library.held_by_moderation");
		// the moderator decides that nothing is wrong: it comes back
		UUID caseId = caseOf(r);
		decide(l.admin(), caseId, "NO_ACTION");
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(read(l, r, l.s5A())).isEqualTo(200));
		assertThat(browse(l, l.s5B(), "")).contains(r);
		assertThat(this.jdbc.queryForObject("select moderation_provisional from library_resources where id = ?", Boolean.class, r)).isFalse();
	}

	@Test
	void aHideDecisionKeepsItHiddenAndTheCaseCanRestoreIt() throws Exception {
		Lib l = lib("mod-hide");
		UUID r = shared(l, l.teacher5(), "Hidden later", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		report(l.g5A(), r, "COPYRIGHT", 201);
		UUID caseId = caseOf(r);
		decide(l.admin(), caseId, "HIDE");
		Thread.sleep(500);
		for (Persona who : List.of(l.s5A(), l.g5A(), l.admin())) {
			assertThat(read(l, r, who)).as(who.name()).isEqualTo(404);
		}
		assertThat(this.jdbc.queryForObject("select moderation_provisional from library_resources where id = ?", Boolean.class, r)).isFalse();
		assertThat(this.jdbc.queryForObject("select moderation_hidden_at is not null from library_resources where id = ?", Boolean.class, r)).isTrue();
		assertThat(read(l, r, l.teacher5())).isEqualTo(200);
		call(HttpMethod.POST, CASES + caseId + "/restore", l.admin(), body("reason", REASON), 200);
		assertThat(read(l, r, l.s5A())).isEqualTo(200);
		assertThat(browse(l, l.g5A(), "")).contains(r);
	}

	@Test
	void aRemoveDecisionCannotBeRestoredByTheCase() throws Exception {
		Lib l = lib("mod-remove");
		UUID r = shared(l, l.teacher5(), "Gone", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		report(l.s5A(), r, "INAPPROPRIATE", 201);
		decide(l.admin(), caseOf(r), "REMOVE");
		assertThat(read(l, r, l.s5B())).isEqualTo(404);
		assertThat(read(l, r, l.admin())).isEqualTo(404);
		assertThat(failure(HttpMethod.POST, CASES + caseOf(r) + "/restore", l.admin(), body("reason", REASON), 409)).isEqualTo("moderation.removal_not_reversible");
		assertThat(read(l, r, l.s5B())).isEqualTo(404);
	}

	@Test
	void theFileOfAHiddenResourceIsHiddenToo_andModeratorsStillReadWhatTheyReview() throws Exception {
		Lib l = lib("mod-file");
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		UUID r = create(l, l.teacher5(), body("title", "With a file", "resourceType", "PDF", "mediaId", file, "licenseType", "OWNED", "rightsConfirmed", true, "downloadable", true));
		rules(l, l.teacher5(), r, rule("CLASS", "classId", l.class5A()));
		publish(l, l.teacher5(), r);
		assertThat(mediaStatus(l.s5A(), file, "PDF_PREVIEW")).isEqualTo(200);
		report(l.s5A(), r, "COPYRIGHT", 201);
		assertThat(mediaStatus(l.s5A(), file, "PDF_PREVIEW")).isEqualTo(404);
		assertThat(mediaStatus(l.s5A(), file, null)).isEqualTo(404);
		assertThat(mediaStatus(l.teacher5(), file, "PDF_PREVIEW")).isEqualTo(200);
		// the school's moderator reads the file of a resource a case concerns, even when it is hidden
		assertThat(mediaStatus(l.admin(), file, "PDF_PREVIEW")).isEqualTo(200);
		JsonNode content = get(CASES + caseOf(r) + "/content", l.admin());
		assertThat(content.get("items").get(0).get("text").asString()).contains("With a file");
		assertThat(content.get("items").get(0).get("mediaIds").get(0).asString()).isEqualTo(file.toString());
		assertThat(mediaStatus(l.staffOnly(), file, "PDF_PREVIEW")).isEqualTo(404);
	}

	@Test
	void deletingAHeldResourceKeepsItsFileAndTagsAsEvidence() throws Exception {
		Lib l = lib("mod-evidence");
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		UUID r = create(l, l.teacher5(), body("title", "Evidence", "resourceType", "PDF", "mediaId", file, "licenseType", "OWNED", "rightsConfirmed", true));
		rules(l, l.teacher5(), r, rule("CLASS", "classId", l.class5A()));
		publish(l, l.teacher5(), r);
		report(l.s5A(), r, "INAPPROPRIATE", 201);
		call(HttpMethod.DELETE, l.base() + "/resources/" + r, l.teacher5(), null, 204);
		for (Persona who : List.of(l.teacher5(), l.s5A(), l.admin())) {
			assertThat(read(l, r, who)).as(who.name()).isEqualTo(404);
		}
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, file)).isEqualTo("READY");
		assertThat(this.jdbc.queryForObject("select media_id from library_resources where id = ?", UUID.class, r)).isEqualTo(file);
		assertThat(this.jdbc.queryForObject("select deleted_at is not null from library_resources where id = ?", Boolean.class, r)).isTrue();
		// the moderator still reads the file and the case content
		assertThat(mediaStatus(l.admin(), file, "PDF_PREVIEW")).isEqualTo(200);
		assertThat(get(CASES + caseOf(r) + "/content", l.admin()).get("items").get(0).get("status").asString()).isEqualTo("DELETED");
		assertThat(mediaStatus(l.s5A(), file, "PDF_PREVIEW")).isEqualTo(404);
	}

	@Test
	void aSchoolManagerTakesAResourceDownAndPutsItBack() throws Exception {
		Lib l = lib("mod-takedown");
		UUID r = shared(l, l.teacher5(), "Wrong edition", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		assertThat(statusOf(HttpMethod.POST, l.base() + "/resources/" + r + "/takedown", l.teacher5(), Map.of("reason", "me"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, l.base() + "/resources/" + r + "/takedown", l.s5A(), Map.of("reason", "x"))).isEqualTo(403);
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + r + "/takedown", l.admin(), Map.of(), 422)).isEqualTo("library.reason_required");
		JsonNode down = call(HttpMethod.POST, l.base() + "/resources/" + r + "/takedown", l.admin(), Map.of("reason", "  Wrong edition of the book  "), 200);
		assertThat(down.get("status").asString()).isEqualTo("TAKEN_DOWN");
		assertThat(down.get("takedownReason").asString()).isEqualTo("Wrong edition of the book");
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + r + "/takedown", l.admin(), Map.of("reason", "again"), 409)).isEqualTo("library.status_conflict");
		for (Persona who : List.of(l.s5A(), l.s5B(), l.g5A())) {
			assertThat(read(l, r, who)).as(who.name()).isEqualTo(404);
		}
		// the owner and managers still see it, with the reason
		JsonNode own = get(l.base() + "/resources/" + r, l.teacher5());
		assertThat(own.get("status").asString()).isEqualTo("TAKEN_DOWN");
		assertThat(own.get("takedownReason").asString()).isEqualTo("Wrong edition of the book");
		assertThat(browse(l, l.admin(), "status=TAKEN_DOWN")).contains(r);
		// the owner cannot lift it, or publish it again
		assertThat(statusOf(HttpMethod.POST, l.base() + "/resources/" + r + "/reinstate", l.teacher5(), null)).isEqualTo(403);
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + r + "/publish", l.teacher5(), null, 409)).isEqualTo("library.status_conflict");
		call(HttpMethod.POST, l.base() + "/resources/" + r + "/reinstate", l.admin(), null, 200);
		assertThat(read(l, r, l.s5A())).isEqualTo(200);
		assertThat(get(l.base() + "/resources/" + r, l.s5A()).hasNonNull("takedownReason")).isFalse();
	}

}
