package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.HomeRequestMaintenance;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Home tutorials, M48: every state move, who may do what, the limits and the expiry. No money anywhere: the module has no price, payment or
 * commission column (checked against the schema).
 */
@IntegrationTest
class HomeRequestsTest extends HomeRequestTestSupport {

	@Autowired
	HomeRequestMaintenance maintenance;

	// --- the happy path -------------------------------------------------------------------------------

	@Test
	void aFamilyAsksTheTutorSeesOnlyTheLearnerFirstNameAgeBandAndGradeAndAcceptsASubset() throws Exception {
		World w = world("happy");
		JsonNode c = call(HttpMethod.POST, HOME, w.family(), body(w, time(day(3), 60), time(day(4), 90)), 201);
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), body(w, time(day(5), 60)), 409))).isEqualTo("tutoring.home_request_exists");
		UUID id = id(c, "id");
		// the create answer is ids and state only (it is kept by the idempotency store)
		assertThat(c.propertyNames()).containsExactlyInAnyOrder("id", "status", "expiresAt");
		assertThat(c.get("status").asString()).isEqualTo("REQUESTED");

		JsonNode family = call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200);
		assertThat(family.get("status").asString()).isEqualTo("REQUESTED");
		assertThat(family.get("learner").get("firstName").asString()).startsWith("Child");
		assertThat(family.get("preferredTimes")).hasSize(2);
		assertThat(family.get("capabilities").get("canCancel").asBoolean()).isTrue();
		assertThat(family.get("capabilities").get("canGiveAddress").asBoolean()).isFalse();
		assertThat(family.get("addressGiven").asBoolean()).isFalse();

		// the tutor reads the learner as a first name, an age band and a grade: no family, no learner id, no address
		JsonNode tutor = call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200);
		assertThat(tutor.get("learner").get("firstName").asString()).startsWith("Child");
		assertThat(tutor.get("learner").get("ageBand").asString()).isEqualTo("FROM_6_TO_9");
		assertThat(tutor.get("learner").propertyNames()).doesNotContain("id", "ageYears", "birthYear", "birthMonth", "studentId");
		assertThat(tutor.toString()).doesNotContain(w.family().userId().toString()).doesNotContain(w.learnerId().toString());
		assertThat(tutor.propertyNames()).doesNotContain("requestedBy", "learnerId", "tutorId", "address");
		assertThat(tutor.get("capabilities").get("canAccept").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, TUTOR_HOME, w.tutor(), null, 200).get("items")).hasSize(1);
		assertThat(call(HttpMethod.GET, HOME + "?status=ACCEPTED", w.family(), null, 200).get("items")).isEmpty();
		assertThat(call(HttpMethod.GET, HOME, w.family(), null, 200).get("items")).hasSize(1);

		// accepting a time that was not offered, or with another length, is refused
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), map("agreedTimes", List.of(time(day(3), 90))), 400);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), map("agreedTimes", List.of(time(day(9), 60))), 400);
		JsonNode accepted = call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), map("agreedTimes", List.of(time(day(4), 90))), 200);
		assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
		assertThat(accepted.get("agreedTimes")).hasSize(1);
		assertThat(accepted.get("agreedTimes").get(0).get("durationMinutes").asInt()).isEqualTo(90);
		assertThat(absent(accepted, "expiresAt")).isTrue();
		JsonNode seen = call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200);
		assertThat(seen.get("status").asString()).isEqualTo("ACCEPTED");
		assertThat(seen.get("capabilities").get("canGiveAddress").asBoolean()).isTrue();
		// accepted once: the tutor cannot accept, decline or propose again
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_request_state");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", w.tutor(), map("reasonCode", "NOT_AVAILABLE"), 409))).isEqualTo("tutoring.home_request_state");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(8), 60))), 409)))
			.isEqualTo("tutoring.home_request_state");
		// complete: not before the first lesson, then the tutor ends the arrangement
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/complete", w.tutor(), null, 409))).isEqualTo("tutoring.home_not_finished");
		this.clock.moveTo(day(4).plus(Duration.ofHours(3)));
		JsonNode done = call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/complete", w.tutor(), null, 200);
		assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
		assertThat(done.get("closedBy").asString()).isEqualTo("TUTOR");
		assertThat(code(call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 409))).isEqualTo("tutoring.home_request_state");
		// a completed request shows the tutor neither the requirements nor an address
		assertThat(absent(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200), "requirements")).isTrue();
	}

	@Test
	void aRepeatedCreateWithTheSameIdempotencyKeyMakesOneRequestAndAnswersWithIdsOnly() throws Exception {
		World w = world("idem");
		String key = UUID.randomUUID().toString();
		var first = post(HOME, w.family(), valid(w), key).andReturn().getResponse();
		var second = post(HOME, w.family(), valid(w), key).andReturn().getResponse();
		assertThat(first.getStatus()).isEqualTo(201);
		assertThat(second.getStatus()).isEqualTo(201);
		assertThat(this.json.readTree(second.getContentAsString())).isEqualTo(this.json.readTree(first.getContentAsString()));
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where tutor_id = ?", Integer.class, w.tutor().userId())).isEqualTo(1);
		assertThat(first.getContentAsString()).doesNotContain("Child");
	}

	@Test
	void bothSidesSeeTheFamilysAreaByNameInTheReadersLanguageWithEnglishAsTheFallback() throws Exception {
		World w = world("areaname");
		this.jdbc.update("update administrative_areas set name_i18n = '{\"en\": \"Bole\", \"am\": \"ቦሌ\"}'::jsonb where id = ?", w.familyArea());
		UUID id = id(call(HttpMethod.POST, HOME, w.family(), body(w, time(day(3), 60)), 201), "id");

		assertThat(call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200).get("areaName").asString()).isEqualTo("Bole");
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("areaName").asString()).isEqualTo("Bole");
		assertThat(call(HttpMethod.GET, HOME, w.family(), null, 200).get("items").get(0).get("areaName").asString()).isEqualTo("Bole");
		assertThat(call(HttpMethod.GET, TUTOR_HOME, w.tutor(), null, 200).get("items").get(0).get("areaName").asString()).isEqualTo("Bole");

		// the reader's language (Accept-Language), else English
		assertThat(areaNameIn(HOME + "/" + id, w.family(), "am")).isEqualTo("ቦሌ");
		assertThat(areaNameIn(TUTOR_HOME + "/" + id, w.tutor(), "am")).isEqualTo("ቦሌ");
		assertThat(areaNameIn(HOME + "/" + id, w.family(), "fr")).isEqualTo("Bole");

		// an area with no usable name has none (the id is still there), and the tutor's view still never names the family
		this.jdbc.update("update administrative_areas set name_i18n = '{}'::jsonb where id = ?", w.familyArea());
		JsonNode nameless = call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200);
		assertThat(absent(nameless, "areaName")).isTrue();
		assertThat(nameless.get("areaId").asString()).isEqualTo(w.familyArea().toString());
		this.jdbc.update("update administrative_areas set name_i18n = '{\"ti\": \"ቦሌ ትግ\"}'::jsonb where id = ?", w.familyArea());
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("areaName").asString()).isEqualTo("ቦሌ ትግ");
	}

	private String areaNameIn(String url, Persona as, String language) throws Exception {
		var response = this.mvc.perform(MockMvcRequestBuilders.get(url).with(as.bearer()).header("Accept-Language", language)).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(200);
		return this.json.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).get("areaName").asString();
	}

	// --- proposals, declines and cancellations -------------------------------------------------------------

	@Test
	void theTutorProposesOtherTimesAndTheFamilyAcceptsThemOrDeclines() throws Exception {
		World w = world("propose");
		UUID id = asked(w);
		JsonNode proposed = call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(7), 60), time(day(8), 60))), 200);
		assertThat(proposed.get("status").asString()).isEqualTo("PROPOSED");
		assertThat(proposed.get("proposedTimes")).hasSize(2);
		JsonNode family = call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200);
		assertThat(family.get("capabilities").get("canAcceptProposal").asBoolean()).isTrue();
		assertThat(family.get("capabilities").get("canDecline").asBoolean()).isTrue();
		// the family cannot accept times that were not proposed (the original ones included)
		call(HttpMethod.POST, HOME + "/" + id + "/accept-proposal", w.family(), map("agreedTimes", List.of(time(day(3), 60))), 400);
		JsonNode accepted = call(HttpMethod.POST, HOME + "/" + id + "/accept-proposal", w.family(), map("agreedTimes", List.of(time(day(8), 60))), 200);
		assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
		assertThat(accepted.get("agreedTimes")).hasSize(1);
		assertThat(status(TUTOR_HOME + "/" + id, w.tutor())).isEqualTo("ACCEPTED");

		// a proposal the family declines ends DECLINED, and the family may ask again
		World again = withAnotherFamily(w, "propose-2");
		UUID second = asked(again);
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(10), 60))), 200);
		JsonNode declined = call(HttpMethod.POST, HOME + "/" + second + "/decline", again.family(), map("reasonCode", "TIMES_DONT_FIT"), 200);
		assertThat(declined.get("status").asString()).isEqualTo("DECLINED");
		assertThat(declined.get("closedBy").asString()).isEqualTo("FAMILY");
		assertThat(status(TUTOR_HOME + "/" + second, w.tutor())).isEqualTo("DECLINED");
		assertThat(code(call(HttpMethod.POST, HOME + "/" + second + "/accept-proposal", again.family(), null, 409))).isEqualTo("tutoring.home_request_state");
		asked(again);
		// the family cannot decline a request the tutor has not answered (only a proposal), and a tutor cannot propose twice
		World third = withAnotherFamily(w, "propose-3");
		UUID open = asked(third);
		assertThat(code(call(HttpMethod.POST, HOME + "/" + open + "/decline", third.family(), null, 409))).isEqualTo("tutoring.home_request_state");
		assertThat(code(call(HttpMethod.POST, HOME + "/" + open + "/accept-proposal", third.family(), null, 409))).isEqualTo("tutoring.home_request_state");
		call(HttpMethod.POST, TUTOR_HOME + "/" + open + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(12), 60))), 200);
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + open + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(13), 60))), 409)))
			.isEqualTo("tutoring.home_request_state");
		// proposed times obey the service's limits
		World fourth = withAnotherFamily(w, "propose-4");
		UUID late = asked(fourth);
		call(HttpMethod.POST, TUTOR_HOME + "/" + late + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(40), 60))), 400);
		call(HttpMethod.POST, TUTOR_HOME + "/" + late + "/propose", w.tutor(), map("proposedTimes", List.of()), 400);
	}

	@Test
	void theTutorDeclinesWithAReasonCodeAndEitherSideCancels() throws Exception {
		World w = world("decline");
		UUID id = asked(w);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", w.tutor(), null, 400);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", w.tutor(), map(), 400);
		JsonNode declined = call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", w.tutor(), map("reasonCode", "OUTSIDE_AREA"), 200);
		assertThat(declined.get("status").asString()).isEqualTo("DECLINED");
		// the family reads the reason code and nothing else; the tutor no longer reads the learner or the requirements
		JsonNode family = call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200);
		assertThat(family.get("reasonCode").asString()).isEqualTo("OUTSIDE_AREA");
		assertThat(absent(declined, "learner")).isTrue();
		assertThat(absent(declined, "requirements")).isTrue();
		// nothing leaves DECLINED
		assertThat(code(call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 409))).isEqualTo("tutoring.home_request_state");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_request_state");

		// the family cancels a waiting request; the tutor cancels an accepted one
		UUID second = asked(w);
		assertThat(call(HttpMethod.POST, HOME + "/" + second + "/cancel", w.family(), map("reasonCode", "CHANGED_MIND"), 200).get("status").asString()).isEqualTo("CANCELLED");
		UUID third = accepted(w);
		JsonNode cancelled = call(HttpMethod.POST, TUTOR_HOME + "/" + third + "/cancel", w.tutor(), map("reasonCode", "UNAVAILABLE"), 200);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.get("closedBy").asString()).isEqualTo("TUTOR");
		// a tutor cannot "cancel" what they have not yet answered: that is a decline
		UUID fourth = asked(w);
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + fourth + "/cancel", w.tutor(), null, 409))).isEqualTo("tutoring.home_request_state");
		// the system's reason code cannot be chosen by a person
		assertThat(call(HttpMethod.POST, HOME + "/" + fourth + "/cancel", w.family(), map("reasonCode", "EXPIRED"), 200).get("reasonCode").asString()).isEqualTo("OTHER");
	}

	// --- creating: who and what is refused -------------------------------------------------------------------

	@Test
	void theRequestIsRefusedForAnythingThatIsNotTheFamilysOwnOrTheTutorsOffer() throws Exception {
		World w = world("refuse");
		Persona stranger = family("refuse-stranger");
		JsonNode strangerLearner = call(HttpMethod.POST, LEARNERS, stranger, map("kind", "OWN", "firstName", "Alien", "birthYear", 2016, "birthMonth", 5), 201);
		// somebody else's learner is the same 404 as an unknown one
		var other = map("tutorId", w.tutor().userId(), "serviceId", w.serviceId(), "learnerId", id(strangerLearner, "id"), "areaId", w.familyArea(), "preferredTimes",
				List.of(time(day(3), 60)));
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), other, 404))).isEqualTo("tutoring.learner_not_found");
		// an unknown tutor, a service of another tutor, an unknown service: the same answer
		Persona otherTutor = listedTutor("refuse-other-tutor", "Maths");
		for (var bad : List.of(map("tutorId", UUID.randomUUID()), map("serviceId", UUID.randomUUID()), map("tutorId", otherTutor.userId()))) {
			var b = new java.util.LinkedHashMap<>(valid(w));
			b.putAll(bad);
			assertThat(code(call(HttpMethod.POST, HOME, w.family(), b, 404))).isEqualTo("tutoring.home_tutor_not_found");
		}
		// a tutor who is also a verified adult cannot ask themself
		this.personas.setDateOfBirth(w.tutor().userId(), java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(40));
		UUID own = id(call(HttpMethod.POST, LEARNERS, w.tutor(), map("kind", "SELF"), 201), "id");
		var self = new java.util.LinkedHashMap<>(valid(w));
		self.put("learnerId", own);
		assertThat(code(call(HttpMethod.POST, HOME, w.tutor(), self, 404))).isEqualTo("tutoring.home_tutor_not_found");
		// an area outside the service's places (and a woreda of another sub-city) is not served
		UUID elsewhere = area("refuse elsewhere");
		var outside = new java.util.LinkedHashMap<>(valid(w));
		outside.put("areaId", elsewhere);
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), outside, 404))).isEqualTo("tutoring.home_tutor_not_found");
		outside.put("areaId", UUID.randomUUID());
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), outside, 404))).isEqualTo("tutoring.home_tutor_not_found");
		// the sub-city itself is served too
		var exact = new java.util.LinkedHashMap<>(valid(w));
		exact.put("areaId", w.serviceArea());
		call(HttpMethod.POST, HOME, w.family(), exact, 201);
	}

	@Test
	void theTimesObeyTheServicesNoticeHorizonLengthsAndLimits() throws Exception {
		World w = world("times");
		String t = HOME;
		var base = new java.util.LinkedHashMap<>(valid(w));
		// none, six, a length the platform does not allow, a start with seconds, too soon (notice 12 h), too far (horizon 30 days), a duplicate
		base.put("preferredTimes", List.of());
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isEqualTo("validation_failed");
		base.put("preferredTimes", List.of(time(day(2), 60), time(day(3), 60), time(day(4), 60), time(day(5), 60), time(day(6), 60), time(day(7), 60)));
		call(HttpMethod.POST, t, w.family(), base, 400);
		base.put("preferredTimes", List.of(time(day(3), 55)));
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isEqualTo("tutoring.duration_invalid");
		base.put("preferredTimes", List.of(time(day(3).plusSeconds(30), 60)));
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isEqualTo("tutoring.home_times_invalid");
		base.put("preferredTimes", List.of(time(this.clock.instant().plus(Duration.ofHours(1)), 60)));
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isEqualTo("tutoring.home_times_invalid");
		base.put("preferredTimes", List.of(time(day(45), 60)));
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isEqualTo("tutoring.home_times_invalid");
		base.put("preferredTimes", List.of(time(day(3), 60), time(day(3), 90)));
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isEqualTo("tutoring.home_times_invalid");
		// requirements: at most 1000 characters of plain text
		base.put("preferredTimes", List.of(time(day(3), 60)));
		base.put("requirements", "x".repeat(1001));
		assertThat(code(call(HttpMethod.POST, t, w.family(), base, 400))).isIn("tutoring.home_request_invalid", "validation_failed");
		base.put("requirements", "y".repeat(1000));
		call(HttpMethod.POST, t, w.family(), base, 201);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where requirements is not null", Integer.class)).isEqualTo(1);
	}

	@Test
	void aLearnerUnder18NeedsTheMinorsRequirementsAndAServiceOpenToChildrenButAnAdultLearnerNeedsAServiceOpenToAdults() throws Exception {
		World w = world("minors");
		// the requirement of the country that is "required for minors" and that this tutor lacks: a child is refused, the same 404 as an unknown tutor
		this.jdbc.update("update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE'");
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), valid(w), 404))).isEqualTo("tutoring.home_tutor_not_found");
		// an adult (SELF) does not need it
		UUID self = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "SELF"), 201), "id");
		var adult = new java.util.LinkedHashMap<>(valid(w));
		adult.put("learnerId", self);
		UUID id = id(call(HttpMethod.POST, HOME, w.family(), adult, 201), "id");
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("learner").get("ageBand").asString()).isEqualTo("ADULT");
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		// the requirement lifted: the child is accepted again, and a tutor who loses it before accepting cannot accept (409)
		this.jdbc.update("update verification_requirements set required_for_minors = false");
		UUID child = asked(w);
		this.jdbc.update("update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE'");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + child + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_minors_requirements");

		// a service for adults only does not take a child; a service for children only does not take an adult
		this.jdbc.update("update verification_requirements set required_for_minors = false");
		World adultsOnly = world("adults-only", List.of("ADULT"));
		assertThat(code(call(HttpMethod.POST, HOME, adultsOnly.family(), valid(adultsOnly), 404))).isEqualTo("tutoring.home_tutor_not_found");
		World childrenOnly = world("children-only", List.of("PRIMARY"));
		UUID selfLearner = id(call(HttpMethod.POST, LEARNERS, childrenOnly.family(), map("kind", "SELF"), 201), "id");
		var asAdult = new java.util.LinkedHashMap<>(valid(childrenOnly));
		asAdult.put("learnerId", selfLearner);
		assertThat(code(call(HttpMethod.POST, HOME, childrenOnly.family(), asAdult, 404))).isEqualTo("tutoring.home_tutor_not_found");
	}

	@Test
	void aLinkedChildNeedsALiveLinkThatAllowsBookingAndPaying() throws Exception {
		World w = world("linked");
		UUID school = this.personas.newSchool("home-linked-" + UUID.randomUUID().toString().substring(0, 8));
		UUID child = this.personas.newStudent(school, "HomeLinkedKid");
		this.personas.setDateOfBirth(child, java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(10));
		this.personas.linkGuardian(child, w.family().userId(), "ACTIVE", false);
		UUID learner = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "LINKED", "studentId", child), 201), "id");
		var linked = new java.util.LinkedHashMap<>(valid(w));
		linked.put("learnerId", learner);
		// the flag that allows booking and paying is off: the same 404 as an unknown learner
		this.jdbc.update("update student_guardians set can_book_and_pay = false where student_id = ? and guardian_id = ?", child, w.family().userId());
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), linked, 404))).isEqualTo("tutoring.learner_not_found");
		this.jdbc.update("update student_guardians set can_book_and_pay = true where student_id = ? and guardian_id = ?", child, w.family().userId());
		UUID id = id(call(HttpMethod.POST, HOME, w.family(), linked, 201), "id");
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("learner").get("firstName").asString()).isEqualTo("HomeLinkedKid");
		// the link restricted since: the tutor sees no learner, the family sees an unavailable learner, accepting is refused, cancelling still works
		this.jdbc.update("update student_guardians set custody_restricted = true where student_id = ? and guardian_id = ?", child, w.family().userId());
		assertThat(absent(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200), "learner")).isTrue();
		assertThat(call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200).get("learner").get("available").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_learner_unavailable");
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
	}

	@Test
	void oneLiveRequestPerAdultAndTutorAndAFewNewRequestsADay() throws Exception {
		World w = world("limits");
		UUID first = asked(w);
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), valid(w), 409))).isEqualTo("tutoring.home_request_exists");
		// a second child of the same family may ask the same tutor while the first request is open
		UUID sibling = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "OWN", "firstName", "Sibling", "birthYear",
				java.time.LocalDate.now(java.time.ZoneOffset.UTC).getYear() - 7, "birthMonth", 5), 201), "id");
		var forSibling = new java.util.LinkedHashMap<>(valid(w));
		forSibling.put("learnerId", sibling);
		UUID second = id(call(HttpMethod.POST, HOME, w.family(), forSibling, 201), "id");
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), forSibling, 409))).isEqualTo("tutoring.home_request_exists");
		call(HttpMethod.POST, HOME + "/" + second + "/cancel", w.family(), null, 200);
		call(HttpMethod.POST, TUTOR_HOME + "/" + first + "/decline", w.tutor(), map("reasonCode", "NOT_AVAILABLE"), 200);
		// the sibling's request above counted too: three more asks (five in the day) each answered, the sixth is refused whatever the answer
		for (int i = 0; i < 3; i++) {
			UUID id = asked(w);
			call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", w.tutor(), map("reasonCode", "NOT_AVAILABLE"), 200);
		}
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), valid(w), 429))).isEqualTo("tutoring.rate_limited");
	}

	@Test
	void onlyAVerifiedAdultAsksAStudentHasNoMarketplaceAndTheSwitchesDecide() throws Exception {
		World w = world("who");
		Persona unverified = adult("who-unverified");
		assertThat(code(call(HttpMethod.POST, HOME, unverified, valid(w), 403))).isEqualTo("tutoring.not_available");
		Persona student = this.personas.get(com.nemaz.school.support.Personas.Name.STUDENT_A1);
		assertThat(code(call(HttpMethod.POST, HOME, student, valid(w), 404))).isEqualTo("tutoring.not_found");
		assertThat(code(call(HttpMethod.GET, HOME, student, null, 404))).isEqualTo("tutoring.not_found");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME, student, null, 404))).isEqualTo("tutoring.not_found");
		// an adult with no tutor profile has no tutor side
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME, w.family(), null, 404))).isEqualTo("tutoring.not_found");
		call(HttpMethod.POST, HOME, null, valid(w), 401);
		// home tutorials off: nothing is open (a wind-down is still possible: see below); the marketplace off: nothing at all
		UUID id = asked(w);
		set("tutoring.home_enabled", false);
		assertThat(code(call(HttpMethod.POST, HOME, w.family(), valid(w), 403))).isEqualTo("tutoring.home_disabled");
		assertThat(code(call(HttpMethod.GET, HOME, w.family(), null, 403))).isEqualTo("tutoring.home_disabled");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 403))).isEqualTo("tutoring.home_disabled");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 403))).isEqualTo("tutoring.home_disabled");
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		set("tutoring.enabled", false);
		assertThat(code(call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 403))).isEqualTo("tutoring.disabled");
		assertThat(code(call(HttpMethod.GET, TUTOR_HOME, w.tutor(), null, 403))).isEqualTo("tutoring.disabled");
	}

	@Test
	void everythingThatIsNotYoursIsNotFound() throws Exception {
		World w = world("mine");
		UUID id = asked(w);
		Persona otherFamily = family("mine-other-family");
		Persona otherTutor = listedTutor("mine-other-tutor", "Maths");
		for (Persona p : List.of(otherFamily, otherTutor)) {
			// a tutor is not a verified adult on the family's side (403); another family's adult is, and meets 404
			int status = (p == otherFamily) ? 404 : 403;
			String expected = (p == otherFamily) ? "tutoring.home_request_not_found" : "tutoring.not_available";
			assertThat(code(call(HttpMethod.GET, HOME + "/" + id, p, null, status))).isEqualTo(expected);
			assertThat(code(call(HttpMethod.POST, HOME + "/" + id + "/cancel", p, null, status))).isEqualTo(expected);
			assertThat(code(call(HttpMethod.PUT, HOME + "/" + id + "/address", p, map("address", "Anywhere 1"), status))).isEqualTo(expected);
			assertThat(code(call(HttpMethod.GET, HOME + "/" + id + "/address", p, null, status))).isEqualTo(expected);
		}
		for (Persona p : List.of(otherTutor)) {
			assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id, p, null, 404))).isEqualTo("tutoring.home_request_not_found");
			assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", p, null, 404))).isEqualTo("tutoring.home_request_not_found");
			assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", p, map("reasonCode", "OTHER"), 404))).isEqualTo("tutoring.home_request_not_found");
			assertThat(code(call(HttpMethod.GET, TUTOR_HOME + "/" + id + "/address", p, null, 404))).isEqualTo("tutoring.home_request_not_found");
		}
		// the family cannot use the tutor's endpoints for their own request and the other way round
		assertThat(call(HttpMethod.GET, HOME, otherFamily, null, 200).get("items")).isEmpty();
		assertThat(call(HttpMethod.GET, TUTOR_HOME, otherTutor, null, 200).get("items")).isEmpty();
	}

	// --- expiry ----------------------------------------------------------------------------------------

	@Test
	void anUnansweredRequestExpiresAfterTheSettingAndBothSidesAreToldOnce() throws Exception {
		World w = world("expiry");
		set("tutoring.home_request_expiry_hours", 24);
		UUID id = asked(w);
		assertThat(this.jdbc.queryForObject("select expires_at - created_at from tutoring_home_requests where id = ?", String.class, id)).startsWith("1 day");
		// before it is due nothing happens
		this.clock.advance(Duration.ofHours(23));
		assertThat(this.maintenance.expire()).isZero();
		// once due the tutor can no longer accept, propose or answer (before the job even runs)
		this.clock.advance(Duration.ofHours(2));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_request_expired");
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(5), 60))), 409)))
			.isEqualTo("tutoring.home_request_expired");
		assertThat(call(HttpMethod.GET, TUTOR_HOME + "/" + id, w.tutor(), null, 200).get("capabilities").get("canAccept").asBoolean()).isFalse();
		assertThat(this.maintenance.expire()).isEqualTo(1);
		assertThat(this.maintenance.expire()).isZero();
		JsonNode family = call(HttpMethod.GET, HOME + "/" + id, w.family(), null, 200);
		assertThat(family.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(family.get("reasonCode").asString()).isEqualTo("EXPIRED");
		assertThat(family.get("closedBy").asString()).isEqualTo("SYSTEM");
		assertThat(notices(w.family().userId(), "TUTORING_HOME_REQUEST_EXPIRED")).isEqualTo(1);
		assertThat(notices(w.tutor().userId(), "TUTORING_HOME_REQUEST_EXPIRED")).isEqualTo(1);
		// the family may ask again; a proposal that is not answered expires too, and answering it restarts nothing
		UUID again = asked(w);
		call(HttpMethod.POST, TUTOR_HOME + "/" + again + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(8), 60))), 200);
		this.clock.advance(Duration.ofHours(25));
		assertThat(code(call(HttpMethod.POST, HOME + "/" + again + "/accept-proposal", w.family(), null, 409))).isEqualTo("tutoring.home_request_expired");
		assertThat(this.maintenance.expire()).isEqualTo(1);
		assertThat(dbStatus(again)).isEqualTo("CANCELLED");
		// an accepted request does not expire
		UUID accepted = accepted(w);
		this.clock.advance(Duration.ofDays(2));
		assertThat(this.maintenance.expire()).isZero();
		assertThat(dbStatus(accepted)).isEqualTo("ACCEPTED");
	}

	// --- notifications -------------------------------------------------------------------------------

	@Test
	void everyMoveTellsTheOtherSideWithAGenericNoticeThatCarriesOnlyTheRequestId() throws Exception {
		World w = world("notices");
		UUID id = asked(w);
		assertThat(notices(w.tutor().userId(), "TUTORING_HOME_REQUEST_RECEIVED")).isEqualTo(1);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/propose", w.tutor(), map("proposedTimes", List.of(time(day(7), 60))), 200);
		assertThat(notices(w.family().userId(), "TUTORING_HOME_REQUEST_PROPOSED")).isEqualTo(1);
		call(HttpMethod.POST, HOME + "/" + id + "/accept-proposal", w.family(), null, 200);
		assertThat(notices(w.tutor().userId(), "TUTORING_HOME_REQUEST_ACCEPTED")).isEqualTo(1);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "Notices street 5, blue gate"), 204);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "Notices street 5, red gate"), 204);
		assertThat(notices(w.tutor().userId(), "TUTORING_HOME_ADDRESS_SHARED")).isEqualTo(1);
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		assertThat(notices(w.tutor().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		World b = withAnotherFamily(w, "notices-b");
		UUID second = asked(b);
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/decline", w.tutor(), map("reasonCode", "OTHER"), 200);
		assertThat(notices(b.family().userId(), "TUTORING_HOME_REQUEST_DECLINED")).isEqualTo(1);
		World c = withAnotherFamily(w, "notices-c");
		UUID third = asked(c);
		call(HttpMethod.POST, TUTOR_HOME + "/" + third + "/accept", w.tutor(), null, 200);
		assertThat(notices(c.family().userId(), "TUTORING_HOME_REQUEST_ACCEPTED")).isEqualTo(1);
		call(HttpMethod.POST, TUTOR_HOME + "/" + third + "/cancel", w.tutor(), null, 200);
		assertThat(notices(c.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		// the notice carries the type's fixed sentence and a path with the request id, nothing else
		List<String> data = this.jdbc.queryForList("select data::text from notifications where user_id = ? and type_code = 'TUTORING_HOME_REQUEST_RECEIVED'", String.class,
				w.tutor().userId());
		assertThat(data).anySatisfy((d) -> assertThat(d).contains("/tutors/me/home-requests/" + id))
			.allSatisfy((d) -> assertThat(d).startsWith("{\"path\": \"/tutors/me/home-requests/").doesNotContain("Notices").doesNotContain("Child"));
	}

	// --- the database refuses what the service refuses ---------------------------------------------------

	@Test
	void theDatabaseRefusesForbiddenMovesAndAnAddressOutsideTheAcceptedState() throws Exception {
		World w = world("guard");
		UUID id = asked(w);
		// REQUESTED can go to ACCEPTED, DECLINED, PROPOSED, CANCELLED only; the guard also freezes who, for whom and where
		assertThatThrownBy(() -> this.jdbc.update("update tutoring_home_requests set status = 'COMPLETED', closed_at = now(), closed_by = 'SYSTEM', expires_at = null where id = ?", id))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> this.jdbc.update("update tutoring_home_requests set tutor_id = requested_by where id = ?", id)).isInstanceOf(DataAccessException.class);
		// an address needs the accepted state
		assertThatThrownBy(() -> this.jdbc.update("update tutoring_home_requests set address_envelope = 'v1.t1.aaaaaaaaaaaa.bbbbbbbbbbbbbbbbbbbbbbbb', address_set_at = now() where id = ?", id))
			.isInstanceOf(DataAccessException.class);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/decline", w.tutor(), map("reasonCode", "OTHER"), 200);
		// nothing leaves a terminal state
		assertThatThrownBy(() -> this.jdbc.update("update tutoring_home_requests set status = 'REQUESTED', closed_at = null, closed_by = null, expires_at = now() where id = ?", id))
			.isInstanceOf(DataAccessException.class);
		// no money: the schema has no amount, price, currency or commission column on the home tables
		List<String> columns = this.jdbc.queryForList("""
				select column_name from information_schema.columns where table_name in ('tutoring_home_requests', 'tutoring_home_request_times')""", String.class);
		assertThat(columns).noneMatch((c) -> c.matches(".*(price|amount|currency|commission|payment|fee).*"));
	}

	@Test
	void theAddressAndTheLastLessonNeverMovePast() throws Exception {
		// the schema keeps the address and the agreement together: an accepted request has its agreed lessons and the end of the last one
		World w = world("agreed");
		UUID id = accepted(w);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_request_times where request_id = ? and kind = 'AGREED'", Integer.class, id)).isEqualTo(2);
		Instant end = this.jdbc.queryForObject("select last_lesson_end_at from tutoring_home_requests where id = ?", java.sql.Timestamp.class, id).toInstant();
		assertThat(end).isEqualTo(day(4).plus(Duration.ofMinutes(60)));
	}

	protected int notices(UUID user, String type) {
		return this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = ?", Integer.class, user, type);
	}

}
