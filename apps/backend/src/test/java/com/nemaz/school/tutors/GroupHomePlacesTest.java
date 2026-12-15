package com.nemaz.school.tutors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * HOME group classes (M47d): a class taught at a place, with no money at all. A family asks for a place, the tutor accepts or declines, only an
 * accepted place is a seat (counted under the weekly time's lock: the last seat goes to exactly one), the venue is sealed, read on demand,
 * audited and erased when the time ends, an unanswered request and a time below its minimum at the deadline end by themselves with everybody
 * told and nothing to refund, and a tutor who loses standing ends the time.
 */
@IntegrationTest
class GroupHomePlacesTest extends GroupHomeTestSupport {

	@Autowired
	ControllableRateLimitStore store;

	@Autowired
	List<PersonalDataHook> hooks;

	@AfterEach
	void redisBack() {
		this.store.restore();
	}

	// --- a class at home -------------------------------------------------------------------------------

	@Test
	void aHomeClassHasAnAreaAndNoMoneyAnywhere() throws Exception {
		World w = world("hc");
		var base = map("title", "Maths club at home", "description", "A small group that meets near you", "subjectId", subjectIds(w.tutor()).get(0), "ageGroups",
				List.of("PRIMARY"), "sessionMinutes", 60, "minLearners", 2, "maxLearners", 4, "deliveryMode", "HOME", "areaId", w.serviceArea());
		// a media format is for classrooms; an area is required; the area must be one the tutor's HOME service covers
		var withMedia = new java.util.LinkedHashMap<>(base);
		withMedia.put("mediaFormat", "VIDEO");
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), withMedia, 400))).isEqualTo("tutoring.group_class_invalid");
		var noArea = new java.util.LinkedHashMap<>(base);
		noArea.remove("areaId");
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), noArea, 400))).isEqualTo("tutoring.group_class_invalid");
		var elsewhere = new java.util.LinkedHashMap<>(base);
		elsewhere.put("areaId", area("Nowhere the tutor goes"));
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), elsewhere, 400))).isEqualTo("tutoring.group_area_invalid");
		// an online class still needs its format and price, and has no area
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), map("title", "Online one", "description", "Online", "subjectId",
				subjectIds(w.tutor()).get(0), "ageGroups", List.of("PRIMARY"), "sessionMinutes", 60, "minLearners", 1, "maxLearners", 4), 400))).isEqualTo("tutoring.group_class_invalid");
		// the area is a place of the tutor's service or one that contains it, never a finer one (the family's woreda is inside the service's sub-city)
		var finer = new java.util.LinkedHashMap<>(base);
		finer.put("areaId", w.familyArea());
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), finer, 400))).isEqualTo("tutoring.group_area_invalid");
		UUID city = area("A city that holds the sub-city");
		this.jdbc.update("update administrative_areas set parent_id = ? where id = ?", city, w.serviceArea());
		var coarser = new java.util.LinkedHashMap<>(base);
		coarser.put("areaId", city);
		call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), coarser, 201);
		this.jdbc.update("update administrative_areas set parent_id = null where id = ?", w.serviceArea());
		// home tutorials off: no home class
		set("tutoring.home_enabled", false);
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), base, 403))).isEqualTo("tutoring.home_disabled");
		assertThat(call(HttpMethod.GET, TEACHING + "/group-capabilities", w.tutor(), null, 200).get("homeEnabled").asBoolean()).isFalse();
		homeOn();
		assertThat(call(HttpMethod.GET, TEACHING + "/group-capabilities", w.tutor(), null, 200).get("homeEnabled").asBoolean()).isTrue();

		// created: no price (it is optional), no media format; the area is public
		JsonNode created = call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), base, 201);
		UUID classId = id(created, "id");
		assertThat(created.get("deliveryMode").asString()).isEqualTo("HOME");
		assertThat(absent(created, "pricePerSessionMinor")).isTrue();
		assertThat(absent(created, "mediaFormat")).isTrue();
		assertThat(created.get("area").get("id").asString()).isEqualTo(w.serviceArea().toString());
		this.jdbc.update("update tutoring_group_classes set status = 'PUBLISHED', submitted_at = now(), published_at = now() where id = ?", classId);

		// a weekly time needs its venue before it is published; the venue is never returned by the tutor's views
		UUID section = draftSection(w, classId, 5, 3, null);
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/publish", w.tutor(), null, 422))).isEqualTo("tutoring.group_venue_required");
		JsonNode withVenue = call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", VENUE), 200);
		assertThat(withVenue.get("venueGiven").asBoolean()).isTrue();
		assertThat(withVenue.toString()).doesNotContain("Bole");
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", "1 a"), 400);
		JsonNode published = call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/publish", w.tutor(), null, 200);
		assertThat(published.get("status").asString()).isEqualTo("OPEN");
		assertThat(absent(published, "pricePerSessionMinor")).isTrue();
		assertThat(absent(published, "totalMinor")).isTrue();

		// families find it: the area, "no price" and no media format; a search for online classes does not
		JsonNode detail = call(HttpMethod.GET, CLASSES + "/" + classId, w.family(), null, 200);
		assertThat(detail.get("deliveryMode").asString()).isEqualTo("HOME");
		assertThat(detail.get("area").get("name").get("en").asString()).contains("sub-city");
		assertThat(absent(detail, "pricePerSessionMinor")).isTrue();
		assertThat(absent(detail, "mediaFormat")).isTrue();
		assertThat(absent(detail.get("weeklyTimes").get(0), "totalMinor")).isTrue();
		assertThat(detail.toString()).doesNotContain("Bole");
		assertThat(call(HttpMethod.GET, CLASSES + "?deliveryMode=HOME", w.family(), null, 200).get("items")).hasSize(1);
		assertThat(call(HttpMethod.GET, CLASSES + "?deliveryMode=ONLINE", w.family(), null, 200).get("items")).isEmpty();
		// a search that does not ask for HOME never shows a home class (clients that know no home classes)
		assertThat(call(HttpMethod.GET, CLASSES, w.family(), null, 200).get("items")).isEmpty();
		// the informative price, when given, is shown as a number only (and is never money through the platform)
		call(HttpMethod.PATCH, TEACHING + "/group-classes/" + classId, w.tutor(), map("pricePerSessionMinor", 15_000), 200);
		assertThat(call(HttpMethod.GET, TEACHING + "/group-classes/" + classId, w.tutor(), null, 200).get("pricePerSessionMinor").asLong()).isEqualTo(15_000);
		call(HttpMethod.PATCH, TEACHING + "/group-classes/" + classId, w.tutor(), map("removePrice", true), 200);
		assertThat(absent(call(HttpMethod.GET, TEACHING + "/group-classes/" + classId, w.tutor(), null, 200), "pricePerSessionMinor")).isTrue();
		call(HttpMethod.PATCH, TEACHING + "/group-classes/" + classId, w.tutor(), map("mediaFormat", "VIDEO"), 400);

		// no money anywhere: the places' table has no amount, currency, hold, payment or commission column; nothing was written to the ledger,
		// the refunds, the payments or the classroom
		List<String> columns = this.jdbc.queryForList("select column_name from information_schema.columns where table_name = 'tutoring_group_places'", String.class);
		assertThat(columns).isNotEmpty();
		assertThat(columns).noneMatch((c) -> c.matches(".*(amount|price|currency|payment|commission|hold|fee|refund).*"));
		UUID place = request(w, section);
		accept(w, place);
		// counted for this test's own people and time only: other test classes share the database and leave money and rooms of their own
		assertThat(this.jdbc.queryForObject("select count(*) from payments where payable_type = 'GROUP_ENROLMENT' and payer_id = ?", Integer.class,
				w.family().userId())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_wallet_entries where tutor_id = ? and (group_enrolment_id is not null or group_session_id is not null)",
				Integer.class, w.tutor().userId())).isZero();
		assertThat(groupRefundsOf(w)).isZero();
		assertThat(this.jdbc.queryForObject("""
				select count(*) from classroom_rooms
				where owner_type = 'GROUP_SESSION' and owner_id in (select id from tutoring_group_sessions where section_id = ?)""", Integer.class, section)).isZero();
		// nobody joins a home time: it has no room
		UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, section);
		call(HttpMethod.POST, "/api/v1/tutoring/group-sessions/" + session + "/join", w.tutor(), null, 404);
		call(HttpMethod.POST, "/api/v1/tutoring/group-sessions/" + session + "/join", w.family(), null, 404);

		// home tutorials off: families neither find nor ask (a class is 404 by id, the search is empty)
		set("tutoring.home_enabled", false);
		call(HttpMethod.GET, CLASSES + "/" + classId, w.family(), null, 404);
		assertThat(call(HttpMethod.GET, CLASSES + "?deliveryMode=HOME", w.family(), null, 200).get("items")).isEmpty();
		assertThat(code(requestCall(w.family(), w.learnerId(), section, 403))).isEqualTo("tutoring.home_disabled");
	}

	// --- asking, accepting, declining, ending -----------------------------------------------------------

	@Test
	void aFamilyRequestsAndTheTutorAcceptsDeclinesOrRemovesAndSeatsFollowAcceptedPlacesOnly() throws Exception {
		World w = world("flow");
		UUID classId = homeClass(w, 2, 3, null);
		UUID section = publishedSection(w, classId, 6, 3, null);
		World b = withAnotherFamily(w, "flow-b");
		World c = withAnotherFamily(w, "flow-c");

		JsonNode asked = requestCall(w.family(), w.learnerId(), section, 201);
		UUID place = id(asked, "id");
		assertThat(asked.get("status").asString()).isEqualTo("REQUESTED");
		// a repeat for the same learner and time is refused; a request counts no seat
		assertThat(code(requestCall(w.family(), w.learnerId(), section, 409))).isEqualTo("tutoring.already_enrolled");
		assertThat(sectionStatus(section)).isEqualTo("OPEN");
		assertThat(call(HttpMethod.GET, CLASSES + "/" + classId, b.family(), null, 200).get("weeklyTimes").get(0).get("seatsLeft").asInt()).isEqualTo(3);
		// the tutor sees first name, age band and grade only (never the adult)
		JsonNode time = call(HttpMethod.GET, TEACHING + "/group-sections/" + section, w.tutor(), null, 200);
		assertThat(time.get("places")).hasSize(1);
		JsonNode entry = time.get("places").get(0);
		assertThat(entry.get("status").asString()).isEqualTo("REQUESTED");
		assertThat(entry.get("firstName").asString()).startsWith("Child");
		assertThat(entry.toString()).doesNotContain(w.family().userId().toString());
		// the family's own view: no venue until accepted
		JsonNode mine = call(HttpMethod.GET, PLACES + "/" + place, w.family(), null, 200);
		assertThat(mine.get("capabilities").get("canReadVenue").asBoolean()).isFalse();
		assertThat(mine.get("capabilities").get("canCancel").asBoolean()).isTrue();
		assertThat(code(call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 404))).isEqualTo("tutoring.group_venue_not_found");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.tutor().userId(), "TUTORING_GROUP_PLACE_REQUESTED") == 1);
		// strangers: another family, another tutor
		call(HttpMethod.GET, PLACES + "/" + place, b.family(), null, 404);
		call(HttpMethod.POST, PLACES + "/" + place + "/cancel", b.family(), map("reasonCode", "OTHER"), 404);
		Persona otherTutor = listedTutor("flow-other-tutor", "Maths");
		call(HttpMethod.POST, TEACHING_PLACES + "/" + place + "/accept", otherTutor, null, 404);
		call(HttpMethod.POST, TEACHING_PLACES + "/" + place + "/accept", w.family(), null, 404);

		// accepting makes it a seat; the minimum is 2, so the time is still OPEN
		accept(w, place);
		assertThat(placeStatus(place)).isEqualTo("ACCEPTED");
		assertThat(sectionStatus(section)).isEqualTo("OPEN");
		assertThat(code(call(HttpMethod.POST, TEACHING_PLACES + "/" + place + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.invalid_state");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.family().userId(), "TUTORING_GROUP_PLACE_ACCEPTED") == 1);
		assertThat(call(HttpMethod.GET, CLASSES + "/" + classId, b.family(), null, 200).get("weeklyTimes").get(0).get("seatsLeft").asInt()).isEqualTo(2);
		// a second family: declined (a tutor's reason; a family's is refused), then asks again? no: a decline is final for that request
		UUID second = request(b, section);
		call(HttpMethod.POST, TEACHING_PLACES + "/" + second + "/decline", w.tutor(), map("reasonCode", "CHANGED_MIND"), 400);
		call(HttpMethod.POST, TEACHING_PLACES + "/" + second + "/decline", w.tutor(), map("reasonCode", "NOT_A_FIT"), 200);
		assertThat(placeStatus(second)).isEqualTo("DECLINED");
		assertThat(code(call(HttpMethod.POST, TEACHING_PLACES + "/" + second + "/decline", w.tutor(), map("reasonCode", "NOT_A_FIT"), 409))).isEqualTo("tutoring.invalid_state");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(b.family().userId(), "TUTORING_GROUP_PLACE_DECLINED") == 1);
		// the family may ask again after a decline (the live place is unique, a declined one is not live)
		UUID third = request(b, section);
		accept(w, third);
		assertThat(sectionStatus(section)).isEqualTo("MIN_REACHED");
		// a third: accepted makes it FULL at the maximum 3
		UUID fourth = request(c, section);
		accept(w, fourth);
		assertThat(sectionStatus(section)).isEqualTo("FULL");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.tutor().userId(), "TUTORING_GROUP_FULL") == 1);
		// full: nobody else may ask
		World d = withAnotherFamily(w, "flow-d");
		assertThat(code(requestCall(d.family(), d.learnerId(), section, 409))).isEqualTo("tutoring.section_full");

		// a family ends its own accepted place (no penalty, nothing to refund): the seat is free again, the tutor told
		JsonNode cancelled = call(HttpMethod.POST, PLACES + "/" + third + "/cancel", b.family(), map("reasonCode", "SCHEDULE_CONFLICT"), 200);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.get("closure").get("byRole").asString()).isEqualTo("FAMILY");
		assertThat(sectionStatus(section)).isEqualTo("MIN_REACHED");
		call(HttpMethod.POST, PLACES + "/" + third + "/cancel", b.family(), map("reasonCode", "OTHER"), 409);
		call(HttpMethod.POST, PLACES + "/" + fourth + "/cancel", c.family(), map("reasonCode", "NOT_A_FIT"), 400);   // a tutor's reason is not a family's
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.tutor().userId(), "TUTORING_GROUP_PLACE_ENDED") == 1);
		// the tutor removes an accepted place; the minimum is no longer met (the time stays: it is judged at the deadline)
		call(HttpMethod.POST, TEACHING_PLACES + "/" + fourth + "/remove", w.tutor(), map("reasonCode", "NOT_AVAILABLE"), 200);
		assertThat(placeStatus(fourth)).isEqualTo("CANCELLED");
		assertThat(sectionStatus(section)).isEqualTo("OPEN");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(c.family().userId(), "TUTORING_GROUP_PLACE_ENDED") == 1);
		assertThat(this.jdbc.queryForObject("select learner_id from tutoring_group_places where id = ?", UUID.class, fourth)).isEqualTo(c.learnerId());
		// the learner's times are free again (an ended place holds no block)
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learner_blocks where source_type = 'GROUP_PLACE' and source_id = ? and active", Integer.class,
				fourth)).isZero();
		// the lists: upcoming and past
		assertThat(call(HttpMethod.GET, PLACES, w.family(), null, 200).get("items")).hasSize(1);
		assertThat(call(HttpMethod.GET, PLACES + "?scope=PAST", b.family(), null, 200).get("items")).hasSize(2);
		// nothing was refunded, because nothing was paid
		assertThat(groupRefundsOf(w)).isZero();
	}

	@Test
	void theLastSeatGoesToExactlyOneWhenTheTutorAcceptsSeveralRequestsAtOnce() throws Exception {
		World w = world("race");
		UUID classId = homeClass(w, 1, 2, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		List<UUID> places = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			World f = withAnotherFamily(w, "race-" + i);
			places.add(request(f, section));
		}
		ExecutorService pool = Executors.newFixedThreadPool(5);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<Integer>> results = new ArrayList<>();
		for (UUID place : places) {
			Callable<Integer> accept = () -> {
				go.await();
				return perform(HttpMethod.POST, TEACHING_PLACES + "/" + place + "/accept", w.tutor(), null).andReturn().getResponse().getStatus();
			};
			results.add(pool.submit(accept));
		}
		go.countDown();
		List<Integer> statuses = new ArrayList<>();
		for (Future<Integer> f : results) {
			statuses.add(f.get());
		}
		pool.shutdown();
		assertThat(statuses.stream().filter((s) -> s == 200).count()).isEqualTo(2);
		assertThat(statuses.stream().filter((s) -> s == 409).count()).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_group_places where section_id = ? and status = 'ACCEPTED'", Integer.class, section)).isEqualTo(2);
		assertThat(activePlaceBlocks(section)).isEqualTo(4);
		assertThat(sectionStatus(section)).isEqualTo("FULL");
		// the others stay requests (the tutor may decline them); nobody was oversold
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_group_places where section_id = ? and status = 'REQUESTED'", Integer.class, section)).isEqualTo(3);
	}

	@Test
	void aLearnerIsNeverInTwoThingsAtOnce() throws Exception {
		World w = world("busy");
		UUID classId = homeClass(w, 1, 3, null);
		UUID one = publishedSection(w, classId, 6, 2, null);
		// a second time of the same class at the same hour: the tutor's own time already holds it (the tutor cannot teach two things at once)
		UUID place = request(w, one);
		accept(w, place);
		// the same learner asks for another tutor's class at the same time: refused at the request (the learner is busy)
		World other = world("busy-other");
		UUID otherClass = homeClass(other, 1, 3, null);
		UUID twoSection = publishedSection(other, otherClass, 6, 2, null);
		// the learner of the first world asks the other tutor's class (the learner is a child of w's family; the other tutor serves another area, but
		// the request only checks the class and the learner)
		assertThat(code(requestCall(w.family(), w.learnerId(), twoSection, 409))).isEqualTo("tutoring.learner_busy");
		// ended: free again
		call(HttpMethod.POST, PLACES + "/" + place + "/cancel", w.family(), map("reasonCode", "OTHER"), 200);
		requestCall(w.family(), w.learnerId(), twoSection, 201);
	}

	// --- the minimum, the answer in time, the end ----------------------------------------------------------

	@Test
	void belowTheMinimumAtTheDeadlineTheTimeIsCancelledEveryoneIsToldAndThereIsNothingToRefund() throws Exception {
		World w = world("min");
		UUID classId = homeClass(w, 2, 3, null);
		Instant deadline = day(2);
		UUID section = publishedSection(w, classId, 6, 2, deadline);
		World b = withAnotherFamily(w, "min-b");
		UUID accepted = request(w, section);
		accept(w, accepted);
		UUID waiting = request(b, section);
		assertThat(venueEnvelope(section)).isNotNull();
		this.clock.advance(Duration.between(this.clock.instant(), deadline).plusMinutes(1));
		assertThat(this.groupJobs.sections()).isGreaterThanOrEqualTo(1);
		assertThat(sectionStatus(section)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_group_sections where id = ?", String.class, section)).isEqualTo("MIN_NOT_REACHED");
		assertThat(placeStatus(accepted)).isEqualTo("CANCELLED");
		assertThat(placeStatus(waiting)).isEqualTo("CANCELLED");
		// the venue went with the time
		assertThat(venueEnvelope(section)).isNull();
		assertThat(call(HttpMethod.GET, TEACHING + "/group-sections/" + section, w.tutor(), null, 200).get("venueGiven").asBoolean()).isFalse();
		call(HttpMethod.GET, PLACES + "/" + accepted + "/venue", w.family(), null, 404);
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.family().userId(), "TUTORING_GROUP_PLACE_ENDED") == 1 && notices(b.family().userId(),
				"TUTORING_GROUP_PLACE_ENDED") == 1 && notices(w.tutor().userId(), "TUTORING_GROUP_PLACE_ENDED") == 2);
		assertThat(groupRefundsOf(w)).isZero();
		// the tutor's time is free again (the sessions' blocks were released)
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_time_blocks where tutor_id = ? and source_type = 'GROUP_SESSION' and active", Integer.class,
				w.tutor().userId())).isZero();
		// a family can no longer ask for the cancelled time
		assertThat(code(call(HttpMethod.POST, PLACES, w.family(), map("learnerId", w.learnerId(), "sectionId", section), 409))).isEqualTo("tutoring.enrolment_closed");
	}

	@Test
	void aRequestThatIsNotAnsweredEndsByItselfAndAnAnswerAfterItsTimeIsRefused() throws Exception {
		World w = world("expire");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 12, 2, null);
		UUID place = request(w, section);
		this.clock.advance(Duration.ofHours(73));
		// before the job runs, the answer is refused already
		assertThat(code(call(HttpMethod.POST, TEACHING_PLACES + "/" + place + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.group_place_expired");
		this.groupJobs.sections();
		assertThat(placeStatus(place)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select reason_code || '/' || closed_by_role from tutoring_group_places where id = ?", String.class, place))
			.isEqualTo("EXPIRED/SYSTEM");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.family().userId(), "TUTORING_GROUP_PLACE_ENDED") == 1 && notices(w.tutor().userId(),
				"TUTORING_GROUP_PLACE_ENDED") == 1);
		// the job again changes nothing and tells nobody twice
		this.groupJobs.sections();
		assertThat(notices(w.family().userId(), "TUTORING_GROUP_PLACE_ENDED")).isEqualTo(1);
	}

	@Test
	void theSessionsOfAHomeTimeCompleteWithoutMoneyAndTheVenueGoesWhenItEnds() throws Exception {
		World w = world("done");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 4, 2, null);
		UUID place = request(w, section);
		accept(w, place);
		assertThat(sectionStatus(section)).isEqualTo("MIN_REACHED");
		// the first session starts: RUNNING; after the last one ends the job completes the time, its places and erases the venue
		this.clock.advance(Duration.ofDays(4).plusHours(12));
		this.groupJobs.sections();
		assertThat(sectionStatus(section)).isEqualTo("RUNNING");
		call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 200);
		this.clock.advance(Duration.ofDays(8));
		this.groupJobs.sections();
		this.groupJobs.settle();
		assertThat(sectionStatus(section)).isEqualTo("COMPLETED");
		assertThat(placeStatus(place)).isEqualTo("COMPLETED");
		assertThat(this.jdbc.queryForList("select status from tutoring_group_sessions where section_id = ? order by seq", String.class, section))
			.containsExactly("COMPLETED", "COMPLETED");
		assertThat(venueEnvelope(section)).isNull();
		assertThat(code(call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 404))).isEqualTo("tutoring.group_venue_not_found");
		assertThat(code(call(HttpMethod.GET, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), null, 404))).isEqualTo("tutoring.group_venue_not_found");
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_wallet_entries where tutor_id = ? and group_session_id is not null", Integer.class,
				w.tutor().userId())).isZero();
		assertThat(activePlaceBlocks(section)).isZero();
	}

	@Test
	void aTutorWhoIsSuspendedEndsTheTimeAndTheFamiliesAreToldWithTheVenueGone() throws Exception {
		World w = world("susp");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		World b = withAnotherFamily(w, "susp-b");
		UUID place = request(w, section);
		accept(w, place);
		UUID waiting = request(b, section);
		call(HttpMethod.POST, "/api/v1/platform/tutors/" + w.tutor().userId() + "/suspend", this.personas.platformModerator("group-home-moderator"),
				map("reasonCode", "OTHER"), 204);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(sectionStatus(section)).isEqualTo("CANCELLED"));
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_group_sections where id = ?", String.class, section)).isEqualTo("TUTOR_SUSPENDED");
		assertThat(placeStatus(place)).isEqualTo("CANCELLED");
		assertThat(placeStatus(waiting)).isEqualTo("CANCELLED");
		assertThat(venueEnvelope(section)).isNull();
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.family().userId(), "TUTORING_GROUP_PLACE_ENDED") == 1 && notices(b.family().userId(),
				"TUTORING_GROUP_PLACE_ENDED") == 1);
	}

	// --- the venue ----------------------------------------------------------------------------------------

	@Test
	void theVenueIsSealedReadOnDemandByTheTutorAndAcceptedFamiliesOnlyAndEveryReadIsAudited() throws Exception {
		World w = world("venue");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		World b = withAnotherFamily(w, "venue-b");
		UUID accepted = request(w, section);
		UUID waiting = request(b, section);
		accept(w, accepted);
		// sealed: an envelope (v1, the key id, a nonce, the ciphertext), never the words, in no other column
		String envelope = venueEnvelope(section);
		assertThat(envelope).startsWith("v1.t1.").doesNotContain("Bole").doesNotContain("blue");
		assertThat(this.jdbc.queryForObject("select to_jsonb(s)::text from tutoring_group_sections s where id = ?", String.class, section)).doesNotContain("Bole");
		// never in a view or a list
		for (String url : List.of(PLACES, PLACES + "/" + accepted, CLASSES + "/" + classId, CLASSES, TEACHING + "/group-classes", TEACHING + "/group-sections/" + section)) {
			Persona who = url.startsWith(TEACHING) ? w.tutor() : w.family();
			assertThat(call(HttpMethod.GET, url, who, null, 200).toString()).doesNotContain("Bole").doesNotContain("blue gate");
		}
		// the accepted family reads it: no-store, audited
		int before = countAudit("tutoring.group_venue.read");
		var response = perform(HttpMethod.GET, PLACES + "/" + accepted + "/venue", w.family(), null).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		JsonNode view = this.json.readTree(response.getContentAsString());
		assertThat(view.get("venue").asString()).isEqualTo(VENUE);
		assertThat(view.get("readableUntil")).isNotNull();
		assertThat(call(HttpMethod.GET, PLACES + "/" + accepted, w.family(), null, 200).get("capabilities").get("canReadVenue").asBoolean()).isTrue();
		// the tutor reads their own
		assertThat(call(HttpMethod.GET, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), null, 200).get("venue").asString()).isEqualTo(VENUE);
		assertThat(countAudit("tutoring.group_venue.read")).isEqualTo(before + 2);
		// nobody else: a request that is not accepted, another family, another tutor, a place of somebody else
		call(HttpMethod.GET, PLACES + "/" + waiting + "/venue", b.family(), null, 404);
		call(HttpMethod.GET, PLACES + "/" + accepted + "/venue", b.family(), null, 404);
		Persona other = listedTutor("venue-other-tutor", "Maths");
		call(HttpMethod.GET, TEACHING + "/group-sections/" + section + "/venue", other, null, 404);
		call(HttpMethod.GET, TEACHING + "/group-sections/" + section + "/venue", w.family(), null, 404);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", other, map("venue", "Somewhere else entirely"), 404);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.family(), map("venue", "Somewhere else entirely"), 404);
		assertThat(countAudit("tutoring.group_venue.read")).isEqualTo(before + 2);
		// the audit rows carry ids and the role only
		String audit = String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutoring.group_%'",
				String.class));
		assertThat(audit).doesNotContain("Bole").doesNotContain("blue gate");
		// a changed venue: sealed again (a fresh nonce), the accepted family told once (generic), a family that only asked is not
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", "Kazanchis, the library, second floor"), 200);
		assertThat(venueEnvelope(section)).isNotEqualTo(envelope);
		assertThat(call(HttpMethod.GET, PLACES + "/" + accepted + "/venue", w.family(), null, 200).get("venue").asString()).contains("library");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(w.family().userId(), "TUTORING_GROUP_VENUE_CHANGED") == 1);
		assertThat(notices(b.family().userId(), "TUTORING_GROUP_VENUE_CHANGED")).isZero();
		// the window closes after the last session plus a short grace
		this.clock.advance(Duration.ofDays(14));
		call(HttpMethod.GET, PLACES + "/" + accepted + "/venue", w.family(), null, 404);
	}

	@Test
	void theVenueRetentionBackstopErasesAVenueNobodyEnded() throws Exception {
		World w = world("stale");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 4, 2, null);
		assertThat(venueEnvelope(section)).isNotNull();
		assertThat(this.groupJobs.eraseStaleVenues()).isZero();
		// a live time whose last session ended more than the retention period ago and that nothing completed (a job that never ran)
		this.clock.advance(Duration.ofDays(4 + 7 + 31));
		assertThat(this.groupJobs.eraseStaleVenues()).isEqualTo(1);
		assertThat(venueEnvelope(section)).isNull();
		// a draft whose first session is long past can never be published: its venue goes too
		UUID draft = draftSection(w, classId, 2, 1, null);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + draft + "/venue", w.tutor(), map("venue", VENUE), 200);
		assertThat(venueEnvelope(draft)).isNotNull();
		this.clock.advance(Duration.ofDays(5));
		assertThat(this.groupJobs.eraseStaleVenues()).isEqualTo(1);
		assertThat(venueEnvelope(draft)).isNull();
	}

	@Test
	void venueAndRequestCallsFailClosedWhenTheLimitersBackendIsDown() throws Exception {
		World w = world("limit");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		UUID place = request(w, section);
		accept(w, place);
		for (int i = 0; i < 60; i++) {
			call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 200);
		}
		assertThat(code(call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 429))).isEqualTo("tutoring.rate_limited");
		int reads = countAudit("tutoring.group_venue.read");
		String stored = venueEnvelope(section);
		this.store.set(State.DOWN);
		assertThat(code(call(HttpMethod.GET, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), null, 503))).isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", "Changed while down"), 503)))
			.isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.POST, PLACES, w.family(), map("learnerId", w.learnerId(), "sectionId", section), 503))).isEqualTo("rate_limit.unavailable");
		this.store.restore();
		assertThat(countAudit("tutoring.group_venue.read")).isEqualTo(reads);
		assertThat(venueEnvelope(section)).isEqualTo(stored);
	}

	@Test
	void theFamilyReadsNoVenueWhileTheTutorMayNoLongerTeachTheTimeOrTheLinkOfALinkedChildNoLongerHolds() throws Exception {
		World w = world("fam");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		UUID place = request(w, section);
		accept(w, place);
		call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 200);
		// the tutor is no longer in good standing: nobody is shown where to go
		this.jdbc.update("update tutor_profiles set verification_status = 'SUSPENDED' where user_id = ?", w.tutor().userId());
		assertThat(code(call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 404))).isEqualTo("tutoring.group_venue_not_found");
		this.jdbc.update("update tutor_profiles set verification_status = 'VERIFIED' where user_id = ?", w.tutor().userId());
		call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 200);
		// a time for children needs a tutor who passes the checks for minors
		this.jdbc.update("update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE'");
		assertThat(code(call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 404))).isEqualTo("tutoring.group_venue_not_found");
		this.jdbc.update("update verification_requirements set required_for_minors = false");
		call(HttpMethod.GET, PLACES + "/" + place + "/venue", w.family(), null, 200);

		// a linked child: once the link is restricted the adult reads no venue
		UUID school = this.personas.newSchool("home-group-linked-" + UUID.randomUUID().toString().substring(0, 8));
		UUID child = this.personas.newStudent(school, "GroupLinkedKid");
		this.personas.setDateOfBirth(child, java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(10));
		this.personas.linkGuardian(child, w.family().userId(), "ACTIVE", false);
		UUID linked = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "LINKED", "studentId", child), 201), "id");
		UUID second = id(call(HttpMethod.POST, PLACES, w.family(), map("learnerId", linked, "sectionId", section), 201), "id");
		accept(w, second);
		call(HttpMethod.GET, PLACES + "/" + second + "/venue", w.family(), null, 200);
		this.jdbc.update("update student_guardians set custody_restricted = true where student_id = ? and guardian_id = ?", child, w.family().userId());
		assertThat(code(call(HttpMethod.GET, PLACES + "/" + second + "/venue", w.family(), null, 404))).isEqualTo("tutoring.group_venue_not_found");
	}

	@Test
	void aHomeTimeIsNeverHeldOrPaidWithOrWithoutAnInformativePrice() throws Exception {
		for (Long price : new Long[] { null, 15_000L }) {
			World w = world("hold" + (price == null ? "n" : "p"));
			UUID classId = homeClass(w, 1, 3, price);
			UUID section = publishedSection(w, classId, 6, 2, null);
			// the enrolment entry point answers as for a time that does not exist (before the family notice, which is about money)
			assertThat(code(call(HttpMethod.POST, "/api/v1/tutoring/group-enrolments", w.family(), map("learnerId", w.learnerId(), "sectionId", section), 404)))
				.isEqualTo("tutoring.group_section_not_found");
			// the database refuses it too
			org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update("""
					insert into tutoring_group_enrolments (section_id, learner_id, booked_by, tutor_id, amount_minor, currency_code, country_code, sessions_paid,
					                                       status, hold_expires_at)
					values (?, ?, ?, ?, 1000, 'ETB', 'ET', 2, 'HELD', now() + interval '10 minutes')""", section, w.learnerId(), w.family().userId(), w.tutor().userId()))
				.hasMessageContaining("home class");
			assertThat(this.jdbc.queryForObject("select count(*) from tutoring_group_enrolments where section_id = ?", Integer.class, section)).isZero();
		}
	}

	// --- who may ask --------------------------------------------------------------------------------------

	@Test
	void theMinorsRuleAndTheSwitchesDecideWhoMayAsk() throws Exception {
		World w = world("rules");
		UUID childrenClass = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, childrenClass, 6, 2, null);
		// an adult learner (the adult's own self) cannot take a place in a children's class (D64)
		UUID self = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "SELF"), 201), "id");
		assertThat(code(requestCall(w.family(), self, section, 422))).isEqualTo("tutoring.learner_not_eligible");
		// a child cannot take a place in an adults' class
		UUID adultsClass = homeClass(w, 1, 3, null, List.of("ADULT"));
		UUID adultsSection = publishedSection(w, adultsClass, 8, 2, null);
		assertThat(code(requestCall(w.family(), w.learnerId(), adultsSection, 422))).isEqualTo("tutoring.learner_not_eligible");
		requestCall(w.family(), self, adultsSection, 201);
		// a learner that is not the caller's is 404
		World other = withAnotherFamily(w, "rules-other");
		assertThat(code(requestCall(w.family(), other.learnerId(), section, 404))).isEqualTo("tutoring.learner_not_found");
		// a child's request is refused while the tutor does not pass the checks for minors
		this.jdbc.update("update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE'");
		assertThat(code(requestCall(other.family(), other.learnerId(), section, 422))).isEqualTo("tutoring.learner_not_eligible");
		this.jdbc.update("update verification_requirements set required_for_minors = false");
		// the switches: group classes off, home tutorials off, the marketplace off
		set("tutoring.group_classes_enabled", false);
		assertThat(code(requestCall(other.family(), other.learnerId(), section, 403))).isEqualTo("tutoring.group_classes_disabled");
		set("tutoring.group_classes_enabled", true);
		set("tutoring.home_enabled", false);
		assertThat(code(requestCall(other.family(), other.learnerId(), section, 403))).isEqualTo("tutoring.home_disabled");
		homeOn();
		set("tutoring.enabled", false);
		assertThat(code(requestCall(other.family(), other.learnerId(), section, 403))).isEqualTo("tutoring.disabled");
		marketplaceOn();
		// the tutor cannot ask for a place in their own class
		call(HttpMethod.POST, PLACES, w.tutor(), map("learnerId", w.learnerId(), "sectionId", section), 403);
	}

	// --- the capabilities without an exchange rate, and reporting a session at a place ---

	@Test
	void theTeachingCapabilitiesAnswerWithoutAnExchangeRateWhileACommissionAppliesAndTheFloorPreviewSaysWhy() throws Exception {
		World w = world("fx");
		set("tutoring.commission_enabled", true);
		set("tutoring.commission_bps", 1500);
		this.settings.clear("classroom.cost.fx.ETB", com.nemaz.school.tenancy.SettingScope.platform(), this.personas.platformAdmin().userId());
		JsonNode caps = call(HttpMethod.GET, TEACHING + "/group-capabilities", w.tutor(), null, 200);
		assertThat(caps.get("floorApplies").asBoolean()).isTrue();
		assertThat(caps.get("homeEnabled").asBoolean()).isTrue();
		// the preview and an online class still say a rate is missing, and nothing was left rollback-only
		assertThat(code(call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=2&mediaFormat=VIDEO", w.tutor(), null, 422))).isEqualTo("tutoring.fx_rate_missing");
		assertThat(call(HttpMethod.GET, TEACHING + "/group-capabilities", w.tutor(), null, 200).get("floorApplies").asBoolean()).isTrue();
		// no commission: no floor
		set("tutoring.commission_enabled", false);
		assertThat(call(HttpMethod.GET, TEACHING + "/group-capabilities", w.tutor(), null, 200).get("floorApplies").asBoolean()).isFalse();
	}

	@Test
	void aSessionAtAPlaceIsReportableByTheTutorAndTheAdultOfAnAcceptedPlaceOnlyWithAFactsOnlyCase() throws Exception {
		World w = world("rep");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		World b = withAnotherFamily(w, "rep-b");
		World c = withAnotherFamily(w, "rep-c");
		UUID accepted = request(w, section);
		accept(w, accepted);
		UUID waiting = request(b, section);
		UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, section);
		var body = map("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "INAPPROPRIATE");
		// only a request, a family with no place, another tutor: the same refusal as for a session that does not exist
		assertThat(code(call(HttpMethod.POST, "/api/v1/moderation/reports", b.family(), body, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(call(HttpMethod.POST, "/api/v1/moderation/reports", c.family(), body, 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(call(HttpMethod.POST, "/api/v1/moderation/reports", listedTutor("rep-other-tutor", "Maths"), body, 404))).isEqualTo("moderation.target_not_found");
		// the adult of the accepted place reports: the tutor is the subject of a platform case
		call(HttpMethod.POST, "/api/v1/moderation/reports", w.family(), body, 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_type = 'TUTORING_GROUP_SESSION' and target_id = ?", UUID.class, session);
		assertThat(this.jdbc.queryForObject("select queue from moderation_cases where id = ?", String.class, caseId)).isEqualTo("PLATFORM");
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(w.tutor().userId());
		// the tutor's report joins the same case; a second accepted family's too
		call(HttpMethod.POST, "/api/v1/moderation/reports", w.tutor(), body, 201);
		accept(w, waiting);
		call(HttpMethod.POST, "/api/v1/moderation/reports", b.family(), body, 201);
		assertThat(this.jdbc.queryForObject("select report_count from moderation_cases where id = ?", Integer.class, caseId)).isEqualTo(3);
		// the case read: facts only: no venue, no family, no child, no area of a family
		Persona moderator = this.personas.platformModerator("rep-moderator");
		JsonNode content = call(HttpMethod.GET, "/api/v1/moderation/cases/" + caseId + "/content", moderator, null, 200);
		String text = content.get("items").get(0).get("text").asString();
		assertThat(text).contains("delivery=HOME", "acceptedPlaces=2", "session=1 of 2", "TUTOR=" + w.tutor().userId()).doesNotContain("format=");
		assertThat(content.toString()).doesNotContain("Bole", "blue gate", w.family().userId().toString(), b.family().userId().toString(), "Child", "grade", "birth");
		// an ended place reports only the sessions that started before it ended: a session that started, then the place ended
		UUID third = request(c, section);
		accept(w, third);
		this.jdbc.update("update tutoring_group_sessions set starts_at = now() - interval '2 hours', ends_at = now() - interval '1 hour' where id = ?", session);
		call(HttpMethod.POST, PLACES + "/" + third + "/cancel", c.family(), map("reasonCode", "OTHER"), 200);
		call(HttpMethod.POST, "/api/v1/moderation/reports", c.family(), body, 201);
		var later = map("targetType", "TUTORING_GROUP_SESSION", "targetId", this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 2", UUID.class, section),
				"reasonCode", "SPAM");
		assertThat(code(call(HttpMethod.POST, "/api/v1/moderation/reports", c.family(), later, 404))).isEqualTo("moderation.target_not_found");
		// the other adult ends a place: the sessions that start after it ended are no longer reportable by it
		call(HttpMethod.POST, PLACES + "/" + accepted + "/cancel", w.family(), map("reasonCode", "OTHER"), 200);
		var other = map("targetType", "TUTORING_GROUP_SESSION", "targetId", this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 2", UUID.class, section),
				"reasonCode", "SPAM");
		assertThat(code(call(HttpMethod.POST, "/api/v1/moderation/reports", w.family(), other, 404))).isEqualTo("moderation.target_not_found");
	}

	// --- governance ---------------------------------------------------------------------------------------

	@Test
	void theExportHoldsTheAdultsOwnPlacesWithoutTheVenueAndErasureEndsAndRemovesThem() throws Exception {
		World w = world("gov");
		UUID classId = homeClass(w, 1, 3, null);
		UUID section = publishedSection(w, classId, 6, 2, null);
		UUID place = request(w, section);
		accept(w, place);
		PersonalDataHook hook = this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
		String exported = hook.export(new DataSubject(w.family().userId())).data().toString();
		assertThat(exported).contains(place.toString(), "groupPlaces").doesNotContain("Bole").doesNotContain("blue gate");
		// a tutor's export carries no place of a family
		assertThat(hook.export(new DataSubject(w.tutor().userId())).data().toString()).doesNotContain(place.toString());
		// the adult is erased: the place is ended (the tutor's seat is free), the row is gone, the learner's blocks are free
		hook.erase(new ErasureContext(Ids.newId(), w.family().userId(), w.family().userId(), Set.of()));
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_group_places where id = ?", Integer.class, place)).isZero();
		// the place row is gone; a block it left behind would still name it as its source
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learner_blocks where source_type = 'GROUP_PLACE' and source_id = ? and active", Integer.class,
				place)).isZero();
		assertThat(call(HttpMethod.GET, TEACHING + "/group-sections/" + section, w.tutor(), null, 200).get("places")).isEmpty();
		// a learner with a request or a seat cannot be deleted
		World b = withAnotherFamily(w, "gov-b");
		request(b, section);
		assertThat(code(call(HttpMethod.DELETE, LEARNERS + "/" + b.learnerId(), b.family(), null, 409))).isEqualTo("tutoring.learner_has_bookings");
	}

	// --- counts scoped to the test's own rows (the database is shared with every other test class) ----------------

	/** Refunds of a group enrolment or a group session of this world's tutor. */
	private int groupRefundsOf(World w) {
		return this.jdbc.queryForObject("""
				select count(*) from tutoring_refunds r
				where r.group_enrolment_id in (select id from tutoring_group_enrolments where tutor_id = ?)
				   or r.group_session_id in (select gs.id from tutoring_group_sessions gs join tutoring_group_sections s on s.id = gs.section_id where s.tutor_id = ?)""",
				Integer.class, w.tutor().userId(), w.tutor().userId());
	}

	/** Active learner blocks held by the places of this weekly time. */
	private int activePlaceBlocks(UUID section) {
		return this.jdbc.queryForObject("""
				select count(*) from tutoring_learner_blocks
				where source_type = 'GROUP_PLACE' and active and source_id in (select id from tutoring_group_places where section_id = ?)""", Integer.class, section);
	}

}
