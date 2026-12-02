package com.nemaz.school.tutors;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M25 step 3: the same review covers the listing text and photo before the first listing (PENDING_REVIEW to LISTED). Nobody is
 * listed without verification, a decision names the revision it read, and a change after approval goes back to review.
 */
@IntegrationTest
class TutorListingReviewTest extends TutorTestSupport {

	private static final String SUBMIT = TUTORS + "/me/listing/submit";

	private static final String QUEUE = REVIEW + "/listing-reviews";

	private int decide(Persona reviewer, UUID tutor, String decision, String reason, int revision, int status) throws Exception {
		JsonNode body = call(HttpMethod.POST, REVIEW + "/" + tutor + "/listing/decision", reviewer,
				(reason == null) ? map("decision", decision, "contentRev", revision) : map("decision", decision, "reasonCode", reason, "contentRev", revision), status);
		return (body == null) ? 0 : 1;
	}

	private int revision(Persona tutor) throws Exception {
		return call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("contentRev").asInt();
	}

	@Test
	void aTutorWhoIsNotVerifiedCannotListAndAnIncompleteListingIsRefused() throws Exception {
		Persona tutor = tutor("list-unverified");
		assertThat(code(call(HttpMethod.POST, SUBMIT, tutor, null, 409))).isEqualTo("tutor.not_verified");
		Submitted pending = submitted("list-pending");
		assertThat(code(call(HttpMethod.POST, SUBMIT, pending.tutor(), null, 409))).isEqualTo("tutor.not_verified");
		// verified, but no text yet
		Persona bare = adult("list-bare");
		call(HttpMethod.POST, TUTORS + "/me", bare, map("countryCode", COUNTRY, "adultConfirmed", true), 201);
		attach(bare, "NATIONAL_ID", readyDocument(bare), 200);
		UUID request = id(call(HttpMethod.POST, TUTORS + "/me/verification/submit", bare, null, 200), "requestId");
		Persona reviewer = reviewer("list-bare-reviewer");
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, map("decision", "VERIFY"), 200);
		assertThat(code(call(HttpMethod.POST, SUBMIT, bare, null, 409))).isEqualTo("tutor.listing_incomplete");
	}

	@Test
	void aReviewerApprovesTheTextAndPhotoOfOneRevisionAndTheTutorIsListed() throws Exception {
		Submitted s = verified("list-approve");
		Persona reviewer = reviewer("list-approve-reviewer");
		JsonNode submitted = call(HttpMethod.POST, SUBMIT, s.tutor(), null, 200);
		assertThat(submitted.get("listingStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(code(call(HttpMethod.POST, SUBMIT, s.tutor(), null, 409))).isEqualTo("tutor.listing_already_submitted");
		call(HttpMethod.PUT, TUTORS + "/me/subjects", s.tutor(), map("subjects", List.of("Maths", "Physics")), 200);
		JsonNode queue = call(HttpMethod.GET, QUEUE + "?limit=100", reviewer, null, 200);
		JsonNode item = null;
		for (JsonNode candidate : queue.get("items")) {
			if (candidate.get("tutorId").asString().equals(s.tutor().userId().toString())) {
				item = candidate;
			}
		}
		assertThat(item).isNotNull();
		assertThat(item.get("headline").asString()).isEqualTo("Maths for everyone");
		assertThat(item.get("subjects")).hasSize(2);
		assertThat(item.get("verificationStatus").asString()).isEqualTo("VERIFIED");
		int rev = item.get("contentRev").asInt();
		// a decision on an older revision is refused: the tutor changed the text meanwhile
		call(HttpMethod.PATCH, TUTORS + "/me", s.tutor(), map("headline", "Maths and physics"), 200);
		assertThat(code(call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/listing/decision", reviewer, map("decision", "APPROVE", "contentRev", rev), 409)))
			.isEqualTo("tutor.listing_changed");
		decide(reviewer, s.tutor().userId(), "APPROVE", null, revision(s.tutor()), 204);
		JsonNode mine = call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200);
		assertThat(mine.get("listingStatus").asString()).isEqualTo("LISTED");
		assertThat(absent(mine, "listedAt")).isFalse();
		assertThat(this.jdbc.queryForObject("select listing_approved_rev = listing_content_rev from tutor_profiles where user_id = ?", Boolean.class, s.tutor().userId())).isTrue();
		assertThat(code(call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/listing/decision", reviewer, map("decision", "APPROVE", "contentRev", rev + 1), 409)))
			.isEqualTo("tutor.listing_not_pending");
		// a change of the text or photo after approval goes back to review (the first listing date stays)
		JsonNode changed = call(HttpMethod.PATCH, TUTORS + "/me", s.tutor(), map("bio", "A new description of my lessons."), 200);
		assertThat(changed.get("listingStatus").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(absent(changed, "listedAt")).isFalse();
		// the years of experience are not part of the review text
		decide(reviewer, s.tutor().userId(), "APPROVE", null, revision(s.tutor()), 204);
		assertThat(call(HttpMethod.PATCH, TUTORS + "/me", s.tutor(), map("yearsExperience", 9), 200).get("listingStatus").asString()).isEqualTo("LISTED");
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = 'TUTOR_LISTING_REVIEWED'", Integer.class,
				s.tutor().userId())).isEqualTo(2);
	}

	@Test
	void aRejectionNeedsAReasonCodeAndSendsTheListingBackToDraft() throws Exception {
		Submitted s = verified("list-reject");
		Persona reviewer = reviewer("list-reject-reviewer");
		call(HttpMethod.POST, SUBMIT, s.tutor(), null, 200);
		int rev = revision(s.tutor());
		call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/listing/decision", reviewer, map("decision", "REJECT", "contentRev", rev), 400);
		decide(reviewer, s.tutor().userId(), "REJECT", "NOT_ACCEPTED", rev, 204);
		JsonNode mine = call(HttpMethod.GET, TUTORS + "/me", s.tutor(), null, 200);
		assertThat(mine.get("listingStatus").asString()).isEqualTo("DRAFT");
		assertThat(mine.get("listingReasonCode").asString()).isEqualTo("NOT_ACCEPTED");
		assertThat(absent(mine, "listedAt")).isTrue();
		// after a rewrite the tutor submits again, and the old reason is gone
		call(HttpMethod.PATCH, TUTORS + "/me", s.tutor(), map("bio", "A better description."), 200);
		JsonNode again = call(HttpMethod.POST, SUBMIT, s.tutor(), null, 200);
		assertThat(absent(again, "listingReasonCode")).isTrue();
	}

	@Test
	void aTutorWhoLeftVerificationIsNotApprovedForListing() throws Exception {
		Submitted s = verified("list-lapsed");
		Persona reviewer = reviewer("list-lapsed-reviewer");
		call(HttpMethod.POST, SUBMIT, s.tutor(), null, 200);
		int rev = revision(s.tutor());
		// a change of qualification sends the verified tutor back to review: the listing cannot be approved meanwhile
		call(HttpMethod.POST, TUTORS + "/me/qualifications", s.tutor(), map("type", "CERTIFICATE", "title", "Another"), 201);
		assertThat(code(call(HttpMethod.POST, REVIEW + "/" + s.tutor().userId() + "/listing/decision", reviewer, map("decision", "APPROVE", "contentRev", rev), 409)))
			.isEqualTo("tutor.not_verified");
	}

}
