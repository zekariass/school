package com.nemaz.school.portfolio;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * U-27 (docs/Safeguarding_Rules.md S1.1, S2.4, S3; docs/Portfolio_Rules.md): a portfolio item is a reportable target. One test per
 * rule: who may report (exactly who the one visibility predicate lets read it), what HIDE does to every read path (single read,
 * lists, galleries, the media policy, comments, notifications), what the author and the moderators still get, the evidence hold, and
 * that no text of the item leaves its tables.
 */
@IntegrationTest
class PortfolioModerationTest extends PortfolioTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private static final String CASES = "/api/v1/moderation/cases/";

	private static final String REASON = "Reviewed by the moderator, see the school rules";

	private static final String MARK = "U27-PF-MARK";

	private JsonNode report(Persona who, UUID item, String reason, int status) throws Exception {
		return call(HttpMethod.POST, REPORTS, who, body("targetType", "PORTFOLIO_ITEM", "targetId", item, "reasonCode", reason), status);
	}

	private UUID caseOf(UUID item) {
		return this.jdbc.queryForObject("select id from moderation_cases where target_type = 'PORTFOLIO_ITEM' and target_id = ? order by created_at desc limit 1",
				UUID.class, item);
	}

	private JsonNode decide(Persona who, UUID caseId, String decision, int status) throws Exception {
		return call(HttpMethod.POST, CASES + caseId + "/decision", who, body("decision", decision, "reason", REASON), status);
	}

	private int itemStatus(Pf p, UUID item, Persona who) throws Exception {
		return statusOf(HttpMethod.GET, p.item(item), who, null);
	}

	private boolean sees(Pf p, UUID item, Persona who) throws Exception {
		return itemStatus(p, item, who) == 200;
	}

	/** An APPROVED photo item of Abel, visible to the class (consent granted, cap CLASS). */
	private UUID classItem(Pf p, String title) throws Exception {
		cap(p, "CLASS");
		grant(p.guardian1(), p.s1());
		return approvedPhoto(p, p.student1(), title, "CLASS");
	}

	// --- S1.1: who may report ---------------------------------------------------------------------------------------

	@Test
	void aPersonMayReportExactlyWhatTheOnePredicateLetsThemRead() throws Exception {
		Pf p = pf("u27-pf-who");
		UUID item = classItem(p, "A class item");
		Persona stranger = this.personas.newUser("u27-pf-stranger");
		List<Persona> everyone = new ArrayList<>(List.of(p.student2(), p.student3(), p.guardian1(), p.guardian2(), p.lead(), p.co(),
				p.mathsTeacher(), p.artTeacher(), p.assistant(), p.admin(), p.restricted(), p.revoked(), p.pending(), p.formerClassStudent(),
				p.withdrawnStudent(), p.otherStudent(), p.otherTeacher(), p.otherGuardian(), p.adminB(), p.studentB(), stranger));
		List<String> allowed = new ArrayList<>();
		for (Persona who : everyone) {
			boolean reads = sees(p, item, who);
			// the answer of the report is the answer of the read: the same SQL predicate, no second rule
			if (reads) {
				allowed.add(who.name());
				report(who, item, "INAPPROPRIATE", 201);
			}
			else {
				JsonNode problem = report(who, item, "INAPPROPRIATE", 404);
				assertThat(code(problem)).as(who.name()).isEqualTo("moderation.target_not_found");
			}
		}
		// the fixture really exercises both sides: classmates, the class's teachers and the student's own guardian report; a
		// custody-restricted, revoked or pending guardian, a former member, another school and strangers get the generic 404
		assertThat(allowed).contains(p.student2().name(), p.guardian1().name(), p.lead().name(), p.co().name());
		assertThat(allowed).doesNotContain(p.restricted().name(), p.revoked().name(), p.pending().name(), p.formerClassStudent().name(),
				p.adminB().name(), p.studentB().name(), stranger.name(), p.otherStudent().name(), p.guardian2().name());
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_cases where target_type = 'PORTFOLIO_ITEM' and target_id = ?",
				Integer.class, item)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select report_count from moderation_cases where target_id = ?", Integer.class, item))
			.isEqualTo(allowed.size());
		// an anonymous caller and an unknown id
		assertThat(statusOf(HttpMethod.POST, REPORTS, null, body("targetType", "PORTFOLIO_ITEM", "targetId", item, "reasonCode", "OTHER"))).isEqualTo(401);
		assertThat(code(report(p.student2(), UUID.randomUUID(), "OTHER", 404))).isEqualTo("moderation.target_not_found");
	}

	@Test
	void aCreatorCannotReportTheirOwnItemButTheStudentCanReportAnItemATeacherCaptured() throws Exception {
		Pf p = pf("u27-pf-own");
		UUID own = classItem(p, "Abel's own");
		assertThat(code(report(p.student1(), own, "OTHER", 409))).isEqualTo("moderation.cannot_report_own");
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_cases where target_id = ?", Integer.class, own)).isZero();
		// an item the lead captured for Abel: the creator is the teacher, so the student and the guardian may report it
		UUID captured = id(post(p.classApi() + "/portfolio/quick-capture", p.lead(),
				body("studentId", p.s1(), "itemType", "TEXT", "title", "Captured by the teacher", "textContent", "text"), 201));
		assertThat(code(report(p.lead(), captured, "OTHER", 409))).isEqualTo("moderation.cannot_report_own");
		report(p.student1(), captured, "SAFETY_CONCERN", 201);
		report(p.guardian1(), captured, "PRIVACY", 201);
		// a student reporting an adult's content starts HIGH (S2.2)
		assertThat(this.jdbc.queryForObject("select priority from moderation_cases where target_id = ?", String.class, captured)).isEqualTo("HIGH");
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where target_id = ?", UUID.class, captured))
			.isEqualTo(p.lead().userId());
	}

	@Test
	void draftsAndItemsOutsideTheirAudienceAreNotReportable() throws Exception {
		Pf p = pf("u27-pf-draft");
		UUID draft = draft(p, p.student1(), "A draft");
		UUID submitted = submitted(p, p.student1(), "Submitted, not approved");
		// only Abel reads a draft; the class's reviewers read the submitted item; classmates and guardians neither
		assertThat(code(report(p.lead(), draft, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(p.guardian1(), submitted, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(p.student2(), submitted, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		report(p.lead(), submitted, "OTHER", 201);
		// narrower than the item's own visibility: STUDENT_TEACHER items are not for the guardian, whatever was approved
		UUID narrow = approved(p, p.student1(), "Only for the teachers", "STUDENT_TEACHER");
		assertThat(code(report(p.guardian1(), narrow, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		report(p.lead(), narrow, "OTHER", 201);
	}

	@Test
	void theItemSaysWhetherTheCallerMayReportIt() throws Exception {
		Pf p = pf("u27-pf-flag");
		UUID item = classItem(p, "Flag item");
		assertThat(get(p.item(item), p.student2()).get("capabilities").get("canReport").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.guardian1()).get("capabilities").get("canReport").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canReport").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.student1()).get("capabilities").get("canReport").asBoolean()).isFalse();
		UUID draft = draft(p, p.student1(), "Draft flag");
		assertThat(get(p.item(draft), p.student1()).get("capabilities").get("canReport").asBoolean()).isFalse();
	}

	// --- S2.4: HIDE on every read path ------------------------------------------------------------------------------

	@Test
	void hideTakesTheItemOutOfEveryReadPathExceptForItsCreatorAndTheModeratorsAndRestoreBringsItBack() throws Exception {
		Pf p = pf("u27-pf-hide");
		UUID item = classItem(p, MARK + " hidden item");
		UUID media = mediaOf(get(p.item(item), p.student1()));
		List<Persona> readers = List.of(p.student2(), p.guardian1(), p.lead(), p.co(), p.mathsTeacher(), p.admin());
		for (Persona who : readers) {
			assertThat(sees(p, item, who)).as("before: " + who.name()).isTrue();
		}
		assertThat(ids(get(p.classApi() + "/portfolio/gallery", p.student2()))).contains(item.toString());
		assertThat(mediaUrlStatus(p.student2(), media)).isEqualTo(200);

		report(p.student2(), item, "INAPPROPRIATE", 201);
		UUID caseId = caseOf(item);
		// reported: held, but still shown (a report alone takes nothing down) and the creator is not told
		assertThat(this.jdbc.queryForMap("select moderation_case_id, moderation_hidden_at from portfolio_items where id = ?", item))
			.containsEntry("moderation_case_id", caseId)
			.containsEntry("moderation_hidden_at", null);
		assertThat(sees(p, item, p.student2())).isTrue();
		int notified = notificationsOfSchool(p);
		decide(p.admin(), caseId, "HIDE", 200);
		// nobody was told about the take-down itself (the reporter gets the generic "reviewed" notice at resolution)
		assertThat(notificationsOfSchool(p) - notified).isZero();

		for (Persona who : readers) {
			assertThat(itemStatus(p, item, who)).as("single read, hidden: " + who.name()).isEqualTo(404);
			// the school's moderators read the files of an item a case concerns (below); nobody else does
			assertThat(mediaUrlStatus(who, media)).as("media, hidden: " + who.name()).isEqualTo(who == p.admin() ? 200 : 404);
			assertThat(ids(get(p.classApi() + "/portfolio/gallery", who))).as("class gallery: " + who.name()).doesNotContain(item.toString());
		}
		assertThat(ids(get(p.api() + "/portfolio/gallery", p.student2()))).doesNotContain(item.toString());
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio", p.lead()))).doesNotContain(item.toString());
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio", p.guardian1()))).doesNotContain(item.toString());
		assertThat(ids(get("/api/v1/me/portfolio", p.guardian1()))).doesNotContain(item.toString());
		// the creator still reads it, in the list and the single read, without any action; a comment, a review and a report are gone
		JsonNode own = get(p.item(item), p.student1());
		assertThat(own.get("title").asString()).startsWith(MARK);
		assertThat(own.get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(own.get("capabilities").get("canComment").asBoolean()).isFalse();
		assertThat(own.get("capabilities").get("canReport").asBoolean()).isFalse();
		assertThat(ids(get(p.api() + "/portfolio/mine", p.student1()))).contains(item.toString());
		assertThat(mediaUrlStatus(p.student1(), media)).isEqualTo(200);
		assertThat(code(post(p.item(item) + "/comments", p.student1(), body("body", "hello"), 409))).isEqualTo("moderation.content_held");
		// no reviewer can move a hidden item through the workflow, and nobody can report it again
		assertThat(statusOf(HttpMethod.POST, p.item(item) + "/archive", p.lead(), body("note", "x"))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PUT, p.item(item) + "/featured", p.lead(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, p.item(item) + "/comments", p.guardian1(), null)).isEqualTo(404);
		assertThat(code(report(p.guardian1(), item, "OTHER", 404))).isEqualTo("moderation.target_not_found");
		// the moderators read the files through the case (held content)
		Persona lead = this.personas.safeguardingLead(p.schoolId(), "u27-pf-hide-lead");
		assertThat(mediaUrlStatus(lead, media)).isEqualTo(200);
		JsonNode content = call(HttpMethod.GET, CASES + caseId + "/content", lead, null, 200);
		assertThat(content.get("kind").asString()).isEqualTo("TEXT");
		JsonNode first = content.get("items").get(0);
		assertThat(first.get("type").asString()).isEqualTo("PORTFOLIO_ITEM");
		assertThat(first.get("text").asString()).startsWith(MARK);
		assertThat(first.get("mediaIds").size()).isEqualTo(1);
		assertThat(first.get("authorRole").asString()).isEqualTo("STUDENT");
		// the original is untouched: status, history and text are as they were
		assertThat(this.jdbc.queryForMap("select status, title from portfolio_items where id = ?", item))
			.containsEntry("status", "APPROVED");
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, item)).startsWith(MARK);

		// the case restores it (HIDE is reversible): every path is back, and the attention of the reporter was not needed
		call(HttpMethod.POST, CASES + caseId + "/restore", p.admin(), body("reason", "The item was fine after all, restoring it"), 200);
		for (Persona who : readers) {
			assertThat(itemStatus(p, item, who)).as("single read, restored: " + who.name()).isEqualTo(200);
			assertThat(mediaUrlStatus(who, media)).as("media, restored: " + who.name()).isEqualTo(200);
		}
		assertThat(ids(get(p.classApi() + "/portfolio/gallery", p.student2()))).contains(item.toString());
	}

	@Test
	void aRemovalIsNotReversibleByTheCaseAndTheItemStaysHidden() throws Exception {
		Pf p = pf("u27-pf-remove");
		UUID item = classItem(p, "To be removed");
		report(p.student2(), item, "SAFETY_CONCERN", 201);
		UUID caseId = caseOf(item);
		decide(p.admin(), caseId, "REMOVE", 200);
		assertThat(sees(p, item, p.student2())).isFalse();
		assertThat(sees(p, item, p.student1())).isTrue();
		assertThat(code(call(HttpMethod.POST, CASES + caseId + "/restore", p.admin(), body("reason", "Trying to restore a removal"), 409)))
			.isEqualTo("moderation.removal_not_reversible");
		assertThat(sees(p, item, p.student2())).isFalse();
		// nothing was destroyed
		assertThat(this.jdbc.queryForObject("select title is not null and moderation_hidden_at is not null from portfolio_items where id = ?",
				Boolean.class, item)).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_attachments where item_id = ?", Integer.class, item)).isEqualTo(1);
	}

	@Test
	void theCreatorOfAHiddenItemCannotChangeSendOrWorkItBackIntoTheWorkflow() throws Exception {
		Pf p = pf("u27-pf-frozen");
		UUID item = approved(p, p.student1(), "Hidden then asked to change", "GUARDIANS");
		report(p.guardian1(), item, "PRIVACY", 201);
		decide(p.admin(), caseOf(item), "HIDE", 200);
		// a state the API cannot reach any more (a reviewer cannot see the item), set directly to prove the guard itself
		this.jdbc.update("update portfolio_items set status = 'CHANGES_REQUESTED' where id = ?", item);
		assertThat(code(call(HttpMethod.PATCH, p.item(item), p.student1(), body("title", "Edited"), 409))).isEqualTo("moderation.content_held");
		assertThat(code(post(p.item(item) + "/submit", p.student1(), null, 409))).isEqualTo("moderation.content_held");
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, item)).isEqualTo("Hidden then asked to change");
		assertThat(status(item)).isEqualTo("CHANGES_REQUESTED");
	}

	// --- evidence hold -------------------------------------------------------------------------------------------------

	@Test
	void aDeleteOfReportedContentKeepsItsTextAndFilesForTheInvestigation() throws Exception {
		Pf p = pf("u27-pf-hold");
		UUID item = classItem(p, MARK + " evidence");
		UUID media = mediaOf(get(p.item(item), p.student1()));
		post(p.item(item) + "/comments", p.lead(), body("body", "a comment on it"), 201);
		report(p.student2(), item, "INAPPROPRIATE", 201);
		UUID caseId = caseOf(item);
		// a reviewer deletes the reported item: it leaves every read, the evidence stays
		call(HttpMethod.DELETE, p.item(item), p.lead(), null, 204);
		assertThat(sees(p, item, p.student1())).isFalse();
		assertThat(this.jdbc.queryForMap("select title, deleted_at is not null as deleted from portfolio_items where id = ?", item))
			.containsEntry("deleted", true);
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, item)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_attachments where item_id = ?", Integer.class, item)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_comments where item_id = ? and status = 'VISIBLE'", Integer.class, item)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, media)).isNotEqualTo("DELETED");
		// nobody but the moderators reads the files, and the case-bound reader still shows the item as deleted
		assertThat(mediaUrlStatus(p.student1(), media)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.guardian1(), media)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.admin(), media)).isEqualTo(200);
		JsonNode content = call(HttpMethod.GET, CASES + caseId + "/content", p.admin(), null, 200);
		assertThat(content.get("items").get(0).get("status").asString()).isEqualTo("DELETED");
		assertThat(content.get("items").get(0).get("text").asString()).startsWith(MARK);
		assertThat(content.get("items").get(1).get("type").asString()).isEqualTo("COMMENT");
	}

	@Test
	void aFileOfReportedContentIsNotTakenAwayAndAnUnreportedDeleteStillErases() throws Exception {
		Pf p = pf("u27-pf-files");
		cap(p, "GUARDIANS");
		UUID media = photo(p.student1(), p.schoolId());
		UUID item = id(create(p.student1(), p, photoBody("With a file", List.of(media), "mode", "SUBMIT"), 201));
		report(p.lead(), item, "OTHER", 201);
		// the lead asked for changes (the state is set directly: the report keeps the hold, not the hiding)
		this.jdbc.update("update portfolio_items set status = 'CHANGES_REQUESTED' where id = ?", item);
		assertThat(code(call(HttpMethod.PATCH, p.item(item), p.student1(), body("mediaIds", List.of()), 409))).isEqualTo("moderation.content_held");
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_attachments where item_id = ?", Integer.class, item)).isEqualTo(1);
		// the text of an item that no case concerns is still erased by a delete (rule book P1)
		UUID plain = draft(p, p.student1(), "Plain draft");
		call(HttpMethod.DELETE, p.item(plain), p.student1(), null, 204);
		assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, plain)).isNull();
	}

	// --- the reviewer path and the audit -----------------------------------------------------------------------------

	@Test
	void theReviewerPathIsReservedToTheCaseModeratorsAndIsAudited() throws Exception {
		Pf p = pf("u27-pf-read");
		UUID item = classItem(p, MARK + " read me");
		report(p.student2(), item, "OTHER", 201);
		UUID caseId = caseOf(item);
		// the school moderator reads it; an ordinary teacher, a guardian, another school's administrator and a student are refused
		call(HttpMethod.GET, CASES + caseId + "/content", p.admin(), null, 200);
		for (Persona who : List.of(p.lead(), p.guardian1(), p.student2(), p.student1(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, CASES + caseId + "/content", who, null)).as(who.name()).isIn(403, 404);
		}
		// the read is audited with ids only, never the text
		List<String> audit = this.jdbc.queryForList("select metadata::text from audit_logs where action = 'moderation.case.content_read' and school_id = ?",
				String.class, p.schoolId());
		assertThat(audit).hasSize(1);
		assertThat(audit.getFirst()).contains(item.toString()).doesNotContain(MARK);
		// the subject of the case is the item's creator (so that nobody moderates their own content, S2.5)
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId))
			.isEqualTo(p.student1().userId());
	}

	private int notificationsOfSchool(Pf p) {
		return this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and type_code not in ('REPORT_ACKNOWLEDGED', 'REPORT_REVIEWED')",
				Integer.class, p.schoolId());
	}

}
