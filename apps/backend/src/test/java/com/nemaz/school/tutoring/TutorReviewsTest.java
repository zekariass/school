package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * M50: reviews and ratings of tutors. Eligibility (completed only, the payer only, window, once, never the tutor or a child account),
 * the one edit and the withdrawal, the tutor's one reply, the aggregation thresholds (different adults, one family counts once, platform
 * minimums, hidden and withdrawn reviews excluded everywhere), what the tutor sees before the reviews are public, "recently booked" from
 * completed bookings of different families only, nothing identifying in a public answer, and the directory's order that never reads a rating.
 */
@IntegrationTest
class TutorReviewsTest extends ReviewTestSupport {

	@Test
	void onlyThePayingAdultOfACompletedLessonMayReviewItOnceInsideTheWindow() throws Exception {
		Tutor tutor = tutor("rv-tutor");
		Persona family = adult("rv-family");
		UUID learner = learner(family, "Reviewed");
		// a paid lesson that has not been held yet is not reviewable
		UUID ahead = booked(family, learner, tutor, at(3, 10));
		assertThat(code(review(family, ahead, 5, "Great", 409))).isEqualTo("tutoring.review_not_eligible");
		assertThat(call(HttpMethod.GET, BOOKINGS + "/" + ahead, family, null, 200).get("review").get("canReview").asBoolean()).isFalse();
		// a held, completed one is
		UUID lesson = completedLesson(family, learner, tutor, at(4, 10));
		JsonNode state = call(HttpMethod.GET, BOOKINGS + "/" + lesson, family, null, 200).get("review");
		assertThat(state.get("canReview").asBoolean()).isTrue();
		assertThat(state.get("reviewUntil").asString()).isNotEmpty();
		// not the tutor, not another adult, not a child account, not a lesson that does not exist: the same 404
		assertThat(code(review(tutor.persona(), lesson, 5, "Mine", 404))).isEqualTo("tutoring.booking_not_found");
		assertThat(code(review(adult("rv-stranger"), lesson, 5, "Nope", 404))).isEqualTo("tutoring.booking_not_found");
		UUID child = linkedChild(family, "Childish");
		assertThat(code(review(this.personas.personaFor("rv-child", child), lesson, 5, "Nope", 404))).isEqualTo("tutoring.not_found");
		assertThat(code(review(family, UUID.randomUUID(), 5, "Nope", 404))).isEqualTo("tutoring.booking_not_found");
		// the rating is 1 to 5, the words at most 1000 characters (counted as people count them: 600 emoji are 1,200 UTF-16 units and fit)
		call(HttpMethod.POST, BOOKINGS + "/" + lesson + "/review", family, map("rating", 6), 400);
		call(HttpMethod.POST, BOOKINGS + "/" + lesson + "/review", family, map("rating", 0), 400);
		call(HttpMethod.POST, BOOKINGS + "/" + lesson + "/review", family, map("rating", 5, "text", "x".repeat(1001)), 422);
		// the review: a role label and the learner's age band and the subject, never a name
		JsonNode written = review(family, lesson, 4, "  Patient and clear.‮ ", 201);
		assertThat(written.get("rating").asInt()).isEqualTo(4);
		assertThat(written.get("text").asString()).isEqualTo("Patient and clear.");
		assertThat(written.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(this.jdbc.queryForObject("select author_role || '/' || age_band || '/' || subject_label from tutor_reviews where id = ?", String.class,
				id(written))).isEqualTo("PARENT/AGE_10_TO_12/Maths");
		// once per lesson, whatever happens to the review
		assertThat(code(review(family, lesson, 5, "Again", 409))).isEqualTo("tutoring.review_exists");
		assertThat(call(HttpMethod.GET, BOOKINGS + "/" + lesson, family, null, 200).get("review").get("canReview").asBoolean()).isFalse();
		// the learner themself is a LEARNER
		Persona self = adult("rv-self");
		UUID selfLesson = completedLesson(self, selfLearner(self), tutor, at(5, 10));
		review(self, selfLesson, 5, null, 201);
		assertThat(this.jdbc.queryForObject("select author_role from tutor_reviews where booking_id = ?", String.class, selfLesson)).isEqualTo("LEARNER");
		// the window: tutoring.review_window_days after the completion
		Persona late = adult("rv-late");
		UUID old = completedLesson(late, learner(late, "Late"), tutor, at(6, 10), this.clock.instant().minus(Duration.ofDays(31)));
		assertThat(call(HttpMethod.GET, BOOKINGS + "/" + old, late, null, 200).get("review").get("canReview").asBoolean()).isFalse();
		assertThat(code(review(late, old, 5, "Too late", 409))).isEqualTo("tutoring.review_window_closed");
		set("tutoring.review_window_days", 60);
		review(late, old, 5, "Within sixty days", 201);
	}

	@Test
	void theLengthOfTheWordsIsCountedInCodePoints() throws Exception {
		Tutor tutor = tutor("rv-cp-tutor");
		Persona family = adult("rv-cp-family");
		UUID lesson = completedLesson(family, learner(family, "Emoji"), tutor, at(3, 10));
		// 600 emoji are 1,200 UTF-16 units but 600 characters: accepted; 1,001 are refused
		JsonNode ok = review(family, lesson, 5, "😀".repeat(600), 201);
		assertThat(ok.get("text").asString().codePointCount(0, ok.get("text").asString().length())).isEqualTo(600);
		Persona other = adult("rv-cp-other");
		UUID second = completedLesson(other, learner(other, "Emoji2"), tutor, at(4, 10));
		assertThat(code(review(other, second, 5, "😀".repeat(1001), 422))).isEqualTo("validation.tooLong");
		review(other, second, 5, "😀".repeat(1000), 201);
	}

	@Test
	void nothingIsOfferedWhileReviewsAreOff() throws Exception {
		Tutor tutor = tutor("rv-off-tutor");
		Persona family = adult("rv-off-family");
		UUID lesson = completedLesson(family, learner(family, "Off"), tutor, at(3, 10));
		assertThat(absent(call(HttpMethod.GET, BOOKINGS + "/" + lesson, family, null, 200), "review")).isFalse();
		set("tutoring.reviews_enabled", false);
		assertThat(absent(call(HttpMethod.GET, BOOKINGS + "/" + lesson, family, null, 200), "review")).isTrue();
		assertThat(code(review(family, lesson, 5, "Off", 403))).isEqualTo("tutoring.review_disabled");
		Persona viewer = adult("rv-off-viewer");
		assertThat(publicReviews(viewer, tutor.id()).get("items")).isEmpty();
	}

	@Test
	void theAuthorEditsOnceWithdrawsAndTheTutorSeesAndRepliesOnlyOnceTheReviewsArePublic() throws Exception {
		Tutor tutor = tutor("rv2-tutor");
		Persona family = adult("rv2-family");
		UUID lesson = completedLesson(family, learner(family, "Editor"), tutor, at(3, 10));
		UUID review = id(review(family, lesson, 3, "Okay", 201));
		// somebody else's review is not found, the tutor cannot edit it
		assertThat(code(call(HttpMethod.PATCH, REVIEWS + "/" + review, adult("rv2-other"), map("rating", 1), 404))).isEqualTo("tutoring.review_not_found");
		assertThat(code(call(HttpMethod.PATCH, REVIEWS + "/" + review, tutor.persona(), map("rating", 1), 404))).isEqualTo("tutoring.review_not_found");
		call(HttpMethod.PATCH, REVIEWS + "/" + review, family, map(), 400);
		JsonNode edited = call(HttpMethod.PATCH, REVIEWS + "/" + review, family, map("rating", 5, "text", "Better than I said"), 200);
		assertThat(edited.get("rating").asInt()).isEqualTo(5);
		assertThat(edited.get("editedAt").asString()).isNotEmpty();
		assertThat(edited.get("canEdit").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.PATCH, REVIEWS + "/" + review, family, map("rating", 1), 409))).isEqualTo("tutoring.review_locked");
		// one adult is not enough: the tutor sees no review and no count, cannot reply, and is not told
		JsonNode before = call(HttpMethod.GET, TEACHING_REVIEWS, tutor.persona(), null, 200);
		assertThat(before.get("items")).isEmpty();
		assertThat(before.get("summary").get("count").asInt()).isZero();
		assertThat(before.get("summary").get("shownPublicly").asBoolean()).isFalse();
		assertThat(before.get("summary").get("publicMinimum").asInt()).isEqualTo(3);
		assertThat(code(call(HttpMethod.POST, TEACHING_REVIEWS + "/" + review + "/reply", tutor.persona(), map("text", "Early"), 404))).isEqualTo("tutoring.review_not_found");
		assertThat(notices(tutor.id(), "TUTORING_REVIEW_RECEIVED")).isZero();
		// two more adults: the reviews become visible together, with one generic notice (for the one that made them public)
		reviewed(tutor, 1, 4, "rv2x");
		assertThat(notices(tutor.id(), "TUTORING_REVIEW_RECEIVED")).isZero();
		reviewed(tutor, 1, 4, "rv2y");
		assertThat(notices(tutor.id(), "TUTORING_REVIEW_RECEIVED")).isEqualTo(1);
		JsonNode mine = call(HttpMethod.GET, TEACHING_REVIEWS, tutor.persona(), null, 200);
		assertThat(mine.get("items")).hasSize(3);
		assertThat(mine.get("summary").get("shownPublicly").asBoolean()).isTrue();
		assertThat(mine.get("summary").get("count").asInt()).isEqualTo(3);
		JsonNode item = mine.get("items").valueStream().filter((i) -> i.get("rating").asInt() == 5).findFirst().orElseThrow();
		assertThat(item.get("authorRole").asString()).isEqualTo("PARENT");
		assertThat(item.get("canReply").asBoolean()).isTrue();
		assertThat(mine.toString()).doesNotContain(family.userId().toString(), "Editor", lesson.toString());
		// a fourth adult after that: public already, so a notice for the review itself
		reviewed(tutor, 1, 4, "rv2z");
		assertThat(notices(tutor.id(), "TUTORING_REVIEW_RECEIVED")).isEqualTo(2);
		assertThat(code(call(HttpMethod.POST, TEACHING_REVIEWS + "/" + review + "/reply", family, map("text", "Hi"), 404))).isEqualTo("tutor.profile_not_found");
		call(HttpMethod.POST, TEACHING_REVIEWS + "/" + review + "/reply", tutor.persona(), map("text", ""), 400);
		JsonNode replied = call(HttpMethod.POST, TEACHING_REVIEWS + "/" + review + "/reply", tutor.persona(), map("text", "Thank you!"), 201);
		assertThat(replied.get("reply").get("body").asString()).isEqualTo("Thank you!");
		assertThat(code(call(HttpMethod.POST, TEACHING_REVIEWS + "/" + review + "/reply", tutor.persona(), map("text", "Twice"), 409))).isEqualTo("tutoring.review_reply_exists");
		assertThat(notices(family.userId(), "TUTORING_REVIEW_REPLIED")).isEqualTo(1);
		// after the reply the review cannot be edited any more, but it can be withdrawn: the words and the reply go, the place stays used
		assertThat(call(HttpMethod.GET, BOOKINGS + "/" + lesson, family, null, 200).get("review").get("review").get("reply").get("body").asString()).isEqualTo("Thank you!");
		call(HttpMethod.DELETE, REVIEWS + "/" + review, family, null, 204);
		assertThat(this.jdbc.queryForObject("select status || coalesce(body, '-') || coalesce(reply_body, '-') from tutor_reviews where id = ?", String.class, review))
			.isEqualTo("WITHDRAWN--");
		assertThat(code(review(family, lesson, 5, "Again", 409))).isEqualTo("tutoring.review_exists");
		call(HttpMethod.DELETE, REVIEWS + "/" + review, family, null, 204);
	}

	@Test
	void aRatingAndTheReviewsAreShownOnlyFromTheMinimumNumberOfDifferentAdultsAndOneFamilyCountsOnce() throws Exception {
		Tutor tutor = tutor("rv3-tutor");
		Persona viewer = adult("rv3-viewer");
		assertThat(absent(card(viewer, tutor.id()), "rating")).isTrue();
		// one family writing three reviews is still one family: neither a rating nor a list appears
		Persona repeat = adult("rv3-repeat");
		UUID kid = learner(repeat, "Repeat");
		for (int i = 0; i < 3; i++) {
			review(repeat, completedLesson(repeat, kid, tutor, at(20 + i, 10)), 1, "Again " + i, 201);
		}
		assertThat(absent(card(viewer, tutor.id()), "rating")).isTrue();
		// a second adult: two adults, still nothing (the minimum is three)
		List<UUID> first = reviewed(tutor, 1, 5, "rv3a");
		assertThat(absent(card(viewer, tutor.id()), "rating")).isTrue();
		assertThat(publicReviews(viewer, tutor.id()).get("items")).isEmpty();
		// a third: the count is the number of adults (3) and the average is the mean of each adult's own mean: (1 + 5 + 4) / 3 = 3.3
		reviewed(tutor, 1, 4, "rv3b");
		JsonNode rating = card(viewer, tutor.id()).get("rating");
		assertThat(rating.get("count").asInt()).isEqualTo(3);
		assertThat(rating.get("average").asDouble()).isEqualTo(3.3);
		JsonNode profile = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), viewer, null, 200);
		assertThat(profile.get("rating").get("count").asInt()).isEqualTo(3);
		assertThat(profile.get("rating").get("average").asDouble()).isEqualTo(3.3);
		// the list shows every review (the family's three included), newest first, labels only
		JsonNode page = publicReviews(viewer, tutor.id());
		assertThat(page.get("items")).hasSize(5);
		JsonNode newest = page.get("items").get(0);
		assertThat(newest.propertyNames()).containsExactlyInAnyOrder("id", "authorRole", "ageBand", "subject", "rating", "body", "createdAt", "edited");
		assertThat(newest.get("authorRole").asString()).isEqualTo("PARENT");
		assertThat(newest.get("subject").asString()).isEqualTo("Maths");
		assertThat(page.toString()).doesNotContain("Child0", "Repeat", repeat.userId().toString());
		JsonNode paged = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id() + "/reviews?limit=2", viewer, null, 200);
		assertThat(paged.get("items")).hasSize(2);
		assertThat(paged.get("nextCursor").asString()).isNotEmpty();
		// a fourth adult: (1 + 5 + 4 + 5) / 4 = 3.75, shown as 3.8
		reviewed(tutor, 1, 5, "rv3c");
		assertThat(card(viewer, tutor.id()).get("rating").get("count").asInt()).isEqualTo(4);
		assertThat(card(viewer, tutor.id()).get("rating").get("average").asDouble()).isEqualTo(3.8);
		// a withdrawn review counts for nothing: without the 5 of the first adult it is (1 + 4 + 5) / 3 = 3.3 again
		UUID withdrawn = first.get(0);
		Persona author = this.personas.personaFor("rv3-author", this.jdbc.queryForObject("select author_id from tutor_reviews where id = ?", UUID.class, withdrawn));
		call(HttpMethod.DELETE, REVIEWS + "/" + withdrawn, author, null, 204);
		assertThat(card(viewer, tutor.id()).get("rating").get("count").asInt()).isEqualTo(3);
		assertThat(card(viewer, tutor.id()).get("rating").get("average").asDouble()).isEqualTo(3.3);
		assertThat(publicReviews(viewer, tutor.id()).get("items")).hasSize(5);
		// a review hidden by moderation drops out everywhere at once, and the minimum of different adults is no longer met
		this.jdbc.update("update tutor_reviews set status = 'HIDDEN_BY_MODERATION', moderation_hidden_at = now() where tutor_id = ? and rating = 4", tutor.id());
		assertThat(absent(card(viewer, tutor.id()), "rating")).isTrue();
		assertThat(absent(call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), viewer, null, 200), "rating")).isTrue();
		assertThat(publicReviews(viewer, tutor.id()).get("items")).isEmpty();
		// and the tutor sees nothing either
		JsonNode summary = call(HttpMethod.GET, TEACHING_REVIEWS, tutor.persona(), null, 200).get("summary");
		assertThat(summary.get("count").asInt()).isZero();
		assertThat(summary.get("shownPublicly").asBoolean()).isFalse();
		// a tutor outside the directory is the profile's 404
		assertThat(code(call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + UUID.randomUUID() + "/reviews", viewer, null, 404))).isEqualTo("tutor.directory_not_found");
	}

	@Test
	void recentlyBookedCountsDifferentFamiliesWithACompletedBookingInTheLastNinetyDays() throws Exception {
		Tutor tutor = tutor("rv4-tutor");
		Persona viewer = adult("rv4-viewer");
		set("tutoring.recently_booked_min", 3);
		// paid but not held, a held one that is older than 90 days, and a hold: none counts; one family with many completions counts once
		Persona f1 = adult("rv4-f1");
		booked(f1, learner(f1, "A"), tutor, at(3, 10));
		completedLesson(f1, learner(f1, "B"), tutor, at(4, 10), this.clock.instant().minus(Duration.ofDays(91)));
		held(f1, learner(f1, "C"), tutor, at(5, 10));
		completedLesson(f1, learner(f1, "D"), tutor, at(6, 10));
		completedLesson(f1, learner(f1, "E"), tutor, at(7, 10));
		completedLesson(f1, learner(f1, "F"), tutor, at(8, 10));
		assertThat(absent(card(viewer, tutor.id()), "recentlyBooked")).isTrue();
		Persona f2 = adult("rv4-f2");
		completedLesson(f2, learner(f2, "G"), tutor, at(9, 10));
		assertThat(absent(card(viewer, tutor.id()), "recentlyBooked")).isTrue();
		Persona f3 = adult("rv4-f3");
		completedLesson(f3, learner(f3, "H"), tutor, at(10, 10));
		assertThat(card(viewer, tutor.id()).get("recentlyBooked").asInt()).isEqualTo(3);
		assertThat(call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), viewer, null, 200).get("recentlyBooked").asInt()).isEqualTo(3);
		// off with the switch
		set("tutoring.reviews_enabled", false);
		assertThat(absent(card(viewer, tutor.id()), "recentlyBooked")).isTrue();
	}

	@Test
	void aRatingNeverChangesTheOrderOfTheDirectory() throws Exception {
		Tutor first = tutor("rv5-a");
		Tutor second = tutor("rv5-b");
		Tutor third = tutor("rv5-c");
		Persona viewer = adult("rv5-viewer");
		set("tutoring.reviews_enabled", false);
		// one word for the three tutors of this test: the search returns exactly them (the shared database holds many others), and only their order is compared
		String word = shareWord(first, second, third);
		List<String> before = searchOrder(viewer, word);
		assertThat(before).containsExactlyInAnyOrder(first.id().toString(), second.id().toString(), third.id().toString());
		// the lowest-ranked tutor gets the best reviews and the highest-ranked the worst: the order stays
		List<Tutor> all = List.of(first, second, third);
		List<String> ours = before;
		Tutor best = all.stream().filter((x) -> x.id().toString().equals(ours.get(ours.size() - 1))).findFirst().orElseThrow();
		Tutor worst = all.stream().filter((x) -> x.id().toString().equals(ours.get(0))).findFirst().orElseThrow();
		set("tutoring.reviews_enabled", true);
		reviewed(best, 3, 5, "rv5best");
		reviewed(worst, 3, 1, "rv5worst");
		assertThat(card(viewer, best.id()).get("rating").get("average").asDouble()).isEqualTo(5.0);
		assertThat(card(viewer, worst.id()).get("rating").get("average").asDouble()).isEqualTo(1.0);
		assertThat(searchOrder(viewer, word)).isEqualTo(before);
		JsonNode capabilities = call(HttpMethod.GET, "/api/v1/tutor-directory/capabilities", viewer, null, 200);
		assertThat(capabilities.get("ordering").get("factors").toString()).doesNotContain("RATING");
	}

	@Test
	void aCompletedGroupEnrolmentIsReviewedOnceAndAnUnheldOrRefundedOneNot() throws Exception {
		Tutor tutor = tutor("rv6-tutor");
		Persona family = adult("rv6-family");
		UUID learner = learner(family, "Grouper");
		// not completed
		UUID classId = publishedClass(tutor, "Open maths", 1, 5, 40_000);
		UUID section = publishedSection(tutor, classId, 3, 9, 2, null);
		UUID open = enrolled(family, learner, section);
		call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments/" + open + "/review", family, map("rating", 5), 409);
		assertThat(call(HttpMethod.GET, "/api/v1/tutoring/group-enrolments/" + open, family, null, 200).get("review").get("canReview").asBoolean()).isFalse();
		// a class in which no session was held (the tutor was absent every time) is not reviewable
		Persona absent = adult("rv6-absent");
		UUID none = completedEnrolment(absent, learner(absent, "Absent"), tutor, 0, this.clock.instant());
		assertThat(code(call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments/" + none + "/review", absent, map("rating", 5), 409))).isEqualTo("tutoring.review_not_eligible");
		// nor one whose only held session was refunded
		Persona refunded = adult("rv6-refunded");
		UUID gone = completedEnrolment(refunded, learner(refunded, "Refunded"), tutor, 1, this.clock.instant());
		refundSession(gone, 1);
		assertThat(code(call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments/" + gone + "/review", refunded, map("rating", 5), 409))).isEqualTo("tutoring.review_not_eligible");
		assertThat(call(HttpMethod.GET, "/api/v1/tutoring/group-enrolments/" + gone, refunded, null, 200).get("review").get("canReview").asBoolean()).isFalse();
		// a held one is
		Persona held = adult("rv6-held");
		UUID done = completedEnrolment(held, learner(held, "Held"), tutor, 1, this.clock.instant());
		assertThat(call(HttpMethod.GET, "/api/v1/tutoring/group-enrolments/" + done, held, null, 200).get("review").get("canReview").asBoolean()).isTrue();
		assertThat(code(call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments/" + done + "/review", family, map("rating", 5), 404))).isEqualTo("tutoring.group_enrolment_not_found");
		JsonNode created = call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments/" + done + "/review", held, map("rating", 5, "text", "Lovely class"), 201);
		assertThat(created.get("rating").asInt()).isEqualTo(5);
		assertThat(code(call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments/" + done + "/review", held, map("rating", 4), 409))).isEqualTo("tutoring.review_exists");
		assertThat(this.jdbc.queryForObject("select subject_label from tutor_reviews where enrolment_id = ?", String.class, done)).isEqualTo("Maths");
	}

	@Test
	void aClassWhoseHeldSessionsWereRefundedIsNotRecentlyBooked() throws Exception {
		Tutor tutor = tutor("rv8-tutor");
		Persona viewer = adult("rv8-viewer");
		set("tutoring.recently_booked_min", 3);
		for (int i = 0; i < 3; i++) {
			Persona family = adult("rv8-fam-" + i);
			completedEnrolment(family, learner(family, "Kid" + i), tutor, 1, this.clock.instant());
		}
		assertThat(card(viewer, tutor.id()).get("recentlyBooked").asInt()).isEqualTo(3);
		UUID refundedEnrolment = this.jdbc.queryForObject("select id from tutoring_group_enrolments where tutor_id = ? order by created_at limit 1", UUID.class, tutor.id());
		refundSession(refundedEnrolment, 1);
		assertThat(absent(card(viewer, tutor.id()), "recentlyBooked")).isTrue();
	}

	@Test
	void theGradeOfALinkedChildIsNeverCopiedAndAnAddedChildShowsOnlyTheCurriculumLevel() throws Exception {
		Tutor tutor = tutor("rv9-tutor");
		Persona viewer = adult("rv9-viewer");
		// a linked child in a school whose own grade name is free text: the review keeps the age band only
		Persona guardian = adult("rv9-guardian");
		UUID child = linkedChild(guardian, "Linky");
		inGrade(child, "Grade 4 SCHOOL-OWN-NAME", 4);
		UUID linked = id(linkedLearner(guardian, child));
		UUID lesson = completedLesson(guardian, linked, tutor, at(3, 10));
		UUID linkedReview = id(review(guardian, lesson, 4, "Linked review", 201));
		assertThat(this.jdbc.queryForObject("select grade is null and age_band is not null from tutor_reviews where id = ?", Boolean.class, linkedReview)).isTrue();
		// a child the adult added with a curriculum level keeps the level's names
		String tag = "q" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
		try {
			UUID level = offeredLevel(tag);
			Persona parent = adult("rv9-parent");
			UUID own = id(call(HttpMethod.POST, LEARNERS, parent, map("kind", "OWN", "firstName", "Levely", "birthYear", 2016, "birthMonth", 3, "gradeLevelId", level), 201));
			UUID lesson2 = completedLesson(parent, own, tutor, at(4, 10));
			UUID ownReview = id(review(parent, lesson2, 5, "Own review", 201));
			assertThat(this.jdbc.queryForObject("select grade ->> 'en' from tutor_reviews where id = ?", String.class, ownReview)).isEqualTo("Grade 5");
			// the third adult makes them public: the school's name is nowhere in what the public reads
			Persona third = adult("rv9-third");
			review(third, completedLesson(third, learner(third, "Third"), tutor, at(5, 10)), 3, "Third", 201);
			String page = publicReviews(viewer, tutor.id()).toString();
			assertThat(page).contains("Grade 5").doesNotContain("SCHOOL-OWN-NAME");
			assertThat(this.jdbc.queryForObject("select count(*) from tutor_reviews where grade::text like '%SCHOOL-OWN-NAME%'", Integer.class)).isZero();
		}
		finally {
			this.tx.executeWithoutResult((status) -> {
				this.jdbc.execute("set local session_replication_role = replica");
				this.jdbc.update("delete from tutor_reviews");
			});
			dropLevels();
		}
	}

	@Test
	void aTutorWithoutAProfileHasNoReviewPage() throws Exception {
		assertThat(code(call(HttpMethod.GET, TEACHING_REVIEWS, adult("rv7-nobody"), null, 404))).isEqualTo("tutor.profile_not_found");
	}

}
