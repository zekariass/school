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
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * M46 holds: who may hold a lesson, which lesson and when; the database's exclusion constraints decide clashes (parallel holds on one
 * slot: exactly one wins); holds run out and free the slot; the limits fail closed.
 */
@IntegrationTest
class TutoringBookingHoldTest extends BookingTestSupport {

	@Test
	void aVerifiedAdultHoldsAnOfferedSlotForTheirLearnerAndTheTutorsTimeIsTaken() throws Exception {
		Tutor tutor = tutor("hold-tutor");
		Persona family = adult("hold-family");
		UUID learner = learner(family, "Abel");
		Instant start = at(2, 10);
		Instant before = this.clock.instant();
		JsonNode held = hold(family, learner, tutor, start, 60, 201);
		assertThat(held.get("status").asString()).isEqualTo("HELD");
		assertThat(held.get("priceMinor").asLong()).isEqualTo(35_000);
		assertThat(held.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(held.get("timeZone").asString()).isEqualTo("UTC");
		assertThat(Instant.parse(held.get("endsAt").asString())).isEqualTo(start.plus(Duration.ofHours(1)));
		assertThat(Instant.parse(held.get("holdExpiresAt").asString())).isBetween(before.plus(Duration.ofMinutes(15)), this.clock.instant().plus(Duration.ofMinutes(15)));
		assertThat(held.get("payableType").asString()).isEqualTo("TUTORING_BOOKING");
		// the answer is kept by the idempotency store: no name in it
		assertThat(held.toString()).doesNotContain("Abel");
		UUID booking = id(held);
		assertThat(count("select count(*) from tutor_time_blocks where source_id = ? and active", booking)).isEqualTo(1);
		// the slot is gone from the directory's slots
		JsonNode slots = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id() + "/services/" + tutor.serviceId() + "/slots?duration=60&from="
				+ start.minus(Duration.ofHours(2)) + "&to=" + start.plus(Duration.ofHours(3)), family, null, 200);
		List<Instant> starts = new ArrayList<>();
		slots.get("slots").forEach((s) -> starts.add(Instant.parse(s.get("startsAt").asString())));
		assertThat(starts).doesNotContain(start, start.minus(Duration.ofMinutes(30)), start.plus(Duration.ofMinutes(30)))
			.contains(start.minus(Duration.ofHours(1)), start.plus(Duration.ofHours(1)));
		// another family cannot hold an overlapping time: the constraint answers
		Persona other = adult("hold-other");
		JsonNode clash = hold(other, learner(other, "Bethel"), tutor, start.plus(Duration.ofMinutes(30)), 60, 409);
		assertThat(code(clash)).isEqualTo("tutoring.slot_taken");
		// the same learner cannot be in two lessons at once (with another tutor)
		Tutor second = tutor("hold-second");
		assertThat(code(hold(family, learner, second, start, 30, 409))).isEqualTo("tutoring.learner_busy");
		// the family's list shows it with the learner's first name; a hold is never the tutor's lesson
		JsonNode list = call(HttpMethod.GET, BOOKINGS, family, null, 200);
		assertThat(list.get("items")).hasSize(1);
		assertThat(list.get("items").get(0).get("learner").get("firstName").asString()).isEqualTo("Abel");
		assertThat(list.get("items").get(0).get("capabilities").get("canPay").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, LESSONS, tutor.persona(), null, 200).get("items")).isEmpty();
		call(HttpMethod.GET, LESSONS + "/" + booking, tutor.persona(), null, 404);
		// nobody else reads it
		call(HttpMethod.GET, BOOKINGS + "/" + booking, other, null, 404);
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.booking.hold' and target_id = ?", booking)).isEqualTo(1);
	}

	@Test
	void aSlotTheServiceDoesNotOfferTheMinorsRuleAndTheSwitchesAreRefused() throws Exception {
		set("tutoring.holds_per_hour", 100);
		Persona family = adult("rule-family");
		UUID child = learner(family, "Child");
		UUID self = selfLearner(family);
		// a tutor who did not pass the checks for minors teaches adults only
		Tutor uncleared = tutor("rule-uncleared", 0, false);
		assertThat(code(hold(family, child, uncleared, at(2, 10), 60, 422))).isEqualTo("tutoring.learner_not_eligible");
		hold(family, self, uncleared, at(2, 10), 60, 201);
		// a service for adults only takes no child, one for children only no adult
		Tutor adultsOnly = tutor("rule-adults", 0, true, "ADULT");
		assertThat(code(hold(family, child, adultsOnly, at(3, 10), 60, 422))).isEqualTo("tutoring.learner_not_eligible");
		Tutor kidsOnly = tutor("rule-kids", 0, true, "PRIMARY");
		assertThat(code(hold(family, self, kidsOnly, at(3, 12), 60, 422))).isEqualTo("tutoring.learner_not_eligible");
		Tutor tutor = tutor("rule-tutor");
		// not on the half-hour grid, too far ahead, a length without a price, in the past
		assertThat(code(hold(family, child, tutor, at(2, 10).plus(Duration.ofMinutes(10)), 60, 422))).isEqualTo("tutoring.slot_not_offered");
		assertThat(code(hold(family, child, tutor, at(40, 10), 60, 422))).isEqualTo("tutoring.slot_not_offered");
		assertThat(code(hold(family, child, tutor, at(-1, 10), 60, 422))).isEqualTo("tutoring.slot_not_offered");
		assertThat(code(hold(family, child, tutor, at(2, 10), 45, 404))).isEqualTo("tutor.service_not_found");
		// somebody else's learner and an unknown service are 404
		Persona stranger = adult("rule-stranger");
		assertThat(code(hold(stranger, child, tutor, at(2, 10), 60, 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(code(call(HttpMethod.POST, BOOKINGS, family, map("learnerId", child, "tutorId", tutor.id(), "serviceId", UUID.randomUUID(), "durationMinutes", 60,
				"startsAt", at(2, 10).toString()), 404))).isEqualTo("tutor.service_not_found");
		// a paused service and a tutor out of the directory are not bookable
		this.jdbc.update("update tutor_services set status = 'PAUSED' where id = ?", tutor.serviceId());
		assertThat(code(hold(family, child, tutor, at(2, 10), 60, 404))).isEqualTo("tutor.service_not_found");
		this.jdbc.update("update tutor_services set status = 'ACTIVE' where id = ?", tutor.serviceId());
		this.jdbc.update("update tutor_profiles set listing_status = 'SUSPENDED' where user_id = ?", tutor.id());
		assertThat(code(hold(family, child, tutor, at(2, 10), 60, 404))).isEqualTo("tutor.service_not_found");
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED' where user_id = ?", tutor.id());
		// payments off: nothing can be held
		set("tutoring.payments_enabled", false);
		assertThat(code(hold(family, child, tutor, at(2, 10), 60, 409))).isEqualTo("tutoring.payments_disabled");
		set("tutoring.payments_enabled", true);
		// the marketplace off, an adult who is not verified, a student
		set("tutoring.enabled", false);
		assertThat(code(hold(family, child, tutor, at(2, 10), 60, 403))).isEqualTo("tutoring.disabled");
		set("tutoring.enabled", true);
		assertThat(code(hold(this.personas.newUser("rule-unverified"), child, tutor, at(2, 10), 60, 403))).isEqualTo("tutoring.not_available");
		Persona student = this.personas.get(com.nemaz.school.support.Personas.Name.STUDENT_A1);
		assertThat(code(hold(student, child, tutor, at(2, 10), 60, 404))).isEqualTo("tutoring.not_found");
		hold(family, child, tutor, at(2, 10), 60, 201);
	}

	@Test
	void aLinkedChildWithoutTheBookAndPayPermissionIsNoLearner() throws Exception {
		Tutor tutor = tutor("link-tutor");
		Persona guardian = adult("link-guardian");
		UUID child = linkedChild(guardian, "Linked");
		UUID learner = id(linkedLearner(guardian, child));
		this.jdbc.update("update student_guardians set can_book_and_pay = false where student_id = ? and guardian_id = ?", child, guardian.userId());
		assertThat(code(hold(guardian, learner, tutor, at(2, 10), 60, 404))).isEqualTo("tutoring.learner_not_found");
		this.jdbc.update("update student_guardians set can_book_and_pay = true where student_id = ? and guardian_id = ?", child, guardian.userId());
		hold(guardian, learner, tutor, at(2, 10), 60, 201);
	}

	@Test
	void parallelHoldsOnOneSlotLetExactlyOneWin() throws Exception {
		Tutor tutor = tutor("race-tutor", 15, true);
		Instant start = at(3, 9);
		int n = 8;
		List<Persona> families = new ArrayList<>();
		List<UUID> learners = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Persona family = adult("race-family-" + i);
			families.add(family);
			learners.add(learner(family, "Racer" + i));
		}
		ExecutorService pool = Executors.newFixedThreadPool(n);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<Integer>> results = new ArrayList<>();
		try {
			for (int i = 0; i < n; i++) {
				int k = i;
				// half ask for the start itself, half for a start half an hour later that overlaps it (with the buffer)
				Instant mine = (k % 2 == 0) ? start : start.plus(Duration.ofMinutes(30));
				results.add(pool.submit(() -> {
					go.await();
					return perform(HttpMethod.POST, BOOKINGS, families.get(k), map("learnerId", learners.get(k), "tutorId", tutor.id(), "serviceId",
							tutor.serviceId(), "durationMinutes", 60, "startsAt", mine.toString())).andReturn().getResponse().getStatus();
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
		assertThat(count("select count(*) from tutor_time_blocks where tutor_id = ? and active", tutor.id())).isEqualTo(1);
		assertThat(count("select count(*) from tutoring_bookings where tutor_id = ? and status = 'HELD'", tutor.id())).isEqualTo(1);
	}

	@Test
	void aHoldRunsOutFreesTheSlotAndCannotBePaid() throws Exception {
		Tutor tutor = tutor("expiry-tutor");
		Persona family = adult("expiry-family");
		Instant start = at(2, 14);
		UUID booking = held(family, learner(family, "Expiring"), tutor, start);
		// fourteen minutes later the hold still stands
		this.clock.advance(Duration.ofMinutes(14));
		assertThat(this.jobs.expireHolds()).isZero();
		Persona other = adult("expiry-other");
		UUID otherLearner = learner(other, "Waiting");
		assertThat(code(hold(other, otherLearner, tutor, start, 60, 409))).isEqualTo("tutoring.slot_taken");
		// at its end the slot is free at once (the next hold of the tutor releases it), before the job runs
		this.clock.advance(Duration.ofMinutes(1));
		JsonNode taken = hold(other, otherLearner, tutor, start, 60, 201);
		assertThat(status(booking)).isEqualTo("EXPIRED");
		assertThat(count("select count(*) from tutor_time_blocks where source_id = ? and active", booking)).isZero();
		// the expired hold cannot be paid
		assertThat(code(startPayment(family, booking, 409))).isEqualTo("tutoring.hold_expired");
		// the job expires the others
		Persona thirdFamily = adult("expiry-third");
		UUID third = held(thirdFamily, learner(thirdFamily, "Third"), tutor, at(3, 10));
		this.clock.advance(Duration.ofMinutes(16));
		assertThat(this.jobs.expireHolds()).isGreaterThanOrEqualTo(1);
		assertThat(status(third)).isEqualTo("EXPIRED");
		assertThat(status(id(taken))).isEqualTo("EXPIRED");
	}

	@Test
	void holdsAreLimitedPerAdultAndTheLimitsFailClosed() throws Exception {
		Tutor tutor = tutor("limit-tutor");
		Persona family = adult("limit-family");
		set("tutoring.max_live_holds", 2);
		UUID a = learner(family, "One");
		UUID b = learner(family, "Two");
		UUID c = learner(family, "Three");
		held(family, a, tutor, at(2, 8));
		held(family, b, tutor, at(2, 10));
		assertThat(code(hold(family, c, tutor, at(2, 12), 60, 409))).isEqualTo("tutoring.too_many_holds");
		set("tutoring.holds_per_hour", 3);
		assertThat(code(hold(family, c, tutor, at(2, 14), 60, 429))).isEqualTo("tutoring.rate_limited");
		// Redis down: the hold limit refuses (503) and nothing is written
		Persona other = adult("limit-other");
		UUID learner = learner(other, "Down");
		this.rateLimits.set(State.DOWN);
		int before = count("select count(*) from tutoring_bookings");
		assertThat(perform(HttpMethod.POST, BOOKINGS, other, map("learnerId", learner, "tutorId", tutor.id(), "serviceId", tutor.serviceId(), "durationMinutes", 60,
				"startsAt", at(2, 16).toString())).andReturn().getResponse().getStatus()).isEqualTo(503);
		assertThat(count("select count(*) from tutoring_bookings")).isEqualTo(before);
		this.rateLimits.restore();
	}

}
