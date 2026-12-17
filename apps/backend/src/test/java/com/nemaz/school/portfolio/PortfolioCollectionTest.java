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

/** Rule book P10: collections a student curates and a teacher approves. */
@IntegrationTest
class PortfolioCollectionTest extends PortfolioFullTestSupport {

	@Test
	void studentBuildsATermCollectionTheTeacherApprovesItAndTheGuardianSeesIt() throws Exception {
		Pf p = pff("col1");
		UUID a = approved(p, p.student1(), "poem", "GUARDIANS");
		UUID b = approved(p, p.student1(), "map", "GUARDIANS");
		UUID c = draft(p, p.student1(), "unfinished essay");
		UUID id = id(post(collections(p), p.student1(), body("title", "Term one", "description", "my best work", "collectionType", "PROJECT",
				"itemIds", List.of(a, b, c)), 201));
		assertThat(collectionStatus(id)).isEqualTo("DRAFT");
		// a draft is for its student only
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.lead(), null)).isEqualTo(404);
		JsonNode own = get(collection(p, id), p.student1());
		assertThat(own.get("items")).hasSize(3);
		assertThat(own.get("capabilities").get("canSubmit").asBoolean()).isTrue();
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		// submitted: the reviewers see it, the family still does not
		assertThat(get(collection(p, id), p.lead()).get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		JsonNode approved = post(collection(p, id) + "/review", p.lead(), body("decision", "APPROVE", "note", "Lovely term"), 200);
		assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
		// the guardian sees it now, with the two approved items only (the draft stays the student's), and never the note
		JsonNode seen = get(collection(p, id), p.guardian1());
		assertThat(seen.get("title").asString()).isEqualTo("Term one");
		assertThat(seen.get("itemCount").asInt()).isEqualTo(2);
		assertThat(idList(seen.get("items"))).containsExactlyInAnyOrder(a.toString(), b.toString());
		assertThat(seen.path("reviewNote").isMissingNode()).isTrue();
		assertThat(get(collection(p, id), p.student1()).get("reviewNote").asString()).isEqualTo("Lovely term");
		assertThat(get(collection(p, id), p.student1()).get("items")).hasSize(3);
		// the guardian finds it in the child's list
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio/collections", p.guardian1()))).containsExactly(id.toString());
	}

	@Test
	void theFullPortfolioIsOffUntilTheSchoolTurnsItOn() throws Exception {
		Pf p = pf("col2");
		// the school is on the portfolio but has not been given the full one: every collection endpoint is 403, strangers still 404
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x"), 403))).isEqualTo("portfolio.full_disabled");
		assertThat(code(call(HttpMethod.GET, collection(p, newId()), p.lead(), null, 403))).isEqualTo("portfolio.full_disabled");
		assertThat(code(call(HttpMethod.GET, p.api() + "/students/" + p.s1() + "/portfolio/collections", p.guardian1(), null, 403)))
			.isEqualTo("portfolio.full_disabled");
		assertThat(code(call(HttpMethod.GET, p.classApi() + "/portfolio/collections/review-queue", p.lead(), null, 403))).isEqualTo("portfolio.full_disabled");
		assertThat(statusOf(HttpMethod.GET, collection(p, newId()), p.adminB(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, collection(p, newId()), null, null)).isEqualTo(401);
		assertThat(get(p.api() + "/portfolio/capabilities", p.student1()).get("fullEnabled").asBoolean()).isFalse();
		full(p, true);
		assertThat(get(p.api() + "/portfolio/capabilities", p.student1()).get("fullEnabled").asBoolean()).isTrue();
		assertThat(get(p.api() + "/portfolio/capabilities", p.student1()).get("studentMayCurate").asBoolean()).isTrue();
		assertThat(get(p.api() + "/portfolio/capabilities", p.lead()).get("studentMayCurate").asBoolean()).isFalse();
		// a student needs student creation too: it stays off by default
		setting(p.schoolId(), "portfolio.student_create.enabled", false);
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x"), 403))).isEqualTo("portfolio.student_create_disabled");
	}

	@Test
	void onlyTheStudentsOwnItemsMayBeCollected() throws Exception {
		Pf p = pff("col3");
		UUID mine = approved(p, p.student1(), "mine", "GUARDIANS");
		UUID theirs = approved(p, p.student2(), "theirs", "GUARDIANS");
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "itemIds", List.of(mine, theirs)), 400)))
			.isEqualTo("portfolio.collection_item_invalid");
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "itemIds", List.of(newId())), 400)))
			.isEqualTo("portfolio.collection_item_invalid");
		UUID gone = draft(p, p.student1(), "gone");
		call(HttpMethod.DELETE, p.item(gone), p.student1(), null, 204);
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "itemIds", List.of(gone)), 400)))
			.isEqualTo("portfolio.collection_item_invalid");
		List<UUID> many = new ArrayList<>();
		for (int n = 0; n < 51; n++) {
			many.add(newId());
		}
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "itemIds", many), 400)))
			.isEqualTo("portfolio.collection_too_many_items");
		// the same item may sit in two collections, and an empty collection may be a draft but not be sent
		UUID one = draftCollection(p, p.student1(), "one", List.of(mine));
		UUID two = draftCollection(p, p.student1(), "two", List.of(mine));
		assertThat(one).isNotEqualTo(two);
		UUID empty = draftCollection(p, p.student1(), "empty", List.of());
		assertThat(code(call(HttpMethod.POST, collection(p, empty) + "/submit", p.student1(), null, 400))).isEqualTo("portfolio.collection_items_required");
		// a class the student is not in, a subject of another school
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "classId", p.otherClassId()), 400))).isEqualTo("portfolio.class_invalid");
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "subjectId", newId()), 400))).isEqualTo("portfolio.subject_invalid");
		// text rules: required title, plain text
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "  "), 400))).isEqualTo("portfolio.title_required");
		JsonNode cleaned = post(collections(p), p.student1(), body("title", "Zero​width‮title"), 201);
		assertThat(cleaned.get("title").asString()).isEqualTo("Zerowidthtitle");
	}

	@Test
	void aCollectionIsForTeachersAndFamilyOnlyNeverTheClassOrTheSchool() throws Exception {
		Pf p = pff("col4");
		cap(p, "SCHOOL");
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "visibility", "CLASS"), 400)))
			.isEqualTo("portfolio.collection_visibility_invalid");
		assertThat(code(call(HttpMethod.POST, collections(p), p.student1(), body("title", "x", "visibility", "SCHOOL"), 400)))
			.isEqualTo("portfolio.collection_visibility_invalid");
		UUID item = approved(p, p.student1(), "wide", "SCHOOL");
		UUID id = approvedCollection(p, p.student1(), "wide collection", List.of(item), "GUARDIANS");
		for (Persona classmate : List.of(p.student2(), p.student3(), p.guardian2(), p.artTeacher(), p.assistant(), p.otherTeacher(), p.otherStudent(), p.otherGuardian())) {
			assertThat(statusOf(HttpMethod.GET, collection(p, id), classmate, null)).as(classmate.name()).isEqualTo(404);
		}
		// the item itself is school-wide, the collection around it is not
		assertThat(statusOf(HttpMethod.GET, p.item(item), p.student2(), null)).isEqualTo(200);
		assertThat(get(collection(p, id), p.guardian1()).get("effectiveVisibility").asString()).isEqualTo("GUARDIANS");
	}

	@Test
	void everyLegalCollectionTransitionWorksAndEveryIllegalOneIsRefused() throws Exception {
		Pf p = pff("col5");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = draftCollection(p, p.student1(), "term", List.of(item));
		// illegal from DRAFT: archive and reopen are 409, a reviewer cannot even see a draft
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/archive", p.student1(), null, 409))).isEqualTo("portfolio.invalid_state");
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/reopen", p.student1(), null, 409))).isEqualTo("portfolio.invalid_state");
		assertThat(statusOf(HttpMethod.POST, collection(p, id) + "/review", p.lead(), body("decision", "APPROVE"))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, collection(p, id) + "/unarchive", p.lead(), null)).isEqualTo(404);
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/submit", p.student1(), null, 409))).isEqualTo("portfolio.invalid_state");
		// changes requested and resubmitted
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/review", p.lead(), body("decision", "REQUEST_CHANGES"), 400))).isEqualTo("portfolio.note_required");
		post(collection(p, id) + "/review", p.lead(), body("decision", "REQUEST_CHANGES", "note", "add one more piece"), 200);
		assertThat(collectionStatus(id)).isEqualTo("CHANGES_REQUESTED");
		call(HttpMethod.PATCH, collection(p, id), p.student1(), body("title", "Term one, better"), 200);
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		post(collection(p, id) + "/review", p.co(), body("decision", "APPROVE"), 200);
		assertThat(collectionStatus(id)).isEqualTo("APPROVED");
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/review", p.lead(), body("decision", "APPROVE"), 409))).isEqualTo("portfolio.invalid_state");
		// archive by the student, unarchive by a reviewer only
		post(collection(p, id) + "/archive", p.student1(), body("note", "done"), 200);
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(collection(p, id), p.student1()).get("status").asString()).isEqualTo("ARCHIVED");
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/unarchive", p.student1(), null, 403))).isEqualTo("portfolio.review_not_allowed");
		post(collection(p, id) + "/unarchive", p.lead(), null, 200);
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(200);
		// reopen takes an approved collection back to draft and the guardian loses it until it is approved again
		post(collection(p, id) + "/reopen", p.student1(), null, 200);
		assertThat(collectionStatus(id)).isEqualTo("DRAFT");
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.lead(), null)).isEqualTo(404);
		// the history is one row per move, oldest first
		List<String> actions = new ArrayList<>();
		this.jdbc.queryForList("select action from portfolio_collection_approvals where collection_id = ? order by id", String.class, id).forEach(actions::add);
		assertThat(actions).containsExactly("SUBMITTED", "CHANGES_REQUESTED", "SUBMITTED", "APPROVED", "ARCHIVED", "UNARCHIVED", "REOPENED");
	}

	@Test
	void rejectedIsTheEndAndAGuardianCannotDoAnything() throws Exception {
		Pf p = pff("col6");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = draftCollection(p, p.student1(), "term", List.of(item));
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		post(collection(p, id) + "/review", p.lead(), body("decision", "REJECT", "note", "not this term"), 200);
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/submit", p.student1(), null, 409))).isEqualTo("portfolio.invalid_state");
		assertThat(code(call(HttpMethod.PATCH, collection(p, id), p.student1(), body("title", "again"), 409))).isEqualTo("portfolio.invalid_state");
		UUID approved = approvedCollection(p, p.student1(), "ok", List.of(item), "GUARDIANS");
		for (String move : List.of("submit", "review", "archive", "unarchive", "reopen")) {
			assertThat(statusOf(HttpMethod.POST, collection(p, approved) + "/" + move, p.guardian1(), body("decision", "APPROVE"))).as(move).isEqualTo(403);
		}
		assertThat(statusOf(HttpMethod.PATCH, collection(p, approved), p.guardian1(), body("title", "mine now"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, collection(p, approved), p.guardian1(), null)).isEqualTo(403);
		assertThat(this.jdbc.queryForObject("select title from portfolio_collections where id = ?", String.class, approved)).isEqualTo("ok");
	}

	@Test
	void reviewersAreTheItemReviewersAndMayOnlyLowerTheAudience() throws Exception {
		Pf p = pff("col7");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = id(post(collections(p), p.student1(), body("title", "maths term", "itemIds", List.of(item), "subjectId", p.mathsId(), "classId", p.classId()), 201));
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		// reviewers of a Maths collection: lead, co-teacher, the Maths teacher, the school administrator; not art, not the assistant
		for (Persona notReviewer : List.of(p.artTeacher(), p.assistant())) {
			assertThat(statusOf(HttpMethod.GET, collection(p, id), notReviewer, null)).as(notReviewer.name()).isEqualTo(404);
		}
		assertThat(code(call(HttpMethod.POST, collection(p, id) + "/review", p.student1(), body("decision", "APPROVE"), 403))).isEqualTo("portfolio.review_not_allowed");
		UUID second = id(post(collections(p), p.student1(), body("title", "art term", "itemIds", List.of(item), "subjectId", p.artId(), "classId", p.classId()), 201));
		post(collection(p, second) + "/submit", p.student1(), null, 200);
		assertThat(statusOf(HttpMethod.GET, collection(p, second), p.mathsTeacher(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, collection(p, second), p.artTeacher(), null)).isEqualTo(200);
		// lowering to STUDENT_TEACHER while approving: the guardian never sees it
		post(collection(p, id) + "/review", p.mathsTeacher(), body("decision", "APPROVE", "visibility", "STUDENT_TEACHER"), 200);
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(collection(p, id), p.student1()).get("visibility").asString()).isEqualTo("STUDENT_TEACHER");
		// raising is refused
		UUID teachersOnly = id(post(collections(p), p.student1(), body("title", "private", "itemIds", List.of(item), "visibility", "STUDENT_TEACHER", "classId", p.classId()), 201));
		post(collection(p, teachersOnly) + "/submit", p.student1(), null, 200);
		assertThat(code(call(HttpMethod.POST, collection(p, teachersOnly) + "/review", p.lead(), body("decision", "APPROVE", "visibility", "GUARDIANS"), 400)))
			.isEqualTo("portfolio.visibility_raise_not_allowed");
		// the administrator who holds school.portfolios.review reviews any collection, the oversight read is audited
		post(collection(p, second) + "/review", p.admin(), body("decision", "APPROVE"), 200);
		get(collection(p, second), p.admin());
		assertThat(count("select count(*) from audit_logs where school_id = ? and action = 'portfolio.collection.read_oversight'", p.schoolId())).isGreaterThanOrEqualTo(1);
	}

	@Test
	void theSchoolCapLowersACollectionLiveAndRaisingItRestoresIt() throws Exception {
		Pf p = pff("col8");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = approvedCollection(p, p.student1(), "term", List.of(item), "GUARDIANS");
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(200);
		cap(p, "STUDENT_TEACHER");
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(get(collection(p, id), p.student1()).get("effectiveVisibility").asString()).isEqualTo("STUDENT_TEACHER");
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio/collections", p.guardian1()))).isEmpty();
		cap(p, "GUARDIANS");
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(200);
	}

	@Test
	void guardianLinksAreReadLiveForCollections() throws Exception {
		Pf p = pff("col9");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = approvedCollection(p, p.student1(), "term", List.of(item), "GUARDIANS");
		for (Persona nobody : List.of(p.restricted(), p.revoked(), p.pending(), p.guardian2(), p.otherGuardian())) {
			assertThat(statusOf(HttpMethod.GET, collection(p, id), nobody, null)).as(nobody.name()).isEqualTo(404);
		}
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ? and student_id = ?", p.guardian1().userId(), p.s1());
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		this.jdbc.update("update student_guardians set custody_restricted = false where guardian_id = ? and student_id = ?", p.guardian1().userId(), p.s1());
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(200);
		// a student who left the school loses the collection for the family at once
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where student_id = ?", p.s1());
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, collection(p, id), p.student1(), null)).isEqualTo(404);
	}

	@Test
	void anItemInACollectionKeepsItsOwnConsentGate() throws Exception {
		Pf p = pff("col10");
		// a photo that shows another child whose guardians never agreed: even the student's own guardians do not get the files
		UUID media = photo(p.student1(), p.schoolId());
		UUID item = id(create(p.student1(), p, photoBody("group", List.of(media), "mode", "SUBMIT", "visibility", "GUARDIANS", "taggedStudentIds", List.of(p.s2())), 201));
		grant(p.guardian1(), p.s1());
		grant(p.guardian2(), p.s2());
		post(p.item(item) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		UUID id = approvedCollection(p, p.student1(), "term", List.of(item), "GUARDIANS");
		assertThat(get(collection(p, id), p.guardian1()).get("items").get(0).get("mediaWithheld").asBoolean()).isFalse();
		withdraw(p.guardian2(), p.s2());
		JsonNode seen = get(collection(p, id), p.guardian1());
		assertThat(seen.get("items").get(0).get("mediaWithheld").asBoolean()).isTrue();
		assertThat(seen.get("items").get(0).get("media")).isEmpty();
		assertThat(mediaUrlStatus(p.guardian1(), media)).isEqualTo(404);
		// the student and the teachers still see the item with a warning
		assertThat(get(collection(p, id), p.student1()).get("items").get(0).get("mediaWithheld").asBoolean()).isTrue();
	}

	@Test
	void deletingACollectionNeverTouchesItsItems() throws Exception {
		Pf p = pff("col11");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID draft = draftCollection(p, p.student1(), "draft term", List.of(item));
		call(HttpMethod.DELETE, collection(p, draft), p.student1(), null, 204);
		assertThat(statusOf(HttpMethod.GET, collection(p, draft), p.student1(), null)).isEqualTo(404);
		assertThat(this.jdbc.queryForObject("select title is null from portfolio_collections where id = ?", Boolean.class, draft)).isTrue();
		assertThat(count("select count(*) from portfolio_collection_items where collection_id = ?", draft)).isZero();
		assertThat(count("select count(*) from portfolio_collection_approvals where collection_id = ? and action = 'DELETED'", draft)).isEqualTo(1);
		assertThat(status(item)).isEqualTo("APPROVED");
		// an approved collection: the student cannot delete it, a reviewer can
		UUID approved = approvedCollection(p, p.student1(), "term", List.of(item), "GUARDIANS");
		assertThat(code(call(HttpMethod.DELETE, collection(p, approved), p.student1(), null, 403))).isEqualTo("portfolio.delete_not_allowed");
		call(HttpMethod.DELETE, collection(p, approved), p.lead(), null, 204);
		assertThat(statusOf(HttpMethod.GET, collection(p, approved), p.guardian1(), null)).isEqualTo(404);
		assertThat(status(item)).isEqualTo("APPROVED");
		// a deleted item drops out of a collection without touching the others
		UUID other = approved(p, p.student1(), "other", "GUARDIANS");
		UUID keeps = draftCollection(p, p.student1(), "keeps", List.of(item, other));
		call(HttpMethod.POST, p.item(other) + "/archive", p.student1(), body(), 200);
		call(HttpMethod.DELETE, p.item(other), p.lead(), null, 204);
		assertThat(get(collection(p, keeps), p.student1()).get("items")).hasSize(1);
	}

	@Test
	void historyIsForTheStudentAndReviewersAndNeverRewritable() throws Exception {
		Pf p = pff("col12");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = approvedCollection(p, p.student1(), "term", List.of(item), "GUARDIANS");
		assertThat(get(collection(p, id) + "/history", p.student1()).get(0).get("action").asString()).isEqualTo("SUBMITTED");
		assertThat(get(collection(p, id) + "/history", p.lead())).hasSize(2);
		assertThat(code(call(HttpMethod.GET, collection(p, id) + "/history", p.guardian1(), null, 403))).isEqualTo("portfolio.history_not_allowed");
		assertThat(statusOf(HttpMethod.GET, collection(p, id) + "/history", p.student2(), null)).isEqualTo(404);
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update portfolio_collection_approvals set note = 'x' where collection_id = ?", id))
			.hasMessageContaining("append-only");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from portfolio_collection_approvals where collection_id = ?", id))
			.hasMessageContaining("append-only");
	}

	@Test
	void theReviewQueueListsSubmittedCollectionsOfTheClassForItsReviewersOnly() throws Exception {
		Pf p = pff("col13");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID first = id(post(collections(p), p.student1(), body("title", "first", "itemIds", List.of(item), "classId", p.classId()), 201));
		UUID second = id(post(collections(p), p.student1(), body("title", "second", "itemIds", List.of(item), "classId", p.classId()), 201));
		draftCollection(p, p.student1(), "draft", List.of(item));
		post(collection(p, first) + "/submit", p.student1(), null, 200);
		post(collection(p, second) + "/submit", p.student1(), null, 200);
		String queue = p.classApi() + "/portfolio/collections/review-queue";
		assertThat(ids(get(queue, p.lead()))).containsExactly(first.toString(), second.toString());
		assertThat(ids(get(queue, p.admin()))).hasSize(2);
		JsonNode page = get(queue + "?limit=1", p.co());
		assertThat(page.get("items")).hasSize(1);
		assertThat(ids(get(queue + "?limit=1&cursor=" + page.get("nextCursor").asString(), p.co()))).containsExactly(second.toString());
		assertThat(code(call(HttpMethod.GET, queue, p.student1(), null, 403))).isEqualTo("portfolio.review_not_allowed");
		assertThat(code(call(HttpMethod.GET, queue, p.assistant(), null, 403))).isEqualTo("portfolio.review_not_allowed");
		assertThat(statusOf(HttpMethod.GET, queue, p.otherTeacher(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, queue + "?cursor=garbage", p.lead(), null)).isEqualTo(400);
		// the student's list shows their own drafts, and the status filter works
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio/collections", p.student1()))).hasSize(3);
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio/collections?status=SUBMITTED", p.student1()))).hasSize(2);
		assertThat(statusOf(HttpMethod.GET, p.api() + "/students/" + p.s1() + "/portfolio/collections", p.student2(), null)).isEqualTo(404);
		// lists carry counts but not the items
		assertThat(get(p.api() + "/students/" + p.s1() + "/portfolio/collections", p.student1()).get("items").get(0).path("items").isMissingNode()).isTrue();
	}

	@Test
	void collectionsNeedAnActiveStudentWhoWritesAboutThemselves() throws Exception {
		Pf p = pff("col14");
		for (Persona nobody : List.of(p.lead(), p.guardian1(), p.admin(), p.studentB(), p.withdrawnStudent())) {
			int status = statusOf(HttpMethod.POST, collections(p), nobody, body("title", "x"));
			assertThat(status).as(nobody.name()).isIn(403, 404);
			assertThat(status).as(nobody.name()).isNotEqualTo(201);
		}
		// a teacher cannot edit a student's collection and a student cannot edit another's
		UUID id = draftCollection(p, p.student1(), "mine", List.of());
		assertThat(statusOf(HttpMethod.PATCH, collection(p, id), p.student2(), body("title", "stolen"))).isEqualTo(404);
		assertThat(this.jdbc.queryForObject("select title from portfolio_collections where id = ?", String.class, id)).isEqualTo("mine");
	}

}
