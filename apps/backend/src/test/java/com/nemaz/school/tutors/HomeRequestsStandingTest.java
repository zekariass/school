package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.HomeRequestService;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * When a tutor loses standing the arrangements end (M48 review S1), and the concurrent cases of the agreement: two acceptances racing for the same
 * time (the exclusion constraint decides) and an acceptance racing a cancellation (whichever order, the request ends cancelled with no block and no
 * address).
 */
@IntegrationTest
class HomeRequestsStandingTest extends HomeRequestTestSupport {

	@Autowired
	HomeRequestService requests;

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	TransactionTemplate tx;

	private void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
		for (int i = 0; i < 150 && !condition.getAsBoolean(); i++) {
			Thread.sleep(100);
		}
		assertThat(condition.getAsBoolean()).as("the listener finished").isTrue();
	}

	private int blocks(UUID tutor) {
		return this.jdbc.queryForObject("select count(*) from tutor_time_blocks where source_type = 'HOME_LESSON' and tutor_id = ?", Integer.class, tutor);
	}

	private void publish(UUID tutor, TutorListingChanged.Reason reason) {
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new TutorListingChanged(tutor, reason, false, Instant.now())));
	}

	@Test
	void aSuspendedTutorsLiveRequestsEndTheAddressesAreErasedAndTheFamiliesAreToldOnce() throws Exception {
		World a = world("standing");
		World b = withAnotherFamily(a, "standing-b");
		World c = withAnotherFamily(a, "standing-c");
		UUID accepted = accepted(a);
		call(HttpMethod.PUT, HOME + "/" + accepted + "/address", a.family(), map("address", "Standing street 4"), 204);
		UUID requested = id(call(HttpMethod.POST, HOME, b.family(), body(b, time(day(8), 60)), 201), "id");
		UUID proposed = id(call(HttpMethod.POST, HOME, c.family(), body(c, time(day(9), 60)), 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + proposed + "/propose", a.tutor(), map("proposedTimes", List.of(time(day(10), 60))), 200);
		assertThat(blocks(a.tutor().userId())).isEqualTo(2);

		Persona reviewer = reviewer("standing-reviewer");
		call(HttpMethod.POST, REVIEW + "/" + a.tutor().userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 204);
		await(() -> "CANCELLED".equals(dbStatus(accepted)) && "CANCELLED".equals(dbStatus(requested)) && "CANCELLED".equals(dbStatus(proposed)));
		for (UUID id : List.of(accepted, requested, proposed)) {
			assertThat(this.jdbc.queryForMap("select closed_by, reason_code from tutoring_home_requests where id = ?", id)).containsEntry("closed_by", "SYSTEM")
				.containsEntry("reason_code", "UNAVAILABLE");
		}
		assertThat(envelope(accepted)).isNull();
		assertThat(blocks(a.tutor().userId())).isZero();
		assertThat(notices(a.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		assertThat(notices(b.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		assertThat(notices(c.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		// idempotent: a second delivery changes nothing and tells nobody again
		assertThat(this.requests.endRequestsOfTutor(a.tutor().userId())).isZero();
		publish(a.tutor().userId(), TutorListingChanged.Reason.SUSPENDED);
		Thread.sleep(1500);
		assertThat(notices(a.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		// a suspended tutor reads nothing of it (list, one, propose) and nothing of the address
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME, a.tutor(), null, 404))).isEqualTo("tutoring.not_found");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + accepted, a.tutor(), null, 404))).isEqualTo("tutoring.not_found");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + accepted + "/address", a.tutor(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		// the family sees what happened, in the system's words
		assertThat(call(HttpMethod.GET, HOME + "/" + accepted, a.family(), null, 200).get("closedBy").asString()).isEqualTo("SYSTEM");
	}

	@Test
	void aTutorWhoLosesTheMinorsRequirementsLosesTheChildrensRequestsOnly() throws Exception {
		World w = world("minors-loss");
		World adultFamily = withAnotherFamily(w, "minors-loss-adult");
		UUID selfLearner = id(call(HttpMethod.POST, LEARNERS, adultFamily.family(), map("kind", "SELF"), 201), "id");
		UUID child = accepted(w);
		var forAdult = new java.util.LinkedHashMap<>(valid(adultFamily));
		forAdult.put("learnerId", selfLearner);
		forAdult.put("preferredTimes", List.of(time(day(12), 60)));
		UUID adult = id(call(HttpMethod.POST, HOME, adultFamily.family(), forAdult, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + adult + "/accept", w.tutor(), null, 200);
		// the platform now requires a clearance that this tutor lacks: the verification of the tutor changed
		this.jdbc.update("update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE'");
		publish(w.tutor().userId(), TutorListingChanged.Reason.VERIFICATION_CHANGED);
		await(() -> "CANCELLED".equals(dbStatus(child)));
		assertThat(dbStatus(adult)).isEqualTo("ACCEPTED");
		assertThat(blocks(w.tutor().userId())).isEqualTo(1);
		assertThat(notices(w.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		assertThat(notices(adultFamily.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isZero();
	}

	@Test
	void twoAcceptancesRacingForTheSameTimeLeaveExactlyOneAgreement() throws Exception {
		World a = world("race-accept");
		World b = withAnotherFamily(a, "race-accept-b");
		UUID first = asked(a);
		UUID second = id(call(HttpMethod.POST, HOME, b.family(), valid(b), 201), "id");
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Callable<Integer>> calls = List.of(() -> acceptWhenReleased(go, a.tutor(), first), () -> acceptWhenReleased(go, a.tutor(), second));
			List<Future<Integer>> results = calls.stream().map(pool::submit).toList();
			go.countDown();
			List<Integer> statuses = List.of(results.get(0).get(), results.get(1).get());
			assertThat(statuses).containsExactlyInAnyOrder(200, 409);
		}
		finally {
			pool.shutdownNow();
		}
		// the one that lost stays open, the one that won holds its blocks, and no two blocks of the tutor overlap
		assertThat(List.of(dbStatus(first), dbStatus(second))).containsExactlyInAnyOrder("ACCEPTED", "REQUESTED");
		assertThat(blocks(a.tutor().userId())).isEqualTo(2);
	}

	@Test
	void anAcceptanceRacingACancellationEndsCancelledWithNoBlockAndNoAddress() throws Exception {
		World w = world("race-cancel");
		for (int i = 0; i < 3; i++) {
			World f = withAnotherFamily(w, "race-cancel-" + i);
			UUID id = id(call(HttpMethod.POST, HOME, f.family(), body(f, time(day(3 + i), 60)), 201), "id");
			ExecutorService pool = Executors.newFixedThreadPool(2);
			try {
				CountDownLatch go = new CountDownLatch(1);
				Future<Integer> accept = pool.submit(() -> acceptWhenReleased(go, w.tutor(), id));
				Future<Integer> cancel = pool.submit(() -> {
					go.await();
					return perform(HttpMethod.POST, HOME + "/" + id + "/cancel", f.family(), null).andReturn().getResponse().getStatus();
				});
				go.countDown();
				int accepted = accept.get();
				int cancelled = cancel.get();
				// the family's cancel always succeeds (before or after the acceptance); the acceptance succeeds only if it came first
				assertThat(cancelled).isEqualTo(200);
				assertThat(accepted).isIn(200, 409);
			}
			finally {
				pool.shutdownNow();
			}
			assertThat(dbStatus(id)).isEqualTo("CANCELLED");
			assertThat(envelope(id)).isNull();
			assertThat(this.jdbc.queryForObject("""
					select count(*) from tutor_time_blocks where source_type = 'HOME_LESSON'
					   and source_id in (select id from tutoring_home_request_times where request_id = ?)""", Integer.class, id)).isZero();
		}
	}

	private int acceptWhenReleased(CountDownLatch go, Persona tutor, UUID id) throws Exception {
		go.await();
		return perform(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", tutor, null).andReturn().getResponse().getStatus();
	}

	private int notices(UUID user, String type) {
		return this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = ?", Integer.class, user, type);
	}

}
