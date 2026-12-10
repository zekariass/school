package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import com.nemaz.school.tutoring.application.HomeRequestMaintenance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The address of a home tutorial (M48): given only after the tutor accepts, stored only as an envelope, readable only by the accepted tutor and
 * the requesting adult while the arrangement is on and until the retention window ends, erased when it ends, every read audited and rate
 * limited, and failing closed when the limiter's backend is down.
 */
@IntegrationTest
class HomeAddressTest extends HomeRequestTestSupport {

	private static final String ADDRESS = "Bole Medhanialem, house 12, behind the blue gate";

	@Autowired
	HomeRequestMaintenance maintenance;

	@Autowired
	ControllableRateLimitStore store;

	@AfterEach
	void redisBack() {
		this.store.restore();
	}

	private Instant lastEnd(UUID id) {
		return this.jdbc.queryForObject("select last_lesson_end_at from tutoring_home_requests where id = ?", java.sql.Timestamp.class, id).toInstant();
	}

	@Test
	void theAddressIsGivenOnlyAfterTheTutorAcceptsAndIsStoredOnlyAsAnEnvelope() throws Exception {
		World w = world("addr");
		UUID id = asked(w);
		assertThat(code(call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 409))).isEqualTo("tutoring.home_request_state");
		assertThat(code(call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		// nothing to read yet, for the tutor either
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		// too short, too long, empty
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "1 a"), 400);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "x".repeat(301)), 400);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "   "), 400);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map(), 400);
		// a tutor is not a verified adult on the family's side
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.tutor(), map("address", ADDRESS), 403);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);

		// the database holds an envelope: v1, the key id, a nonce and the ciphertext; never the words
		String envelope = envelope(id);
		assertThat(envelope).startsWith("v1.t1.").doesNotContain("Bole").doesNotContain("blue").doesNotContain("house");
		assertThat(this.jdbc.queryForObject("select to_jsonb(r)::text from tutoring_home_requests r where id = ?", String.class, id)).doesNotContain("Bole");

		// both sides read it, with no-store; a request or a list never carries it
		for (Persona reader : List.of(w.family(), w.tutor())) {
			String url = (reader == w.family() ? HOME : TUTOR_HOME) + "/" + id + "/address";
			var response = perform(HttpMethod.GET, url, reader, null).andReturn().getResponse();
			assertThat(response.getStatus()).isEqualTo(200);
			assertThat(response.getHeader("Cache-Control")).contains("no-store");
			JsonNode view = this.json.readTree(response.getContentAsString());
			assertThat(view.get("address").asString()).isEqualTo(ADDRESS);
			// the family's window is the retention period after the last lesson, the tutor's a short grace; only the tutor is given the requester's name
			boolean tutorSide = reader == w.tutor();
			assertThat(view.get("readableUntil").asString()).isEqualTo(lastEnd(id).plus(tutorSide ? Duration.ofHours(2) : Duration.ofDays(30)).toString());
			assertThat(absent(view, "requesterName")).isEqualTo(!tutorSide);
		}
		for (String url : List.of(HOME + "/" + id, HOME, TUTOR_HOME + "/" + id, TUTOR_HOME)) {
			Persona who = url.startsWith(HOME) ? w.family() : w.tutor();
			assertThat(call(HttpMethod.GET, url, who, null, 200).toString()).doesNotContain("Bole").doesNotContain("house 12");
		}
		assertThat(call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200).get("addressGiven").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("addressShared").asBoolean()).isTrue();

		// a correction replaces it (a fresh nonce) and the old one is gone
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "Bole Medhanialem, house 14, behind the red gate"), 204);
		assertThat(envelope(id)).isNotEqualTo(envelope);
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 200).get("address").asString()).contains("house 14");
	}

	@Test
	void everyReadAndEveryChangeIsAuditedWithIdsOnly() throws Exception {
		World w = world("audit");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);
		int before = count("tutoring.home_address.read");
		call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 200);
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 200);
		assertThat(count("tutoring.home_address.read")).isEqualTo(before + 2);
		assertThat(count("tutoring.home_address.set")).isGreaterThanOrEqualTo(1);
		String all = String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutoring.home_%'",
				String.class));
		assertThat(all).doesNotContain("Bole").doesNotContain("house");
		// a refused read (not yours) is not a read
		Persona stranger = listedTutor("audit-stranger", "Maths");
		call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", stranger, null, 404);
		assertThat(count("tutoring.home_address.read")).isEqualTo(before + 2);
	}

	@Test
	void nobodyElseReadsOrGivesTheAddress() throws Exception {
		World w = world("others");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);
		Persona otherFamily = family("others-family");
		Persona otherTutor = listedTutor("others-tutor", "Maths");
		Persona student = this.personas.get(com.nemaz.school.support.Personas.Name.STUDENT_A1);
		UUID school = this.personas.newSchool("home-address-school-" + UUID.randomUUID().toString().substring(0, 8));
		Persona schoolAdmin = this.personas.schoolAdmin(school, "home-address-admin");
		Persona platformAdmin = this.personas.platformAdmin();
		for (Persona p : List.of(otherFamily, otherTutor, student, schoolAdmin, platformAdmin)) {
			for (String url : List.of(HOME + "/" + id + "/address", TUTOR_HOME + "/" + id + "/address")) {
				var response = perform(HttpMethod.GET, url, p, null).andReturn().getResponse();
				assertThat(response.getStatus()).as(url).isIn(403, 404);
				assertThat(response.getContentAsString()).doesNotContain("Bole");
			}
			var put = perform(HttpMethod.PUT, HOME + "/" + id + "/address", p, map("address", "Somewhere else 1")).andReturn().getResponse();
			assertThat(put.getStatus()).isIn(403, 404);
		}
		// the tutor cannot read through the family's endpoint nor the family through the tutor's
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.tutor(), null, 403);
		call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.family(), null, 404);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where address_envelope like 'v1.%'", Integer.class)).isEqualTo(1);
	}

	@Test
	void theAddressIsReadableUntilTheRetentionWindowAfterTheLastLessonAndThenErasedByTheJob() throws Exception {
		World w = world("window");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);
		Instant end = lastEnd(id);
		// just after the last lesson the tutor still reads it; a day later only the family does; the job leaves it
		this.clock.moveTo(end.plus(Duration.ofMinutes(90)));
		call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 200);
		this.clock.moveTo(end.plus(Duration.ofHours(3)));
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("capabilities").get("canReadAddress").asBoolean()).isFalse();
		this.clock.moveTo(end.plus(Duration.ofDays(29)));
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 200);
		assertThat(this.maintenance.retain()).isZero();
		assertThat(envelope(id)).isNotNull();
		// the window passes: nobody reads it, nobody gives it, and the job erases it and ends the request
		this.clock.moveTo(end.plus(Duration.ofDays(30)).plusSeconds(60));
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		assertThat(code(call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		assertThat(code(call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 409))).isEqualTo("tutoring.home_request_state");
		assertThat(this.maintenance.retain()).isEqualTo(1);
		assertThat(envelope(id)).isNull();
		assertThat(dbStatus(id)).isEqualTo("COMPLETED");
		assertThat(this.jdbc.queryForObject("select closed_by from tutoring_home_requests where id = ?", String.class, id)).isEqualTo("SYSTEM");
		assertThat(this.maintenance.retain()).isZero();
		assertThat(count("tutoring.home_address.erase")).isGreaterThanOrEqualTo(1);
	}

	@Test
	void theRetentionPeriodIsASettingAndTheRequirementsTextOfAnEndedRequestGoesWithIt() throws Exception {
		World w = world("setting");
		set("tutoring.home_address_retention_days", 10);
		var body = new java.util.LinkedHashMap<>(valid(w));
		body.put("requirements", "My child is shy and needs patience");
		UUID id = id(call(HttpMethod.POST, HOME, w.family(), body, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);
		Instant end = lastEnd(id);
		this.clock.moveTo(end.plus(Duration.ofDays(9)));
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 200);
		this.clock.moveTo(end.plus(Duration.ofDays(11)));
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 404);
		// a request that ended keeps its requirements text for the retention period only
		World b = withAnotherFamily(w, "setting-b");
		var again = new java.util.LinkedHashMap<>(valid(b));
		again.put("requirements", "Needs a quiet room");
		this.clock.reset();
		UUID second = id(call(HttpMethod.POST, HOME, b.family(), again, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/decline", w.tutor(), map("reasonCode", "OTHER"), 200);
		assertThat(this.jdbc.queryForObject("select requirements from tutoring_home_requests where id = ?", String.class, second)).isEqualTo("Needs a quiet room");
		this.clock.advance(Duration.ofDays(9));
		this.maintenance.retain();
		assertThat(this.jdbc.queryForObject("select requirements from tutoring_home_requests where id = ?", String.class, second)).isNotNull();
		this.clock.advance(Duration.ofDays(2));
		this.maintenance.retain();
		assertThat(this.jdbc.queryForObject("select requirements from tutoring_home_requests where id = ?", String.class, second)).isNull();
	}

	@Test
	void theAddressIsErasedTheMomentTheArrangementEnds() throws Exception {
		World w = world("ends");
		UUID cancelled = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + cancelled + "/address", w.family(), map("address", ADDRESS), 204);
		call(HttpMethod.POST, HOME + "/" + cancelled + "/cancel", w.family(), null, 200);
		assertThat(envelope(cancelled)).isNull();
		call(HttpMethod.GET, TUTOR_HOME + "/" + cancelled + "/address", w.tutor(), null, 404);
		call(HttpMethod.PUT, HOME + "/" + cancelled + "/address", w.family(), map("address", ADDRESS), 409);

		UUID byTutor = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + byTutor + "/address", w.family(), map("address", ADDRESS), 204);
		call(HttpMethod.POST, TUTOR_HOME + "/" + byTutor + "/cancel", w.tutor(), null, 200);
		assertThat(envelope(byTutor)).isNull();

		UUID completed = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + completed + "/address", w.family(), map("address", ADDRESS), 204);
		this.clock.moveTo(day(4).plus(Duration.ofHours(3)));
		call(HttpMethod.POST, TUTOR_HOME + "/" + completed + "/complete", w.tutor(), null, 200);
		assertThat(envelope(completed)).isNull();
		call(HttpMethod.GET, HOME + "/" + completed + "/address", w.family(), null, 404);
	}

	@Test
	void aTutorWhoIsNoLongerInGoodStandingOrAChildWhoseLinkNoLongerHoldsReadsNothing() throws Exception {
		World w = world("standing");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);
		this.jdbc.update("update tutor_profiles set verification_status = 'SUSPENDED' where user_id = ?", w.tutor().userId());
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		// the family still reads their own address; the suspended tutor can no longer accept
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 200);
		this.jdbc.update("update tutor_profiles set verification_status = 'VERIFIED' where user_id = ?", w.tutor().userId());
		call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 200);
		// a child: the minors requirement that the tutor lacks closes the address and the request to them (the learner of this request is a child)
		this.jdbc.update("update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE'");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 404))).isEqualTo("tutoring.home_address_not_found");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 404))).isEqualTo("tutoring.home_request_not_found");
		assertThat(call(HttpMethod.GET, TUTOR_HOME, w.tutor(), null, 200).get("items")).isEmpty();
		call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 200);
		this.jdbc.update("update verification_requirements set required_for_minors = false");

		// a linked child: once the link is restricted neither side reads the address
		UUID school = this.personas.newSchool("home-addr-linked-" + UUID.randomUUID().toString().substring(0, 8));
		UUID child = this.personas.newStudent(school, "AddrLinkedKid");
		this.personas.setDateOfBirth(child, java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(10));
		this.personas.linkGuardian(child, w.family().userId(), "ACTIVE", false);
		UUID learner = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "LINKED", "studentId", child), 201), "id");
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		var linked = new java.util.LinkedHashMap<>(valid(w));
		linked.put("learnerId", learner);
		UUID second = id(call(HttpMethod.POST, HOME, w.family(), linked, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/accept", w.tutor(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + second + "/address", w.family(), map("address", ADDRESS), 204);
		call(HttpMethod.GET, TUTOR_HOME + "/" + second + "/address", w.tutor(), null, 200);
		this.jdbc.update("update student_guardians set custody_restricted = true where student_id = ? and guardian_id = ?", child, w.family().userId());
		call(HttpMethod.GET, TUTOR_HOME + "/" + second + "/address", w.tutor(), null, 404);
		call(HttpMethod.GET, HOME + "/" + second + "/address", w.family(), null, 404);
		call(HttpMethod.PUT, HOME + "/" + second + "/address", w.family(), map("address", ADDRESS), 404);
		// a link that ends for good removes the learner and with it the request and the sealed address
		this.jdbc.update("delete from tutoring_learners where id = ?", learner);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where id = ?", Integer.class, second)).isZero();
	}

	@Test
	void addressReadsAreRateLimitedAndEverythingFailsClosedWhenTheLimitersBackendIsDown() throws Exception {
		World w = world("limit");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", ADDRESS), 204);
		for (int i = 0; i < 60; i++) {
			call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 200);
		}
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", w.tutor(), null, 429))).isEqualTo("tutoring.rate_limited");

		// Redis down: no read, no write, no new request, and nothing is stored or audited
		int reads = count("tutoring.home_address.read");
		String stored = envelope(id);
		this.store.set(State.DOWN);
		assertThat(code(call(HttpMethod.GET, HOME + "/" + id + "/address", w.family(), null, 503))).isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "Changed while down 12"), 503))).isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), valid(w), 503))).isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/cancel", w.tutor(), null, 503))).isEqualTo("rate_limit.unavailable");
		this.store.restore();
		assertThat(count("tutoring.home_address.read")).isEqualTo(reads);
		assertThat(envelope(id)).isEqualTo(stored);
		assertThat(dbStatus(id)).isEqualTo("ACCEPTED");
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where requested_by = ?", Integer.class, w.family().userId())).isEqualTo(1);
	}

	private int count(String action) {
		return this.jdbc.queryForObject("select count(*) from audit_logs where action = ?", Integer.class, action);
	}

}
