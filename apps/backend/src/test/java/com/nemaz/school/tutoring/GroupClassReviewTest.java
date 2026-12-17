package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * D67, the review of a group class on its own: a new or changed class waits PENDING_REVIEW and is hidden from the search and the tutor's
 * profile until a reviewer approves <b>that class</b>; the tutor's listing stays LISTED and visible; weekly times already running (and the
 * families in them) continue; a rejection returns the class to its draft with a reason code; the decision names the revision the reviewer
 * read; nobody reviews their own class; an approval needs the tutor in good standing; the tutor is told by one generic notification.
 */
@IntegrationTest
class GroupClassReviewTest extends GroupTestSupport {

	private static final String CLASSES_OF_TUTOR = TEACHING + "/group-classes";

	private UUID draftClass(Tutor tutor, String title) throws Exception {
		JsonNode created = call(HttpMethod.POST, CLASSES_OF_TUTOR, tutor.persona(), map("title", title, "description", "Weekly practice in a small group",
				"subjectId", subjectOf(tutor), "ageGroups", List.of("LOWER_SECONDARY"), "mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000,
				"sessionMinutes", 60, "minLearners", 1, "maxLearners", 4), 201);
		assertThat(created.get("status").asString()).isEqualTo("DRAFT");
		return id(created);
	}

	private JsonNode queueItem(Persona reviewer, UUID classId) throws Exception {
		String cursor = null;
		do {
			JsonNode page = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-class-reviews?limit=100" + ((cursor == null) ? "" : "&cursor=" + cursor), reviewer, null, 200);
			for (JsonNode i : page.get("items")) {
				if (i.get("classId").asString().equals(classId.toString())) {
					return i;
				}
			}
			cursor = page.path("nextCursor").isNull() ? null : page.path("nextCursor").asString(null);
		}
		while (cursor != null);
		return null;
	}

	private JsonNode decide(Persona reviewer, UUID classId, Object body, int status) throws Exception {
		return call(HttpMethod.POST, PLATFORM_GROUPS + "/group-classes/" + classId + "/review", reviewer, body, status);
	}

	private String listing(Tutor tutor) {
		return this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.id());
	}

	private String classStatus(UUID classId) {
		return this.jdbc.queryForObject("select status from tutoring_group_classes where id = ?", String.class, classId);
	}

	private boolean inSearch(Persona family, UUID classId) throws Exception {
		for (JsonNode c : call(HttpMethod.GET, CLASSES + "?limit=50", family, null, 200).get("items")) {
			if (c.get("id").asString().equals(classId.toString())) {
				return true;
			}
		}
		return false;
	}

	@Test
	void aNewClassWaitsOnItsOwnAndTheTutorStaysListed() throws Exception {
		Tutor tutor = tutor("clsrev-new-tutor");
		Persona family = adult("clsrev-new-family");
		Persona reviewer = admin("clsrev-new-reviewer");
		UUID classId = draftClass(tutor, "Chess club");
		call(HttpMethod.POST, CLASSES_OF_TUTOR + "/" + classId + "/submit", tutor.persona(), null, 200);
		// only the class waits; the listing is untouched and the tutor's profile is still found
		assertThat(classStatus(classId)).isEqualTo("PENDING_REVIEW");
		assertThat(listing(tutor)).isEqualTo("LISTED");
		call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), family, null, 200);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_profiles where listing_status = 'PENDING_REVIEW' and user_id = ?", Integer.class, tutor.id()))
			.isZero();
		// the queue lists the class with its words; the listing queue does not carry classes any more
		JsonNode item = queueItem(reviewer, classId);
		assertThat(item).isNotNull();
		assertThat(item.get("title").asString()).isEqualTo("Chess club");
		assertThat(item.get("description").asString()).isEqualTo("Weekly practice in a small group");
		assertThat(item.get("tutorId").asString()).isEqualTo(tutor.id().toString());
		assertThat(item.get("everApproved").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, "/api/v1/platform/tutors/listing-reviews?limit=100", reviewer, null, 200).toString()).doesNotContain("otherContent");
		assertThat(call(HttpMethod.GET, CLASSES_OF_TUTOR + "/" + classId, tutor.persona(), null, 200).get("everApproved").asBoolean()).isFalse();
		// approval publishes it and the tutor is told once, in generic words
		decide(reviewer, classId, map("decision", "APPROVE", "contentRev", item.get("contentRev").asInt()), 204);
		assertThat(classStatus(classId)).isEqualTo("PUBLISHED");
		assertThat(this.jdbc.queryForObject("select approved_rev = content_rev from tutoring_group_classes where id = ?", Boolean.class, classId)).isTrue();
		assertThat(notices(tutor.id(), "TUTORING_GROUP_CLASS_REVIEWED")).isEqualTo(1);
		assertThat(queueItem(reviewer, classId)).isNull();
		// a second decision is refused: the class does not wait any more
		assertThat(code(decide(reviewer, classId, map("decision", "APPROVE", "contentRev", item.get("contentRev").asInt()), 409))).isEqualTo("tutoring.group_class_not_pending");
		publishedSection(tutor, classId, 6, 9, 2, null);
		assertThat(inSearch(family, classId)).isTrue();
	}

	@Test
	void aChangedClassIsHiddenUntilApprovedWhileTheTutorAndRunningTimesContinue() throws Exception {
		Tutor tutor = tutor("clsrev-change-tutor");
		Persona family = adult("clsrev-change-family");
		Persona reviewer = admin("clsrev-change-reviewer");
		UUID classId = publishedClass(tutor, "Physics lab", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 6, 9, 3, null);
		UUID enrolment = enrolled(family, learner(family, "Firstborn"), section);
		assertThat(inSearch(family, classId)).isTrue();
		// the tutor changes the words: the class (not the listing) goes back to review
		JsonNode changed = call(HttpMethod.PATCH, CLASSES_OF_TUTOR + "/" + classId, tutor.persona(), map("title", "Physics club"), 200);
		assertThat(changed.get("status").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(changed.get("everApproved").asBoolean()).isTrue();
		assertThat(listing(tutor)).isEqualTo("LISTED");
		assertThat(inSearch(family, classId)).isFalse();
		assertThat(code(call(HttpMethod.GET, CLASSES + "/" + classId, family, null, 404))).isEqualTo("tutoring.group_class_not_found");
		JsonNode profile = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), family, null, 200);
		assertThat(profile.path("groupClasses").toString()).doesNotContain(classId.toString());
		// the running time and the family's seat go on
		assertThat(sectionStatus(section)).isIn("OPEN", "MIN_REACHED", "FULL");
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CONFIRMED");
		// a change of the numbers only does not send a published class back (it is not reviewed text)
		UUID other = publishedClass(tutor, "Quiet class", 1, 4, 40_000);
		call(HttpMethod.PATCH, CLASSES_OF_TUTOR + "/" + other, tutor.persona(), map("maxLearners", 5), 200);
		assertThat(classStatus(other)).isEqualTo("PUBLISHED");
		// the reviewer sees the class as a change of an approved one; the old revision is refused, the new one approves
		JsonNode item = queueItem(reviewer, classId);
		assertThat(item.get("title").asString()).isEqualTo("Physics club");
		assertThat(item.get("everApproved").asBoolean()).isTrue();
		call(HttpMethod.PATCH, CLASSES_OF_TUTOR + "/" + classId, tutor.persona(), map("description", "Now with experiments"), 200);
		assertThat(code(decide(reviewer, classId, map("decision", "APPROVE", "contentRev", item.get("contentRev").asInt()), 409))).isEqualTo("tutoring.group_class_changed");
		assertThat(classStatus(classId)).isEqualTo("PENDING_REVIEW");
		JsonNode again = queueItem(reviewer, classId);
		assertThat(again.get("contentRev").asInt()).isGreaterThan(item.get("contentRev").asInt());
		decide(reviewer, classId, map("decision", "APPROVE", "contentRev", again.get("contentRev").asInt()), 204);
		assertThat(classStatus(classId)).isEqualTo("PUBLISHED");
		assertThat(inSearch(family, classId)).isTrue();
	}

	@Test
	void aRejectedClassReturnsToItsDraftWithAReasonCodeAndRunningTimesContinue() throws Exception {
		Tutor tutor = tutor("clsrev-reject-tutor");
		Persona family = adult("clsrev-reject-family");
		Persona reviewer = admin("clsrev-reject-reviewer");
		UUID classId = publishedClass(tutor, "Drawing", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 6, 9, 2, null);
		UUID enrolment = enrolled(family, learner(family, "Painter"), section);
		call(HttpMethod.PATCH, CLASSES_OF_TUTOR + "/" + classId, tutor.persona(), map("title", "Drawing for all"), 200);
		JsonNode item = queueItem(reviewer, classId);
		// a rejection needs a reason code
		assertThat(code(decide(reviewer, classId, map("decision", "REJECT", "contentRev", item.get("contentRev").asInt()), 400))).isEqualTo("tutor.reason_required");
		assertThat(classStatus(classId)).isEqualTo("PENDING_REVIEW");
		decide(reviewer, classId, map("decision", "REJECT", "reasonCode", "NOT_ACCEPTED", "contentRev", item.get("contentRev").asInt()), 204);
		assertThat(classStatus(classId)).isEqualTo("DRAFT");
		JsonNode view = call(HttpMethod.GET, CLASSES_OF_TUTOR + "/" + classId, tutor.persona(), null, 200);
		assertThat(view.get("status").asString()).isEqualTo("DRAFT");
		assertThat(view.get("reasonCode").asString()).isEqualTo("NOT_ACCEPTED");
		assertThat(view.path("reviewedAt").isMissingNode()).isFalse();
		assertThat(listing(tutor)).isEqualTo("LISTED");
		assertThat(notices(tutor.id(), "TUTORING_GROUP_CLASS_REVIEWED")).isEqualTo(1);
		assertThat(queueItem(reviewer, classId)).isNull();
		assertThat(inSearch(family, classId)).isFalse();
		// the running time and the family's seat are untouched
		assertThat(sectionStatus(section)).isIn("OPEN", "MIN_REACHED", "FULL");
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CONFIRMED");
		// the tutor sends it again: the reason is cleared and the class waits once more (a second decision is a second notice)
		call(HttpMethod.POST, CLASSES_OF_TUTOR + "/" + classId + "/submit", tutor.persona(), null, 200);
		JsonNode resubmitted = call(HttpMethod.GET, CLASSES_OF_TUTOR + "/" + classId, tutor.persona(), null, 200);
		assertThat(resubmitted.get("status").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(resubmitted.path("reasonCode").isMissingNode() || resubmitted.path("reasonCode").isNull()).isTrue();
		JsonNode second = queueItem(reviewer, classId);
		decide(reviewer, classId, map("decision", "APPROVE", "contentRev", second.get("contentRev").asInt()), 204);
		assertThat(classStatus(classId)).isEqualTo("PUBLISHED");
		assertThat(notices(tutor.id(), "TUTORING_GROUP_CLASS_REVIEWED")).isEqualTo(2);
	}

	@Test
	void nobodyReviewsTheirOwnClassAndAnApprovalNeedsATutorInGoodStanding() throws Exception {
		// a reviewer who is also the class's tutor: refused, nothing changes
		Persona both = admin("clsrev-self");
		UUID own = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_group_classes (id, tutor_id, title, description, age_groups, media_format, price_per_session_minor, currency_code, country_code,
				                                    session_minutes, min_learners, max_learners, status, submitted_at)
				values (?, ?, 'My own class', 'Mine', array['ADULT'], 'VIDEO', 40000, 'ETB', ?, 60, 1, 4, 'PENDING_REVIEW', now())""", own, both.userId(), COUNTRY);
		assertThat(code(decide(both, own, map("decision", "APPROVE", "contentRev", 1), 403))).isEqualTo("tutor.review_own");
		assertThat(classStatus(own)).isEqualTo("PENDING_REVIEW");
		// an unknown class
		assertThat(code(decide(admin("clsrev-unknown"), Ids.newId(), map("decision", "APPROVE", "contentRev", 1), 404))).isEqualTo("tutoring.group_class_not_found");
		// a tutor who lost their verification: approval refused, rejection still possible
		Tutor tutor = tutor("clsrev-standing-tutor");
		Persona reviewer = admin("clsrev-standing-reviewer");
		UUID classId = draftClass(tutor, "Late class");
		call(HttpMethod.POST, CLASSES_OF_TUTOR + "/" + classId + "/submit", tutor.persona(), null, 200);
		this.jdbc.update("update tutor_profiles set verification_status = 'SUSPENDED' where user_id = ?", tutor.id());
		int rev = queueItem(reviewer, classId).get("contentRev").asInt();
		assertThat(code(decide(reviewer, classId, map("decision", "APPROVE", "contentRev", rev), 409))).isEqualTo("tutor.not_verified");
		assertThat(classStatus(classId)).isEqualTo("PENDING_REVIEW");
		decide(reviewer, classId, map("decision", "REJECT", "reasonCode", "OTHER", "contentRev", rev), 204);
		assertThat(classStatus(classId)).isEqualTo("DRAFT");
	}

	@Test
	void anArchivedOrErasedClassLeavesTheQueueAndTheQueueIsForReviewersOnly() throws Exception {
		Tutor tutor = tutor("clsrev-leave-tutor");
		Persona reviewer = admin("clsrev-leave-reviewer");
		UUID classId = draftClass(tutor, "Short lived");
		call(HttpMethod.POST, CLASSES_OF_TUTOR + "/" + classId + "/submit", tutor.persona(), null, 200);
		assertThat(queueItem(reviewer, classId)).isNotNull();
		call(HttpMethod.POST, CLASSES_OF_TUTOR + "/" + classId + "/archive", tutor.persona(), null, 200);
		assertThat(queueItem(reviewer, classId)).isNull();
		assertThat(code(decide(reviewer, classId, map("decision", "APPROVE", "contentRev", 1), 409))).isEqualTo("tutoring.group_class_not_pending");
		// a tutor and a family never read the queue
		call(HttpMethod.GET, PLATFORM_GROUPS + "/group-class-reviews", tutor.persona(), null, 403);
		call(HttpMethod.GET, PLATFORM_GROUPS + "/group-class-reviews", adult("clsrev-leave-family"), null, 403);
	}

}
