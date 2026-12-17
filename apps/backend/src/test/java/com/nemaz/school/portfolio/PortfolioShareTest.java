package com.nemaz.school.portfolio;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Rule book P6 (U-26): sharing an approved item to the class story. One test per rule: who may share, what is shared, what the feed
 * does with it (the post, the copied photos, the consent gate and the live withholding), when it is withdrawn, and that nothing of the
 * item's text travels anywhere but into the post.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PortfolioShareTest extends PortfolioTestSupport {

	private static String share(Pf p, UUID item) {
		return p.item(item) + "/share-to-story";
	}

	private static Map<String, Object> confirmed() {
		return body("confirmNoUnconsentedStudents", true);
	}

	/** A school with sharing on, a CLASS audience cap and the consent of Abel's family; returns the fixture. */
	private Pf sharing(String label) throws Exception {
		Pf p = pf(label);
		cap(p, "CLASS");
		setting(p.schoolId(), "portfolio.share_to_story.enabled", true);
		grant(p.guardian1(), p.s1());
		return p;
	}

	private UUID classItem(Pf p, String title) throws Exception {
		return approvedPhoto(p, p.student1(), title, "CLASS");
	}

	private UUID shareOk(Pf p, UUID item) throws Exception {
		return UUID.fromString(post(share(p, item), p.lead(), confirmed(), 200).get("postId").asString());
	}

	private int liveShares(Pf p) {
		return this.jdbc.queryForObject("select count(*) from posts where school_id = ? and shared_from_id is not null and deleted_at is null",
				Integer.class, p.schoolId());
	}

	private int postMediaCount(Pf p) {
		return this.jdbc.queryForObject("select count(*) from media where school_id = ? and purpose = 'POST' and status <> 'DELETED'", Integer.class,
				p.schoolId());
	}

	private JsonNode postOf(Pf p, UUID postId, Persona who) throws Exception {
		return get(p.api() + "/posts/" + postId, who);
	}

	private boolean deleted(UUID postId) {
		return this.jdbc.queryForObject("select deleted_at is not null from posts where id = ?", Boolean.class, postId);
	}

	// --- who may share -----------------------------------------------------------------------------------------------

	@Test
	void leadCoTeacherAndClassManagerShareAndTheOthersCannot() throws Exception {
		Pf p = sharing("sh-who");
		UUID a = classItem(p, "Lead shares");
		UUID b = classItem(p, "Co shares");
		UUID c = classItem(p, "Admin shares");
		UUID d = classItem(p, "Nobody shares");
		post(share(p, a), p.lead(), confirmed(), 200);
		post(share(p, b), p.co(), confirmed(), 200);
		post(share(p, c), p.admin(), confirmed(), 200);
		// reviewers who do not speak for the class: a subject teacher of another subject does not review the item at all; the assistant neither
		for (Persona who : List.of(p.mathsTeacher(), p.artTeacher(), p.assistant())) {
			assertThat(code(post(share(p, d), who, confirmed(), 403))).as(who.name()).isEqualTo("portfolio.review_not_allowed");
		}
		// a student, a guardian: they see the item (or not) but never review it
		for (Persona who : List.of(p.student1(), p.student2(), p.guardian1())) {
			assertThat(code(post(share(p, d), who, confirmed(), 403))).as(who.name()).isEqualTo("portfolio.review_not_allowed");
		}
		// people who cannot see the item, another school, no token
		for (Persona who : List.of(p.otherTeacher(), p.otherStudent(), p.guardian2(), p.restricted(), p.revoked(), p.adminB(), p.studentB())) {
			assertThat(statusOf(HttpMethod.POST, share(p, d), who, confirmed())).as(who.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.POST, share(p, d), null, confirmed())).isEqualTo(401);
		assertThat(liveShares(p)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select count(*) from posts where shared_from_id = ?", Integer.class, d)).isZero();
	}

	@Test
	void aSubjectTeacherWhoReviewsTheItemStillCannotSpeakForTheClass() throws Exception {
		Pf p = sharing("sh-subject");
		UUID media = photo(p.student1(), p.schoolId());
		UUID item = id(create(p.student1(), p, photoBody("Maths photo", List.of(media), "mode", "SUBMIT", "visibility", "CLASS",
				"subjectId", p.mathsId(), "confirmNoUnconsentedStudents", true), 201));
		post(p.item(item) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		// the maths teacher reviews it (subject match) and sees the control withheld
		JsonNode asMaths = get(p.item(item), p.mathsTeacher());
		assertThat(asMaths.get("capabilities").get("canReview").asBoolean()).isFalse(); // approved already
		assertThat(asMaths.get("capabilities").get("canArchive").asBoolean()).isTrue();
		assertThat(asMaths.get("capabilities").get("canShareToStory").asBoolean()).isFalse();
		assertThat(code(post(share(p, item), p.mathsTeacher(), confirmed(), 403))).isEqualTo("portfolio.share_not_allowed");
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canShareToStory").asBoolean()).isTrue();
		assertThat(liveShares(p)).isZero();
	}

	@Test
	void theSwitchIsOffByDefaultAndTheCapabilityFollowsIt() throws Exception {
		Pf p = pf("sh-off");
		cap(p, "CLASS");
		grant(p.guardian1(), p.s1());
		UUID item = classItem(p, "Switched off");
		assertThat(code(post(share(p, item), p.lead(), confirmed(), 403))).isEqualTo("portfolio.share_disabled");
		assertThat(get(p.api() + "/portfolio/capabilities", p.lead()).get("shareToStoryAvailable").asBoolean()).isFalse();
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canShareToStory").asBoolean()).isFalse();
		setting(p.schoolId(), "portfolio.share_to_story.enabled", true);
		assertThat(get(p.api() + "/portfolio/capabilities", p.lead()).get("shareToStoryAvailable").asBoolean()).isTrue();
		assertThat(get(p.api() + "/portfolio/capabilities", p.student1()).get("shareToStoryAvailable").asBoolean()).isFalse();
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canShareToStory").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.student1()).get("capabilities").get("canShareToStory").asBoolean()).isFalse();
		assertThat(get(p.item(item), p.guardian1()).get("capabilities").get("canShareToStory").asBoolean()).isFalse();
		assertThat(liveShares(p)).isZero();
	}

	@Test
	void onlyApprovedClassWideItemsWithPicturesOfAStudentWhoIsStillInTheClassCanBeShared() throws Exception {
		Pf p = sharing("sh-elig");
		UUID submitted = submitted(p, p.student1(), "not approved");
		assertThat(code(post(share(p, submitted), p.lead(), confirmed(), 409))).isEqualTo("portfolio.share_not_eligible");
		UUID familyOnly = approvedPhoto(p, p.student1(), "family only", "GUARDIANS");
		assertThat(code(post(share(p, familyOnly), p.lead(), confirmed(), 409))).isEqualTo("portfolio.share_not_eligible");
		UUID textOnly = approved(p, p.student1(), "just words", "CLASS");
		assertThat(code(post(share(p, textOnly), p.lead(), confirmed(), 409))).isEqualTo("portfolio.share_no_images");
		UUID pdfOnly = id(create(p.student1(), p, body("itemType", "DOCUMENT", "title", "a pdf", "mediaIds", List.of(pdf(p.student1(), p.schoolId())),
				"mode", "SUBMIT", "visibility", "CLASS", "confirmNoUnconsentedStudents", true), 201));
		post(p.item(pdfOnly) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		assertThat(code(post(share(p, pdfOnly), p.lead(), confirmed(), 409))).isEqualTo("portfolio.share_no_images");
		// an approved class item under a cap that lowers it to GUARDIANS is family only too
		UUID narrowed = classItem(p, "narrowed later");
		cap(p, "GUARDIANS");
		assertThat(code(post(share(p, narrowed), p.lead(), confirmed(), 409))).isEqualTo("portfolio.share_not_eligible");
		cap(p, "CLASS");
		// the student left the class: the work is no longer presented to it
		grant(p.guardian2(), p.s2());
		UUID left = approvedPhoto(p, p.student2(), "Bethlehem's", "CLASS");
		call(HttpMethod.DELETE, p.classApi() + "/students/" + p.s2(), p.admin(), null, 204);
		assertThat(code(post(share(p, left), p.lead(), confirmed(), 409))).isEqualTo("portfolio.share_not_eligible");
		assertThat(liveShares(p)).isZero();
	}

	// --- what is shared ----------------------------------------------------------------------------------------------

	@Test
	void theItemBecomesAClassPostWithCopiedPhotosAndOnlyItsTitle() throws Exception {
		Pf p = sharing("sh-post");
		UUID source = photo(p.student1(), p.schoolId());
		UUID item = id(create(p.student1(), p, photoBody("Our paper boat", List.of(source), "description", "SECRET-DESCRIPTION",
				"reflection", "SECRET-REFLECTION", "visibility", "CLASS", "mode", "SUBMIT", "confirmNoUnconsentedStudents", true), 201));
		post(p.item(item) + "/review", p.lead(), body("decision", "APPROVE", "note", "SECRET-NOTE"), 200);
		int mediaBefore = postMediaCount(p);

		JsonNode shared = post(share(p, item), p.lead(), confirmed(), 200);
		UUID postId = UUID.fromString(shared.get("postId").asString());
		assertThat(shared.get("classId").asString()).isEqualTo(p.classId().toString());

		JsonNode post = postOf(p, postId, p.lead());
		assertThat(post.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(post.get("postType").asString()).isEqualTo("ACHIEVEMENT");
		assertThat(post.get("body").asString()).isEqualTo("Our paper boat");
		assertThat(post.toString()).doesNotContain("SECRET");
		assertThat(post.get("classId").asString()).isEqualTo(p.classId().toString());
		assertThat(post.get("tags")).hasSize(1);
		assertThat(post.get("media")).hasSize(1);
		UUID copy = UUID.fromString(post.get("media").get(0).get("mediaId").asString());
		assertThat(copy).isNotEqualTo(source);
		assertThat(this.jdbc.queryForObject("select purpose || ':' || context_type || ':' || owner_id || ':' || status from media where id = ?", String.class,
				copy)).isEqualTo("POST:CLASS:" + p.leadId() + ":READY");
		assertThat(this.jdbc.queryForObject("select count(*) from media_variants where media_id = ?", Integer.class, copy))
			.isEqualTo(this.jdbc.queryForObject("select count(*) from media_variants where media_id = ?", Integer.class, source));
		assertThat(postMediaCount(p)).isEqualTo(mediaBefore + 1);
		assertThat(this.jdbc.queryForObject("select media_confirmed_by from posts where id = ?", UUID.class, postId)).isEqualTo(p.leadId());
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'feed.post.share' and target_id = ?", Integer.class, postId)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'portfolio.item.share_to_story' and target_id = ?",
				Integer.class, item)).isEqualTo(1);

		// the class's families read the post and its copy through the feed's rules; the source file stays the portfolio's
		assertThat(ids(get(p.classApi() + "/feed", p.guardian2()))).contains(postId.toString());
		assertThat(ids(get(p.classApi() + "/feed", p.guardian1()))).contains(postId.toString());
		assertThat(mediaUrlStatus(p.guardian2(), copy)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.student2(), copy)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.guardian2(), source)).isIn(403, 404);
		// not the other class, not another school, not a custody-restricted or revoked guardian
		assertThat(ids(get(p.api() + "/classes/" + p.otherClassId() + "/feed", p.otherGuardian()))).doesNotContain(postId.toString());
		assertThat(mediaUrlStatus(p.otherGuardian(), copy)).isIn(403, 404);
		assertThat(mediaUrlStatus(p.adminB(), copy)).isIn(403, 404);
		assertThat(mediaUrlStatus(p.restricted(), copy)).isIn(403, 404);
		assertThat(mediaUrlStatus(p.revoked(), copy)).isIn(403, 404);
		assertThat(statusOf(HttpMethod.GET, p.api() + "/posts/" + postId, p.adminB(), null)).isEqualTo(404);
	}

	@Test
	void theItemShowsItsShareToTheStudentAndReviewersOnlyAndOffersItOnce() throws Exception {
		Pf p = sharing("sh-view");
		UUID item = classItem(p, "Visible share");
		UUID postId = shareOk(p, item);
		for (Persona who : List.of(p.lead(), p.co(), p.student1(), p.admin())) {
			JsonNode view = get(p.item(item), who);
			assertThat(view.get("sharedToStory").get("postId").asString()).as(who.name()).isEqualTo(postId.toString());
			assertThat(view.get("capabilities").get("canShareToStory").asBoolean()).as(who.name()).isFalse();
		}
		for (Persona who : List.of(p.guardian1(), p.student2())) {
			JsonNode view = get(p.item(item), who);
			assertThat(view.has("sharedToStory") && !view.get("sharedToStory").isNull()).as(who.name()).isFalse();
		}
		// the same item twice: one post
		assertThat(code(post(share(p, item), p.lead(), confirmed(), 409))).isEqualTo("portfolio.already_shared");
		assertThat(code(post(share(p, item), p.co(), confirmed(), 409))).isEqualTo("portfolio.already_shared");
		assertThat(liveShares(p)).isEqualTo(1);
	}

	// --- consent -----------------------------------------------------------------------------------------------------

	@Test
	void withNobodyElseTaggedTheSharersConfirmationIsRequiredAndIsStored() throws Exception {
		Pf p = sharing("sh-confirm");
		UUID item = classItem(p, "Needs a confirmation");
		int mediaBefore = postMediaCount(p);
		assertThat(code(post(share(p, item), p.lead(), null, 422))).isEqualTo("portfolio.media_confirmation_required");
		assertThat(code(post(share(p, item), p.lead(), body("confirmNoUnconsentedStudents", false), 422))).isEqualTo("portfolio.media_confirmation_required");
		assertThat(liveShares(p)).isZero();
		assertThat(postMediaCount(p)).isEqualTo(mediaBefore);
		UUID postId = shareOk(p, item);
		assertThat(this.jdbc.queryForObject("select media_confirmed_by from posts where id = ?", UUID.class, postId)).isEqualTo(p.leadId());
	}

	@Test
	void everyChildShownNeedsConsentAndTheTeacherSeesWhoLacksIt() throws Exception {
		Pf p = sharing("sh-consent");
		grant(p.guardian2(), p.s2());
		UUID media = photo(p.student1(), p.schoolId());
		UUID item = id(create(p.student1(), p, photoBody("With Bethlehem", List.of(media), "visibility", "CLASS", "mode", "SUBMIT",
				"taggedStudentIds", List.of(p.s2())), 201));
		post(p.item(item) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		// tagged children need no confirmation: their consent is the test
		withdraw(p.guardian2(), p.s2());
		int mediaBefore = postMediaCount(p);
		JsonNode problem = post(share(p, item), p.lead(), null, 422);
		assertThat(code(problem)).isEqualTo("portfolio.media_consent_missing");
		assertThat(problem.get("students")).hasSize(1);
		assertThat(problem.get("students").get(0).get("studentId").asString()).isEqualTo(p.s2().toString());
		assertThat(problem.get("students").get(0).get("displayName").asString()).isEqualTo("Bethlehem");
		withdraw(p.guardian1(), p.s1());
		problem = post(share(p, item), p.lead(), confirmed(), 422);
		assertThat(problem.get("students")).hasSize(2);
		assertThat(liveShares(p)).isZero();
		assertThat(postMediaCount(p)).isEqualTo(mediaBefore);
		grant(p.guardian1(), p.s1());
		grant(p.guardian2(), p.s2());
		UUID postId = UUID.fromString(post(share(p, item), p.lead(), null, 200).get("postId").asString());
		assertThat(postOf(p, postId, p.lead()).get("tags")).hasSize(2);
		// both children are tagged on the post, so the feed re-reads both consents on every read
		assertThat(this.jdbc.queryForObject("select count(*) from post_student_tags where post_id = ?", Integer.class, postId)).isEqualTo(2);
	}

	@Test
	void aWithdrawalOfConsentHidesThePhotosOfTheStoryAtOnceAndGrantingBringsThemBack() throws Exception {
		Pf p = sharing("sh-withdraw");
		UUID item = classItem(p, "Consent can be withdrawn");
		UUID postId = shareOk(p, item);
		UUID copy = UUID.fromString(postOf(p, postId, p.guardian2()).get("media").get(0).get("mediaId").asString());
		assertThat(mediaUrlStatus(p.guardian2(), copy)).isEqualTo(200);

		withdraw(p.guardian1(), p.s1());
		JsonNode asFamily = postOf(p, postId, p.guardian2());
		assertThat(asFamily.get("mediaWithheld").asBoolean()).isTrue();
		assertThat(asFamily.get("media")).isEmpty();
		assertThat(mediaUrlStatus(p.guardian2(), copy)).isIn(403, 404);
		assertThat(mediaUrlStatus(p.student2(), copy)).isIn(403, 404);
		// the author and the moderators still see what is withheld; the portfolio side is withheld by its own live test
		assertThat(postOf(p, postId, p.lead()).get("media")).hasSize(1);
		assertThat(mediaUrlStatus(p.lead(), copy)).isEqualTo(200);
		assertThat(get(p.item(item), p.student2()).get("mediaWithheld").asBoolean()).isTrue();

		grant(p.guardian1(), p.s1());
		assertThat(postOf(p, postId, p.guardian2()).get("mediaWithheld").asBoolean()).isFalse();
		assertThat(mediaUrlStatus(p.guardian2(), copy)).isEqualTo(200);
	}

	// --- the post is the feed's -------------------------------------------------------------------------------------------

	@Test
	void theSharedPostKeepsItsPhotosAndTagsButItsTextCanBeEdited() throws Exception {
		Pf p = sharing("sh-lock");
		UUID item = classItem(p, "Locked set");
		UUID postId = shareOk(p, item);
		String url = p.api() + "/posts/" + postId;
		call(HttpMethod.PATCH, url, p.lead(), body("body", "A new caption"), 200);
		assertThat(postOf(p, postId, p.lead()).get("body").asString()).isEqualTo("A new caption");
		assertThat(code(call(HttpMethod.PATCH, url, p.lead(), body("studentIds", List.of()), 409))).isEqualTo("feed.shared_post_locked");
		assertThat(code(call(HttpMethod.PATCH, url, p.lead(), body("media", List.of()), 409))).isEqualTo("feed.shared_post_locked");
		assertThat(postOf(p, postId, p.lead()).get("media")).hasSize(1);
		assertThat(postOf(p, postId, p.lead()).get("tags")).hasSize(1);
		// the same photos and tags are accepted (a composer sends them back unchanged)
		UUID copy = UUID.fromString(postOf(p, postId, p.lead()).get("media").get(0).get("mediaId").asString());
		call(HttpMethod.PATCH, url, p.lead(), body("media", List.of(body("mediaId", copy)), "studentIds", List.of(p.s1())), 200);
	}

	@Test
	void whenTheAuthorDeletesThePostTheItemCanBeSharedAgain() throws Exception {
		Pf p = sharing("sh-delete-post");
		UUID item = classItem(p, "Shared twice over time");
		UUID first = shareOk(p, item);
		call(HttpMethod.DELETE, p.api() + "/posts/" + first, p.lead(), null, 204);
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canShareToStory").asBoolean()).isTrue();
		UUID second = shareOk(p, item);
		assertThat(second).isNotEqualTo(first);
		assertThat(liveShares(p)).isEqualTo(1);
	}

	// --- withdrawal --------------------------------------------------------------------------------------------------

	@Test
	void archivingTheItemWithdrawsThePostAndItsCopiesButNotTheOriginals() throws Exception {
		Pf p = sharing("sh-archive");
		UUID item = classItem(p, "Archived later");
		UUID source = mediaOf(get(p.item(item), p.lead()));
		UUID postId = shareOk(p, item);
		UUID copy = UUID.fromString(postOf(p, postId, p.lead()).get("media").get(0).get("mediaId").asString());

		post(p.item(item) + "/archive", p.student1(), null, 200);

		assertThat(deleted(postId)).isTrue();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, copy)).isEqualTo("DELETED");
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, source)).isEqualTo("READY");
		assertThat(statusOf(HttpMethod.GET, p.api() + "/posts/" + postId, p.guardian2(), null)).isEqualTo(404);
		assertThat(ids(get(p.classApi() + "/feed", p.guardian2()))).doesNotContain(postId.toString());
		JsonNode afterwards = get(p.item(item), p.lead()).get("sharedToStory");
		assertThat(afterwards == null || afterwards.isNull()).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'feed.post.withdraw' and target_id = ?", Integer.class, postId)).isEqualTo(1);
		// bringing the item back does not bring the post back; it is shared anew
		post(p.item(item) + "/unarchive", p.lead(), null, 200);
		assertThat(liveShares(p)).isZero();
		UUID again = shareOk(p, item);
		assertThat(again).isNotEqualTo(postId);
	}

	@Test
	void deletingTheItemWithdrawsThePost() throws Exception {
		Pf p = sharing("sh-delete-item");
		UUID item = classItem(p, "Deleted later");
		UUID postId = shareOk(p, item);
		UUID copy = UUID.fromString(postOf(p, postId, p.lead()).get("media").get(0).get("mediaId").asString());
		call(HttpMethod.DELETE, p.item(item), p.lead(), null, 204);
		assertThat(deleted(postId)).isTrue();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, copy)).isEqualTo("DELETED");
		assertThat(mediaUrlStatus(p.guardian2(), copy)).isIn(403, 404);
		assertThat(liveShares(p)).isZero();
	}

	@Test
	void aModerationDecisionThatHidesTheItemWithdrawsThePost() throws Exception {
		Pf p = sharing("sh-moderation");
		UUID item = classItem(p, "Reported later");
		UUID postId = shareOk(p, item);
		call(HttpMethod.POST, "/api/v1/moderation/reports", p.guardian1(), body("targetType", "PORTFOLIO_ITEM", "targetId", item, "reasonCode", "OTHER"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_type = 'PORTFOLIO_ITEM' and target_id = ?", UUID.class, item);
		call(HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", p.admin(),
				body("decision", "HIDE", "reason", "Reviewed by the moderator, see the school rules"), 200);
		assertThat(deleted(postId)).isTrue();
		assertThat(statusOf(HttpMethod.GET, p.api() + "/posts/" + postId, p.guardian2(), null)).isEqualTo(404);
	}

	@Test
	void aSchoolCapBelowClassWithdrawsThePostWithinMoments() throws Exception {
		Pf p = sharing("sh-cap");
		UUID item = classItem(p, "Cap lowered later");
		UUID postId = shareOk(p, item);
		cap(p, "GUARDIANS");
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(deleted(postId)).isTrue());
		assertThat(ids(get(p.classApi() + "/feed", p.guardian2()))).doesNotContain(postId.toString());
	}

	@Test
	void aStudentWhoLeavesTheClassTakesTheirStoryOffTheClassFeed() throws Exception {
		Pf p = sharing("sh-leave");
		UUID mine = classItem(p, "Abel's");
		grant(p.guardian2(), p.s2());
		UUID theirs = approvedPhoto(p, p.student2(), "Bethlehem's", "CLASS");
		UUID postMine = shareOk(p, mine);
		UUID postTheirs = shareOk(p, theirs);
		call(HttpMethod.DELETE, p.classApi() + "/students/" + p.s1(), p.admin(), null, 204);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(deleted(postMine)).isTrue());
		assertThat(deleted(postTheirs)).isFalse();
	}

	// --- no text outside the post --------------------------------------------------------------------------------------

	@Test
	void theItemsTextIsOnlyInThePost(CapturedOutput output) throws Exception {
		Pf p = sharing("sh-leak");
		UUID media = photo(p.student1(), p.schoolId());
		UUID item = id(create(p.student1(), p, photoBody("CANARY-SHARE-TITLE", List.of(media), "description", "CANARY-SHARE-DESC",
				"reflection", "CANARY-SHARE-REFLECT", "visibility", "CLASS", "mode", "SUBMIT", "confirmNoUnconsentedStudents", true), 201));
		post(p.item(item) + "/review", p.lead(), body("decision", "APPROVE", "note", "CANARY-SHARE-NOTE"), 200);
		UUID postId = shareOk(p, item);
		assertThat(this.jdbc.queryForObject("select body from posts where id = ?", String.class, postId)).isEqualTo("CANARY-SHARE-TITLE");
		awaitNotifications(p.guardian1().userId(), "NEW_POST", 1);
		post(p.item(item) + "/archive", p.lead(), body("note", "CANARY-SHARE-NOTE two"), 200);
		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, p.schoolId());
		assertThat(String.join("\n", audit)).doesNotContain("CANARY");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action in ('feed.post.share', 'feed.post.withdraw', 'portfolio.item.share_to_story')",
				Integer.class, p.schoolId())).isGreaterThanOrEqualTo(3);
		List<String> events = new ArrayList<>(this.jdbc.queryForList(
				"select serialized_event from event_publication where event_type like 'com.nemaz.school.portfolio.%' or event_type like 'com.nemaz.school.feed.%'", String.class));
		assertThat(events).isNotEmpty();
		assertThat(String.join("\n", events)).doesNotContain("CANARY");
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, p.schoolId());
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain("CANARY");
		assertThat(output.getAll()).doesNotContain("CANARY");
	}

}
