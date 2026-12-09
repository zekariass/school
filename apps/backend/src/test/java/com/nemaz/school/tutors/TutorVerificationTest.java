package com.nemaz.school.tutors;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * M25 verification: the state machine of a request (draft, review, asked for more, verified, rejected), documents that must be
 * READY, the return to review of a verified tutor who changes a qualification or a document, suspension, and who may decide.
 */
@IntegrationTest
class TutorVerificationTest extends TutorTestSupport {

	private static final String VERIFICATION = TUTORS + "/me/verification";

	private String requests(UUID id) {
		return REVIEW + "/verification-requests/" + id;
	}

	private JsonNode decide(Persona reviewer, UUID request, String decision, String reason, int status) throws Exception {
		return call(HttpMethod.POST, requests(request) + "/decision", reviewer, (reason == null) ? map("decision", decision) : map("decision", decision, "reasonCode", reason), status);
	}

	private void acceptDocument(Persona reviewer, UUID request) throws Exception {
		call(HttpMethod.PUT, requests(request) + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
	}

	// --- the tutor's side -------------------------------------------------------------------------------------------

	@Test
	void theViewListsTheCountrysRequirementsAndWhatIsLeftToDo() throws Exception {
		Persona tutor = tutor("view-tutor");
		JsonNode view = call(HttpMethod.GET, VERIFICATION, tutor, null, 200);
		assertThat(view.get("profileStatus").asString()).isEqualTo("UNVERIFIED");
		assertThat(absent(view, "requestStatus")).isTrue();
		assertThat(view.get("requirements").findValuesAsString("code")).containsExactly("NATIONAL_ID", "POLICE_CLEARANCE");
		assertThat(view.get("requirements").get(0).get("mandatory").asBoolean()).isTrue();
		assertThat(view.get("requirements").get(0).get("name").asString()).isEqualTo("National ID or passport");
		// the names follow the language of the app that asks, not the account's stored preference
		var amharic = this.mvc.perform(request(HttpMethod.GET, VERIFICATION).header("Accept-Language", "am").with(tutor.bearer()))
			.andReturn()
			.getResponse();
		assertThat(this.json.readTree(amharic.getContentAsString()).get("requirements").get(0).get("name").asString())
			.isEqualTo("ብሔራዊ መታወቂያ ወይም ፓስፖርት");
		assertThat(view.get("canSubmit").asBoolean()).isFalse();
		attach(tutor, "NATIONAL_ID", readyDocument(tutor), 200);
		view = call(HttpMethod.GET, VERIFICATION, tutor, null, 200);
		assertThat(view.get("requestStatus").asString()).isEqualTo("DRAFT");
		assertThat(view.get("canSubmit").asBoolean()).isTrue();
		assertThat(view.get("requirements").get(0).get("document").get("status").asString()).isEqualTo("PENDING");
	}

	@Test
	void aSubmissionNeedsTheMandatoryDocumentAndFilesThatAreNotReadyNeverAttach() throws Exception {
		Persona tutor = tutor("submit-tutor");
		assertThat(code(call(HttpMethod.POST, VERIFICATION + "/submit", tutor, null, 409))).isEqualTo("tutor.nothing_to_submit");
		attach(tutor, "POLICE_CLEARANCE", readyDocument(tutor), 200);
		assertThat(code(call(HttpMethod.POST, VERIFICATION + "/submit", tutor, null, 409))).isEqualTo("tutor.documents_missing");
		// a file still being checked for malware, a quarantined one and one that is still uploading never attach
		assertThat(code(attach(tutor, "NATIONAL_ID", document(tutor, "SCANNING"), 409))).isEqualTo("media.scan_pending");
		assertThat(code(attach(tutor, "NATIONAL_ID", document(tutor, "QUARANTINED"), 409))).isEqualTo("media.quarantined");
		assertThat(code(attach(tutor, "NATIONAL_ID", document(tutor, "PENDING_UPLOAD"), 409))).isEqualTo("media.not_ready");
		assertThat(code(attach(tutor, "NATIONAL_ID", UUID.randomUUID(), 404))).isEqualTo("media.not_found");
		assertThat(code(attach(tutor, "NO_SUCH_REQUIREMENT", readyDocument(tutor), 404))).isEqualTo("tutor.requirement_not_found");
		UUID id = readyDocument(tutor);
		attach(tutor, "NATIONAL_ID", id, 200);
		// the same file is not the document of two requirements
		assertThat(code(attach(tutor, "POLICE_CLEARANCE", id, 409))).isEqualTo("tutor.document_in_use");
		JsonNode view = call(HttpMethod.POST, VERIFICATION + "/submit", tutor, null, 200);
		assertThat(view.get("requestStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(view.get("profileStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(view.get("canEditDocuments").asBoolean()).isFalse();
		// locked while it waits
		assertThat(code(attach(tutor, "NATIONAL_ID", readyDocument(tutor), 409))).isEqualTo("tutor.request_locked");
		assertThat(code(call(HttpMethod.DELETE, VERIFICATION + "/documents/NATIONAL_ID", tutor, null, 409))).isEqualTo("tutor.request_locked");
		assertThat(code(call(HttpMethod.POST, VERIFICATION + "/submit", tutor, null, 409))).isEqualTo("tutor.nothing_to_submit");
	}

	@Test
	void anotherTutorsFileIsInvisibleAndADocumentOfOtherPurposeIsRefused() throws Exception {
		Persona tutor = tutor("scope-tutor");
		Persona other = tutor("scope-other");
		assertThat(code(attach(tutor, "NATIONAL_ID", readyDocument(other), 404))).isEqualTo("media.not_found");
		UUID avatar = com.nemaz.school.common.id.Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status)
				values (?, ?, 'AVATAR', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, 'READY')""", avatar, tutor.userId(), tutor.userId(),
				"users/" + tutor.userId() + "/avatar/" + avatar + "/original");
		assertThat(code(attach(tutor, "NATIONAL_ID", avatar, 400))).isEqualTo("media.purpose_mismatch");
	}

	// --- the review ---------------------------------------------------------------------------------------------------

	@Test
	void aRequestIsVerifiedOnlyWithEveryMandatoryDocumentAccepted() throws Exception {
		Submitted s = submitted("verify-tutor");
		Persona reviewer = reviewer("verify-reviewer");
		assertThat(code(decide(reviewer, s.requestId(), "VERIFY", null, 409))).isEqualTo("tutor.documents_not_accepted");
		call(HttpMethod.PUT, requests(s.requestId()) + "/documents/NATIONAL_ID", reviewer, map("decision", "REJECTED"), 400);
		call(HttpMethod.PUT, requests(s.requestId()) + "/documents/NATIONAL_ID", reviewer, map("decision", "REJECTED", "reasonCode", "UNREADABLE"), 200);
		assertThat(code(decide(reviewer, s.requestId(), "VERIFY", null, 409))).isEqualTo("tutor.documents_not_accepted");
		acceptDocument(reviewer, s.requestId());
		JsonNode done = decide(reviewer, s.requestId(), "VERIFY", null, 200);
		assertThat(done.get("status").asString()).isEqualTo("VERIFIED");
		assertThat(done.get("profileStatus").asString()).isEqualTo("VERIFIED");
		JsonNode mine = call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200);
		assertThat(mine.get("verificationStatus").asString()).isEqualTo("VERIFIED");
		assertThat(absent(mine, "verifiedAt")).isFalse();
		// decided requests cannot be decided again
		assertThat(code(decide(reviewer, s.requestId(), "REJECT", "OTHER", 409))).isEqualTo("tutor.request_not_pending");
		call(HttpMethod.PUT, requests(s.requestId()) + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 409);
	}

	@Test
	void askingForMoreInformationLetsTheTutorReplaceWhatWasRejectedAndSubmitAgain() throws Exception {
		Submitted s = submitted("needs-info-tutor");
		Persona reviewer = reviewer("needs-info-reviewer");
		call(HttpMethod.PUT, requests(s.requestId()) + "/documents/NATIONAL_ID", reviewer, map("decision", "REJECTED", "reasonCode", "UNREADABLE"), 200);
		assertThat(code(decide(reviewer, s.requestId(), "NEEDS_INFO", null, 400))).isEqualTo("tutor.reason_required");
		decide(reviewer, s.requestId(), "NEEDS_INFO", "UNREADABLE", 200);
		JsonNode view = call(HttpMethod.GET, VERIFICATION, s.tutor(), null, 200);
		assertThat(view.get("requestStatus").asString()).isEqualTo("NEEDS_INFO");
		assertThat(view.get("reasonCode").asString()).isEqualTo("UNREADABLE");
		assertThat(view.get("profileStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(view.get("requirements").get(0).get("document").get("status").asString()).isEqualTo("REJECTED");
		assertThat(view.get("requirements").get(0).get("document").get("reasonCode").asString()).isEqualTo("UNREADABLE");
		assertThat(view.get("canSubmit").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.POST, VERIFICATION + "/submit", s.tutor(), null, 409))).isEqualTo("tutor.documents_rejected");
		// the tutor never sees what the reviewer wrote
		assertThat(view.toString()).doesNotContain("reviewer").doesNotContain("note");
		UUID replacement = readyDocument(s.tutor());
		attach(s.tutor(), "NATIONAL_ID", replacement, 200);
		JsonNode again = call(HttpMethod.POST, VERIFICATION + "/submit", s.tutor(), null, 200);
		assertThat(again.get("requestStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(absent(again, "reasonCode")).isTrue();
		// the replaced file is released: it belongs to nothing any more
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, s.media())).isEqualTo("DELETED");
		acceptDocument(reviewer, s.requestId());
		decide(reviewer, s.requestId(), "VERIFY", null, 200);
	}

	@Test
	void aRejectionIsFinalForTheRequestButTheTutorMayStartANewOne() throws Exception {
		Submitted s = submitted("reject-tutor");
		Persona reviewer = reviewer("reject-reviewer");
		decide(reviewer, s.requestId(), "REJECT", "NOT_ELIGIBLE", 200);
		JsonNode mine = call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200);
		assertThat(mine.get("verificationStatus").asString()).isEqualTo("REJECTED");
		JsonNode view = call(HttpMethod.GET, VERIFICATION, s.tutor(), null, 200);
		assertThat(view.get("requestStatus").asString()).isEqualTo("REJECTED");
		assertThat(view.get("reasonCode").asString()).isEqualTo("NOT_ELIGIBLE");
		// a rejected tutor cannot list
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/listing/submit", s.tutor(), null, 409))).isEqualTo("tutor.not_verified");
		// a new request starts with a new draft
		UUID fresh = readyDocument(s.tutor());
		JsonNode draft = attach(s.tutor(), "NATIONAL_ID", fresh, 200);
		assertThat(draft.get("requestStatus").asString()).isEqualTo("DRAFT");
		assertThat(id(draft, "requestId")).isNotEqualTo(s.requestId());
		JsonNode submitted = call(HttpMethod.POST, VERIFICATION + "/submit", s.tutor(), null, 200);
		assertThat(submitted.get("profileStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_verification_requests where tutor_id = ?", Integer.class, s.tutor().userId())).isEqualTo(2);
	}

	@Test
	void aTutorHasOneOpenRequestAtATimeAndAReviewerNeverReviewsThemself() throws Exception {
		Submitted s = submitted("open-tutor");
		assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> this.jdbc.update(
				"insert into tutor_verification_requests (id, tutor_id, country_code) values (?, ?, 'ET')", com.nemaz.school.common.id.Ids.newId(),
				s.tutor().userId()))).hasMessageContaining("ux_tutor_verification_open");
		// a reviewer who is a tutor cannot decide on their own request, nor suspend themself
		Persona both = this.personas.platformModerator("both-tutor-and-reviewer");
		call(HttpMethod.POST, TUTORS + "/me", both, map("countryCode", COUNTRY, "adultConfirmed", true), 201);
		attach(both, "NATIONAL_ID", readyDocument(both), 200);
		UUID own = id(call(HttpMethod.POST, VERIFICATION + "/submit", both, null, 200), "requestId");
		assertThat(code(call(HttpMethod.GET, requests(own), both, null, 403))).isEqualTo("tutor.review_own");
		assertThat(code(decide(both, own, "VERIFY", null, 403))).isEqualTo("tutor.review_own");
		assertThat(code(call(HttpMethod.POST, REVIEW + "/" + both.userId() + "/suspend", both, map("reasonCode", "OTHER"), 403))).isEqualTo("tutor.review_own");
		// a draft is not for reviewers
		Persona draftTutor = tutor("draft-tutor");
		attach(draftTutor, "NATIONAL_ID", readyDocument(draftTutor), 200);
		UUID draft = id(call(HttpMethod.GET, VERIFICATION, draftTutor, null, 200), "requestId");
		assertThat(code(call(HttpMethod.GET, requests(draft), reviewer("draft-reviewer"), null, 404))).isEqualTo("tutor.request_not_found");
	}

	@Test
	void theQueueListsSubmittedRequestsOldestFirstAndPagesByKeyset() throws Exception {
		Persona reviewer = reviewer("queue-reviewer");
		Submitted first = submitted("queue-a");
		Submitted second = submitted("queue-b");
		Submitted third = submitted("queue-c");
		this.jdbc.update("update tutor_verification_requests set submitted_at = now() - interval '3 hours' where id = ?", first.requestId());
		this.jdbc.update("update tutor_verification_requests set submitted_at = now() - interval '2 hours' where id = ?", second.requestId());
		this.jdbc.update("update tutor_verification_requests set submitted_at = now() - interval '1 hours' where id = ?", third.requestId());
		JsonNode page = call(HttpMethod.GET, REVIEW + "/verification-requests?limit=2", reviewer, null, 200);
		List<String> ids = page.get("items").findValuesAsString("requestId");
		assertThat(ids).hasSize(2);
		assertThat(ids.get(0)).isEqualTo(first.requestId().toString());
		assertThat(ids.get(1)).isEqualTo(second.requestId().toString());
		JsonNode next = call(HttpMethod.GET, REVIEW + "/verification-requests?limit=2&cursor=" + page.get("nextCursor").asString(), reviewer, null, 200);
		assertThat(next.get("items").findValuesAsString("requestId")).contains(third.requestId().toString()).doesNotContain(first.requestId().toString());
		call(HttpMethod.GET, REVIEW + "/verification-requests?status=DRAFT", reviewer, null, 400);
		call(HttpMethod.GET, REVIEW + "/verification-requests?cursor=garbage", reviewer, null, 400);
		JsonNode none = call(HttpMethod.GET, REVIEW + "/verification-requests?status=REJECTED&limit=100", reviewer, null, 200);
		assertThat(none.get("items").findValuesAsString("requestId")).doesNotContain(first.requestId().toString());
	}

	@Test
	void theReviewerSeesTheTutorsDocumentsAndQualificationsAndDecidesEachOne() throws Exception {
		Persona tutor = tutor("detail-tutor");
		UUID doc = readyDocument(tutor);
		UUID certificate = readyDocument(tutor);
		call(HttpMethod.POST, TUTORS + "/me/qualifications", tutor, map("type", "DEGREE", "title", "BSc", "documentMediaId", certificate), 201);
		attach(tutor, "NATIONAL_ID", doc, 200);
		UUID request = id(call(HttpMethod.POST, VERIFICATION + "/submit", tutor, null, 200), "requestId");
		Persona reviewer = reviewer("detail-reviewer");
		JsonNode detail = call(HttpMethod.GET, requests(request), reviewer, null, 200);
		assertThat(detail.get("documents")).hasSize(1);
		assertThat(detail.get("documents").get(0).get("requirementCode").asString()).isEqualTo("NATIONAL_ID");
		assertThat(detail.get("documents").get(0).get("mimeType").asString()).isEqualTo("application/pdf");
		assertThat(detail.get("maskedPhone").asString()).contains("****");
		assertThat(detail.toString()).doesNotContain(this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, tutor.userId()));
		UUID qualification = id(detail.get("qualifications").get(0), "id");
		call(HttpMethod.PUT, requests(request) + "/qualifications/" + qualification, reviewer, map("decision", "REJECTED"), 400);
		call(HttpMethod.PUT, requests(request) + "/qualifications/" + qualification, reviewer, map("decision", "REJECTED", "reasonCode", "MISMATCH"), 200);
		JsonNode seen = call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200);
		assertThat(seen.get("qualifications").get(0).get("status").asString()).isEqualTo("REJECTED");
		assertThat(seen.get("qualifications").get(0).get("reasonCode").asString()).isEqualTo("MISMATCH");
		call(HttpMethod.PUT, requests(request) + "/qualifications/" + UUID.randomUUID(), reviewer, map("decision", "ACCEPTED"), 404);
		call(HttpMethod.PUT, requests(request) + "/documents/POLICE_CLEARANCE", reviewer, map("decision", "ACCEPTED"), 404);
		// every read of the request is audited without its content
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutor.review.read' and actor_user_id = ? and target_id = ?", Integer.class,
				reviewer.userId(), request)).isEqualTo(1);
	}

	// --- a change of identity or qualification -------------------------------------------------------------------

	@Test
	void aVerifiedTutorWhoChangesAQualificationOrADocumentGoesBackToReview() throws Exception {
		Submitted s = verified("change-tutor");
		Persona reviewer = reviewer("change-reviewer");
		JsonNode added = call(HttpMethod.POST, TUTORS + "/me/qualifications", s.tutor(), map("type", "CERTIFICATE", "title", "New certificate"), 201);
		assertThat(added.get("returnedToReview").asBoolean()).isTrue();
		assertThat(added.get("verificationStatus").asString()).isEqualTo("PENDING_REVIEW");
		JsonNode view = call(HttpMethod.GET, VERIFICATION, s.tutor(), null, 200);
		assertThat(view.get("requestStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(view.get("origin").asString()).isEqualTo("CHANGE");
		// the earlier accepted document came along
		assertThat(view.get("requirements").get(0).get("document").get("status").asString()).isEqualTo("ACCEPTED");
		UUID request = id(view, "requestId");
		assertThat(call(HttpMethod.GET, requests(request), reviewer, null, 200).get("origin").asString()).isEqualTo("CHANGE");
		decide(reviewer, request, "VERIFY", null, 200);
		assertThat(call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200).get("verificationStatus").asString()).isEqualTo("VERIFIED");
		// replacing the identity document does the same, and the new file waits as PENDING
		JsonNode replaced = attach(s.tutor(), "NATIONAL_ID", readyDocument(s.tutor()), 200);
		assertThat(replaced.get("profileStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(replaced.get("origin").asString()).isEqualTo("CHANGE");
		assertThat(replaced.get("requirements").get(0).get("document").get("status").asString()).isEqualTo("PENDING");
		// removing a qualification of a tutor who is already waiting changes nothing about the state
		UUID qualification = id(call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200).get("qualifications").get(0), "id");
		JsonNode waiting = call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200);
		assertThat(waiting.get("verificationStatus").asString()).isEqualTo("PENDING_REVIEW");
		call(HttpMethod.DELETE, TUTORS + "/me/qualifications/" + qualification, s.tutor(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_verification_requests where tutor_id = ? and status in ('PENDING_REVIEW')", Integer.class,
				s.tutor().userId())).isEqualTo(1);
	}

	// --- suspension -----------------------------------------------------------------------------------------------

	@Test
	void aSuspendedTutorIsLockedOutAndReinstatedToWhatTheLastReviewSaid() throws Exception {
		Submitted s = verified("suspend-tutor");
		Persona reviewer = reviewer("suspend-reviewer");
		call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 204);
		assertThat(call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200).get("verificationStatus").asString()).isEqualTo("SUSPENDED");
		assertThat(code(call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 409))).isEqualTo("tutor.already_suspended");
		assertThat(code(attach(s.tutor(), "NATIONAL_ID", readyDocument(s.tutor()), 403))).isEqualTo("tutor.suspended");
		call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/suspend", reviewer, map(), 400);
		call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/reinstate", reviewer, null, 204);
		assertThat(call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200).get("verificationStatus").asString()).isEqualTo("VERIFIED");
		assertThat(code(call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/reinstate", reviewer, null, 409))).isEqualTo("tutor.not_suspended");
		// a tutor who was never verified is reinstated to UNVERIFIED
		Persona fresh = tutor("suspend-fresh");
		call(HttpMethod.POST, REVIEW + "/" + fresh.userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 204);
		call(HttpMethod.POST, REVIEW + "/" + fresh.userId() + "/reinstate", reviewer, null, 204);
		assertThat(profileColumn(fresh, "verification_status")).isEqualTo("UNVERIFIED");
		call(HttpMethod.POST, REVIEW + "/" + UUID.randomUUID() + "/suspend", reviewer, map("reasonCode", "OTHER"), 404);
	}

	// --- notifications --------------------------------------------------------------------------------------------

	@Test
	void theTutorIsToldThatSomethingChangedAndNeverWhatOrWhy() throws Exception {
		Submitted s = submitted("notify-tutor");
		Persona reviewer = reviewer("notify-reviewer");
		decide(reviewer, s.requestId(), "NEEDS_INFO", "UNREADABLE", 200);
		List<String> texts = this.jdbc.queryForList("select title || ' ' || body from notifications where user_id = ? and type_code = 'TUTOR_VERIFICATION_UPDATED'", String.class,
				s.tutor().userId());
		assertThat(texts).hasSize(1);
		assertThat(texts.get(0)).doesNotContain("UNREADABLE").doesNotContain("unreadable").doesNotContain("NEEDS_INFO").doesNotContain(reviewer.name());
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = 'TUTOR_VERIFICATION_UPDATED'", Integer.class,
				reviewer.userId())).isZero();
	}

}
