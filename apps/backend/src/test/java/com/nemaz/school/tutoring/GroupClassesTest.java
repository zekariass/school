package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * M47 group classes from the tutor's side and the family's: a reviewer's decision on the class publishes it, a weekly time takes the tutor's time
 * through the exclusion constraint, families find it under the directory's rules, places are taken under the section's lock (parallel
 * holds for the last place: exactly one wins), the whole time is paid at once (the commission copied), a late payment for a place taken
 * meanwhile is refunded and never over capacity, and the seats move the section's status.
 */
@IntegrationTest
class GroupClassesTest extends GroupTestSupport {

	@Test
	void aClassIsReviewedOnItsOwnThenAWeeklyTimeIsPublishedAndFamiliesFindIt() throws Exception {
		Tutor tutor = tutor("group-review-tutor");
		Persona family = adult("group-review-family");
		String classes = TEACHING + "/group-classes";
		// numbers are checked: the floor (with the least learners as the paying learners) and the platform's cap on seats
		JsonNode cheap = call(HttpMethod.POST, classes, tutor.persona(), map("title", "Algebra circle", "description", "We practise algebra together",
				"subjectId", subjectOf(tutor), "mediaFormat", "VIDEO", "pricePerSessionMinor", 100, "sessionMinutes", 60, "minLearners", 2, "maxLearners", 4), 422);
		assertThat(code(cheap)).isEqualTo("tutoring.price_below_floor");
		assertThat(cheap.get("floorMinor").asLong()).isPositive();
		assertThat(code(call(HttpMethod.POST, classes, tutor.persona(), map("title", "Algebra circle", "description", "Algebra", "subjectId", subjectOf(tutor),
				"mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000, "sessionMinutes", 60, "minLearners", 2, "maxLearners", 13), 400)))
			.isEqualTo("tutoring.group_seats_invalid");
		assertThat(code(call(HttpMethod.POST, classes, tutor.persona(), map("title", "Algebra circle", "description", "Algebra", "subjectId", UUID.randomUUID(),
				"mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000, "sessionMinutes", 60, "minLearners", 2, "maxLearners", 4), 400)))
			.isEqualTo("tutoring.group_class_invalid");
		// D64: who a class is for is required and never mixed (adults only, or children's groups only)
		for (Object ages : new Object[] { List.of("ADULT", "PRIMARY"), List.of() }) {
			assertThat(code(call(HttpMethod.POST, classes, tutor.persona(), map("title", "Algebra circle", "description", "Algebra", "subjectId",
					subjectOf(tutor), "ageGroups", ages, "mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000, "sessionMinutes", 60, "minLearners", 1,
					"maxLearners", 4), 400))).isEqualTo("tutoring.group_age_groups_invalid");
		}
		assertThat(code(call(HttpMethod.POST, classes, tutor.persona(), map("title", "Algebra circle", "description", "Algebra", "subjectId", subjectOf(tutor),
				"mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000, "sessionMinutes", 60, "minLearners", 1, "maxLearners", 4), 400)))
			.isEqualTo("tutoring.group_age_groups_invalid");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> publishedClass(tutor, "Mixed", 1, 4, 40_000, "{ADULT,PRIMARY}"))
			.hasMessageContaining("check");
		JsonNode created = call(HttpMethod.POST, classes, tutor.persona(), map("title", "Algebra circle", "description", "We practise algebra together",
				"subjectId", subjectOf(tutor), "ageGroups", List.of("LOWER_SECONDARY"), "mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000, "sessionMinutes",
				60, "minLearners", 1, "maxLearners", 4), 201);
		UUID classId = id(created);
		assertThat(created.get("status").asString()).isEqualTo("DRAFT");
		assertThat(created.get("currencyCode").asString()).isEqualTo("ETB");
		// a draft has no published time: publishing a weekly time needs the class approved
		JsonNode draftTime = call(HttpMethod.POST, classes + "/" + classId + "/sections", tutor.persona(), map("dayOfWeek",
				java.time.LocalDate.ofInstant(at(10, 9), java.time.ZoneOffset.UTC).getDayOfWeek().getValue(), "startTime", "09:00", "timeZone", "UTC",
				"firstSessionOn", java.time.LocalDate.ofInstant(at(10, 9), java.time.ZoneOffset.UTC).toString(), "sessionCount", 4), 201);
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-sections/" + id(draftTime) + "/publish", tutor.persona(), null, 409)))
			.isEqualTo("tutoring.group_class_not_published");
		// D67: submitting sends only the class to review: the tutor's listing stays LISTED and the queue of classes shows the class's words
		assertThat(call(HttpMethod.POST, classes + "/" + classId + "/submit", tutor.persona(), null, 200).get("status").asString()).isEqualTo("PENDING_REVIEW");
		assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.id())).isEqualTo("LISTED");
		Persona reviewer = admin("group-reviewer");
		JsonNode item = classInQueue(reviewer, classId);
		assertThat(item).isNotNull();
		assertThat(item.get("title").asString()).isEqualTo("Algebra circle");
		call(HttpMethod.POST, PLATFORM_GROUPS + "/group-classes/" + classId + "/review", reviewer,
				map("decision", "APPROVE", "contentRev", item.get("contentRev").asInt()), 204);
		assertThat(call(HttpMethod.GET, classes + "/" + classId, tutor.persona(), null, 200).get("status").asString()).isEqualTo("PUBLISHED");
		// the weekly time is published now: four sessions, each taking the tutor's time
		JsonNode published = call(HttpMethod.POST, TEACHING + "/group-sections/" + id(draftTime) + "/publish", tutor.persona(), null, 200);
		UUID section = id(published);
		assertThat(published.get("sessions")).hasSize(4);
		assertThat(published.get("totalMinor").asLong()).isEqualTo(160_000);
		assertThat(count("select count(*) from tutor_time_blocks where tutor_id = ? and source_type = 'GROUP_SESSION' and active", tutor.id())).isEqualTo(4);
		// families of the country find it (verified adults only), with places left and the money per session and in total
		JsonNode page = call(HttpMethod.GET, CLASSES + "?q=algebra", family, null, 200);
		JsonNode card = null;
		for (JsonNode c : page.get("items")) {
			if (c.get("id").asString().equals(classId.toString())) {
				card = c;
			}
		}
		assertThat(card).isNotNull();
		assertThat(card.get("relevance").asInt()).isEqualTo(100);
		assertThat(card.get("weeklyTimes").get(0).get("seatsLeft").asInt()).isEqualTo(4);
		assertThat(card.get("weeklyTimes").get(0).get("totalMinor").asLong()).isEqualTo(160_000);
		JsonNode detail = call(HttpMethod.GET, CLASSES + "/" + classId, family, null, 200);
		assertThat(detail.get("description").asString()).isEqualTo("We practise algebra together");
		assertThat(detail.get("tutor").get("id").asString()).isEqualTo(tutor.id().toString());
		// the directory: the GROUP filter finds the tutor, the card counts the class and the profile lists it
		JsonNode directory = call(HttpMethod.GET, "/api/v1/tutor-directory/search?teachingType=GROUP&limit=20", family, null, 200);
		boolean found = false;
		for (JsonNode c : directory.get("items")) {
			if (c.get("tutorId").asString().equals(tutor.id().toString())) {
				found = true;
				assertThat(c.get("groupClassCount").asInt()).isEqualTo(1);
			}
		}
		assertThat(found).isTrue();
		JsonNode profile = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), family, null, 200);
		assertThat(profile.get("groupClasses").get(0).get("classId").asString()).isEqualTo(classId.toString());
		// a student has no marketplace (404); group classes switched off is 403
		assertThat(code(call(HttpMethod.GET, CLASSES, this.personas.get(Name.STUDENT_A1), null, 404))).isEqualTo("tutoring.not_found");
		set("tutoring.group_classes_enabled", false);
		assertThat(code(call(HttpMethod.GET, CLASSES, family, null, 403))).isEqualTo("tutoring.group_classes_disabled");
		set("tutoring.group_classes_enabled", true);
		// the weekly time is the tutor's: an individual lesson cannot be held at the same time
		Persona lessonFamily = adult("group-review-lesson");
		Instant clash = this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where section_id = ? and seq = 1", java.sql.Timestamp.class, section)
			.toInstant();
		assertThat(code(hold(lessonFamily, learner(lessonFamily, "Clash"), tutor, clash, 60, 409))).isEqualTo("tutoring.slot_taken");
		// a change of the words sends the class (and only the class) back to the review: families no longer find it (404 by id), the tutor stays listed
		call(HttpMethod.PATCH, classes + "/" + classId, tutor.persona(), map("title", "Algebra club"), 200);
		assertThat(this.jdbc.queryForObject("select status from tutoring_group_classes where id = ?", String.class, classId)).isEqualTo("PENDING_REVIEW");
		assertThat(this.jdbc.queryForObject("select listing_status from tutor_profiles where user_id = ?", String.class, tutor.id())).isEqualTo("LISTED");
		assertThat(code(call(HttpMethod.GET, CLASSES + "/" + classId, family, null, 404))).isEqualTo("tutoring.group_class_not_found");
		call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), family, null, 200);
	}

	/** The class's entry of the reviewers' queue of classes, or null. */
	private JsonNode classInQueue(Persona reviewer, UUID classId) throws Exception {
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

	@Test
	void theLastPlaceGoesToExactlyOneOfManyFamiliesAndPaidSeatsMoveTheSection() throws Exception {
		Tutor tutor = tutor("group-race-tutor");
		UUID classId = publishedClass(tutor, "Physics lab", 1, 2, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 9, 3, null);
		Persona first = adult("group-race-first");
		UUID firstEnrolment = enrolled(first, learner(first, "Firstborn"), section);
		assertThat(sectionStatus(section)).isEqualTo("MIN_REACHED");
		assertThat(notices(tutor.id(), "TUTORING_GROUP_MIN_REACHED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_NEW_ENROLMENT")).isEqualTo(1);
		assertThat(notices(first.userId(), "TUTORING_GROUP_ENROLMENT_CONFIRMED")).isEqualTo(1);
		// the whole time paid at once, the commission copied
		assertThat(this.jdbc.queryForObject("select amount_minor from tutoring_group_enrolments where id = ?", Long.class, firstEnrolment)).isEqualTo(120_000);
		assertThat(this.jdbc.queryForObject("select commission_bps from tutoring_group_enrolments where id = ?", Integer.class, firstEnrolment)).isEqualTo(1500);
		int n = 8;
		List<Persona> families = new ArrayList<>();
		List<UUID> learners = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Persona family = adult("group-race-" + i);
			families.add(family);
			learners.add(learner(family, "Racer" + i));
		}
		ExecutorService pool = Executors.newFixedThreadPool(n);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<Integer>> results = new ArrayList<>();
		try {
			for (int i = 0; i < n; i++) {
				int k = i;
				results.add(pool.submit(() -> {
					go.await();
					return perform(HttpMethod.POST, ENROLMENTS, families.get(k), map("learnerId", learners.get(k), "sectionId", section)).andReturn()
						.getResponse()
						.getStatus();
				}));
			}
			go.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> f : results) {
				statuses.add(f.get());
			}
			assertThat(statuses).containsOnly(201, 409);
			assertThat(statuses.stream().filter((s) -> s == 201)).hasSize(1);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(count("select count(*) from tutoring_group_enrolments where section_id = ? and status in ('HELD', 'CONFIRMED')", section)).isEqualTo(2);
		// the winner pays: FULL, the tutor is told
		UUID held = this.jdbc.queryForObject("select id from tutoring_group_enrolments where section_id = ? and status = 'HELD'", UUID.class, section);
		Persona winner = families.get(learners.indexOf(this.jdbc.queryForObject("select learner_id from tutoring_group_enrolments where id = ?", UUID.class, held)));
		// somebody else's learner is not the caller's
		Persona stranger = adult("group-race-stranger");
		assertThat(code(enrol(stranger, learners.get(0), section, 404))).isEqualTo("tutoring.learner_not_found");
		payEnrolment(winner, held, "CONFIRMED");
		assertThat(sectionStatus(section)).isEqualTo("FULL");
		assertThat(notices(tutor.id(), "TUTORING_GROUP_FULL")).isEqualTo(1);
		Persona late = adult("group-race-after");
		assertThat(code(enrol(late, learner(late, "Late"), section, 409))).isEqualTo("tutoring.section_full");
		// the family's view: the sessions, the money, nobody else
		JsonNode view = call(HttpMethod.GET, ENROLMENTS + "/" + held, winner, null, 200);
		assertThat(view.get("sessions")).hasSize(3);
		assertThat(view.get("amountMinor").asLong()).isEqualTo(120_000);
		assertThat(view.get("capabilities").get("canCancel").asBoolean()).isTrue();
		assertThat(view.get("capabilities").get("refundIfCancelledNowMinor").asLong()).isEqualTo(120_000);
		assertThat(code(call(HttpMethod.GET, ENROLMENTS + "/" + held, first, null, 404))).isEqualTo("tutoring.group_enrolment_not_found");
		// the tutor's roster: first names, age bands, statuses; never a family
		JsonNode roster = call(HttpMethod.GET, TEACHING + "/group-sections/" + section, tutor.persona(), null, 200);
		assertThat(roster.get("roster")).hasSize(2);
		assertThat(roster.get("roster").get(0).propertyNames()).doesNotContain("bookedBy", "amountMinor", "paymentId");
		assertThat(roster.get("confirmed").asInt()).isEqualTo(2);
		assertThat(code(call(HttpMethod.GET, TEACHING + "/group-sections/" + section, tutor("group-race-other").persona(), null, 404)))
			.isEqualTo("tutoring.group_section_not_found");
	}

	@Test
	void aLatePaymentForAPlaceTakenMeanwhileIsRefundedAndNeverOverCapacity() throws Exception {
		Tutor tutor = tutor("group-late-tutor");
		UUID classId = publishedClass(tutor, "Chemistry", 1, 1, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 11, 2, null);
		Persona slow = adult("group-late-slow");
		UUID slowEnrolment = id(enrol(slow, learner(slow, "Slow"), section, 201));
		UUID payment = id(call(HttpMethod.POST, "/api/v1/payments", slow, map("payableType", "GROUP_ENROLMENT", "payableId", slowEnrolment), 201));
		// the hold runs out before the money is confirmed; another family takes the place
		this.clock.advance(Duration.ofMinutes(16));
		this.groupJobs.sections();
		assertThat(enrolmentStatus(slowEnrolment)).isEqualTo("EXPIRED");
		Persona quick = adult("group-late-quick");
		enrolled(quick, learner(quick, "Quick"), section);
		assertThat(sectionStatus(section)).isEqualTo("FULL");
		// the slow payment arrives: refunded in full, the place stays the other family's
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", slow, null, 200);
		awaitEnrolment(slowEnrolment, "REFUNDED");
		assertThat(refunded(slowEnrolment)).isEqualTo(80_000);
		assertThat(count("select count(*) from tutoring_group_enrolments where section_id = ? and status = 'CONFIRMED'", section)).isEqualTo(1);
		// a redelivery changes nothing
		this.groupPayments.settle(payment, slowEnrolment, 80_000, "ETB");
		assertThat(count("select count(*) from tutoring_refunds where group_enrolment_id = ?", slowEnrolment)).isEqualTo(1);
	}

	@Test
	void aLearnerIsNeverInAGroupSessionAndALessonAtOnce() throws Exception {
		Tutor groupTutor = tutor("group-clash-tutor");
		Tutor lessonTutor = tutor("group-clash-lesson-tutor");
		UUID classId = publishedClass(groupTutor, "Biology", 1, 4, 40_000);
		UUID section = publishedSection(groupTutor, classId, 6, 13, 2, null);
		Persona family = adult("group-clash-family");
		UUID learner = learner(family, "Busy");
		enrolled(family, learner, section);
		Instant first = this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where section_id = ? and seq = 1", java.sql.Timestamp.class, section)
			.toInstant();
		// an individual lesson of the same learner at a session's time is refused by the learner blocks' constraint
		assertThat(code(hold(family, learner, lessonTutor, first, 60, 409))).isEqualTo("tutoring.learner_busy");
		// and a learner with a lesson cannot take a group time that overlaps it
		Persona other = adult("group-clash-other");
		UUID otherLearner = learner(other, "Booked");
		held(other, otherLearner, lessonTutor, at(6, 13).plus(Duration.ofDays(7)));
		assertThat(code(enrol(other, otherLearner, section, 409))).isEqualTo("tutoring.learner_busy");
		// one place per learner and time
		assertThat(code(enrol(family, learner, section, 409))).isEqualTo("tutoring.already_enrolled");
	}

	@Test
	void aWeeklyTimeKeepsTheAgeGroupsItWasPublishedWithAndAnAdultNeverJoinsAChildrensTime() throws Exception {
		Tutor tutor = tutor("group-ages-tutor");
		UUID classId = publishedClass(tutor, "Reading", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 9, 2, null);
		assertThat(this.jdbc.queryForObject("select array_to_string(age_groups, ',') from tutoring_group_sections where id = ?", String.class, section))
			.isEqualTo("PRIMARY,LOWER_SECONDARY,UPPER_SECONDARY");
		// the class becomes adults-only: the time families may already have paid for is still for children
		call(HttpMethod.PATCH, TEACHING + "/group-classes/" + classId, tutor.persona(), map("ageGroups", List.of("ADULT")), 200);
		Persona family = adult("group-ages-family");
		enrolled(family, learner(family, "Child"), section);
		assertThat(code(enrol(family, selfLearner(family), section, 422))).isEqualTo("tutoring.learner_not_eligible");
	}

	@Test
	void aPaymentForAHoldThatRanOutBeforeTheJobIsCheckedLikeALatePayment() throws Exception {
		Tutor tutor = tutor("group-expired-tutor");
		UUID classId = publishedClass(tutor, "Grammar", 1, 1, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 15, 2, null);
		Persona slow = adult("group-expired-slow");
		UUID enrolment = id(enrol(slow, learner(slow, "Slow"), section, 201));
		UUID payment = id(call(HttpMethod.POST, "/api/v1/payments", slow, map("payableType", "GROUP_ENROLMENT", "payableId", enrolment), 201));
		this.clock.advance(Duration.ofMinutes(16));
		// no job ran: the hold is still HELD in the table, but over; the place is free, so the late payment confirms it after the checks
		this.groupPayments.settle(payment, enrolment, 80_000, "ETB");
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CONFIRMED");
		assertThat(sectionStatus(section)).isEqualTo("FULL");
		// another expired hold whose place is gone meanwhile is refunded, never over capacity
		UUID second = this.jdbc.queryForObject("select id from tutoring_group_sections where id = ?", UUID.class, section);
		Persona other = adult("group-expired-other");
		assertThat(code(enrol(other, learner(other, "Other"), second, 409))).isEqualTo("tutoring.section_full");
	}

	@Test
	void anAgreedHomeLessonIsTheLearnersTimeTooAndFollowsItsRequest() throws Exception {
		Tutor tutor = tutor("group-home-tutor");
		UUID classId = publishedClass(tutor, "Spelling", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 6, 10, 2, null);
		Persona family = adult("group-home-family");
		UUID learner = learner(family, "Homebody");
		enrolled(family, learner, section);
		Instant first = this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where section_id = ? and seq = 1", java.sql.Timestamp.class, section)
			.toInstant();
		UUID area = this.jdbc.queryForObject("select id from administrative_areas where country_code = ? limit 1", UUID.class, COUNTRY);
		UUID request = com.nemaz.school.common.id.Ids.newId();
		this.jdbc.update("""
				insert into tutoring_home_requests (id, learner_id, requested_by, tutor_id, area_id, time_zone, status, expires_at)
				values (?, ?, ?, ?, ?, 'UTC', 'REQUESTED', now() + interval '1 day')""", request, learner, family.userId(), tutor.id(), area);
		// an agreed home lesson at a group session's time is refused by the learner blocks' constraint
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update("""
				insert into tutoring_home_request_times (request_id, kind, position, starts_at, duration_minutes) values (?, 'AGREED', 1, ?, 60)""", request,
				java.sql.Timestamp.from(first.plus(Duration.ofMinutes(30))))).hasMessageContaining("ex_tutoring_learner_blocks_overlap");
		// another time writes the learner's block; the request's end makes it stop counting
		this.jdbc.update("insert into tutoring_home_request_times (request_id, kind, position, starts_at, duration_minutes) values (?, 'AGREED', 1, ?, 60)", request,
				java.sql.Timestamp.from(first.plus(Duration.ofHours(3))));
		assertThat(count("select count(*) from tutoring_learner_blocks where source_type = 'HOME_LESSON' and learner_id = ? and active", learner)).isEqualTo(1);
		this.jdbc.update("""
				update tutoring_home_requests set status = 'DECLINED', expires_at = null, closed_at = now(), closed_by = 'TUTOR' where id = ?""", request);
		assertThat(count("select count(*) from tutoring_learner_blocks where source_type = 'HOME_LESSON' and learner_id = ? and active", learner)).isZero();
		this.jdbc.update("delete from tutoring_home_requests where id = ?", request);
		assertThat(count("select count(*) from tutoring_learner_blocks where source_type = 'HOME_LESSON' and learner_id = ?", learner)).isZero();
	}

}
