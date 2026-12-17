package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.GroupReferences;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * M47b, the API gaps the web screens of group classes found: the receipt of a paid enrolment, readable references on every view, the
 * observer capability of a session, the copied age groups and the tutor's minors flag, the tutor's teaching limits and price-floor preview,
 * and the platform's enrolment read, first-session instants and refund references.
 */
@IntegrationTest
class GroupApiGapsTest extends GroupTestSupport {

	private static final String ENROLMENT_REFERENCE = "^GRP-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$";

	private static final String RECEIPT_NUMBER = "^GRC-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$";

	@Test
	void theBookingAdultReadsTheReceiptOfAPaidEnrolmentAndNobodyElseDoes() throws Exception {
		Tutor tutor = tutor("grcpt-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Receipted class", 1, 4, 40_000), 5, 10, 2, null);
		Persona family = adult("grcpt-family");
		UUID learner = learner(family, "Receipted");
		JsonNode held = enrol(family, learner, section, 201);
		UUID enrolment = id(held);
		// nothing was paid yet: no receipt (and the same answer for anybody who is not the booking adult)
		assertThat(code(call(HttpMethod.GET, ENROLMENTS + "/" + enrolment + "/receipt", family, null, 404))).isEqualTo("tutoring.receipt_not_found");
		UUID payment = payEnrolment(family, enrolment, "CONFIRMED");
		JsonNode receipt = call(HttpMethod.GET, ENROLMENTS + "/" + enrolment + "/receipt", family, null, 200);
		assertThat(receipt.get("enrolmentId").asString()).isEqualTo(enrolment.toString());
		assertThat(receipt.get("enrolmentReference").asString()).matches(ENROLMENT_REFERENCE).isEqualTo(GroupReferences.enrolment(enrolment));
		assertThat(receipt.get("number").asString()).matches(RECEIPT_NUMBER).isEqualTo(GroupReferences.receipt(payment));
		assertThat(receipt.get("tutor").get("id").asString()).isEqualTo(tutor.id().toString());
		assertThat(receipt.get("tutor").get("displayName").asString()).isNotBlank();
		assertThat(receipt.get("classTitle").asString()).isEqualTo("Receipted class");
		assertThat(receipt.get("sectionId").asString()).isEqualTo(section.toString());
		assertThat(receipt.get("firstSessionAt").asString()).isEqualTo(at(5, 10).toString());
		assertThat(receipt.get("timeZone").asString()).isEqualTo("UTC");
		assertThat(receipt.get("mediaFormat").asString()).isEqualTo("VIDEO");
		assertThat(receipt.get("sessionsPaid").asInt()).isEqualTo(2);
		assertThat(receipt.get("amountMinor").asLong()).isEqualTo(80_000);
		assertThat(receipt.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(receipt.get("paidAt").asString()).isNotBlank();
		assertThat(receipt.get("providerCode").asString()).isEqualTo("SIMULATED");
		assertThat(receipt.get("enrolmentStatus").asString()).isEqualTo("CONFIRMED");
		assertThat(receipt.get("refunds")).isEmpty();
		// no child, no contact, no internal reference
		assertThat(receipt.toString()).doesNotContain("Receipted\"", family.userId().toString(), learner.toString(), reference(payment));
		// the tutor, another adult and an unknown id meet the same 404, and a call without a session 401
		for (Persona other : List.of(tutor.persona(), adult("grcpt-stranger"))) {
			assertThat(code(call(HttpMethod.GET, ENROLMENTS + "/" + enrolment + "/receipt", other, null, 404))).isEqualTo("tutoring.group_enrolment_not_found");
		}
		assertThat(code(call(HttpMethod.GET, ENROLMENTS + "/" + UUID.randomUUID() + "/receipt", family, null, 404))).isEqualTo("tutoring.group_enrolment_not_found");
		call(HttpMethod.GET, ENROLMENTS + "/" + enrolment + "/receipt", null, null, 401);
		// a receipt is not withdrawn by a cancellation: it says what became of the enrolment
		call(HttpMethod.POST, ENROLMENTS + "/" + enrolment + "/cancel", family, map("reasonCode", "NO_LONGER_NEEDED"), 200);
		JsonNode after = call(HttpMethod.GET, ENROLMENTS + "/" + enrolment + "/receipt", family, null, 200);
		assertThat(after.get("enrolmentStatus").asString()).isEqualTo("CANCELLED");
		assertThat(after.get("refunds")).hasSize(1);
		assertThat(after.get("number").asString()).isEqualTo(receipt.get("number").asString());
	}

	@Test
	void everyViewOfAnEnrolmentCarriesTheSameShortReadableReference() throws Exception {
		Tutor tutor = tutor("gref-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Referenced class", 1, 4, 40_000), 5, 10, 2, null);
		Persona family = adult("gref-family");
		JsonNode held = enrol(family, learner(family, "Referenced"), section, 201);
		UUID enrolment = id(held);
		String reference = held.get("reference").asString();
		assertThat(reference).matches(ENROLMENT_REFERENCE).isEqualTo(GroupReferences.enrolment(enrolment));
		payEnrolment(family, enrolment, "CONFIRMED");
		assertThat(call(HttpMethod.GET, ENROLMENTS + "/" + enrolment, family, null, 200).get("reference").asString()).isEqualTo(reference);
		assertThat(call(HttpMethod.GET, ENROLMENTS, family, null, 200).get("items").get(0).get("reference").asString()).isEqualTo(reference);
		JsonNode mine = call(HttpMethod.GET, TEACHING + "/group-sections/" + section, tutor.persona(), null, 200);
		assertThat(mine.get("roster").get(0).get("reference").asString()).isEqualTo(reference);
		Persona ops = admin("gref-ops");
		JsonNode read = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections/" + section, ops, null, 200);
		assertThat(read.get("enrolments").get(0).get("reference").asString()).isEqualTo(reference);
		assertThat(read.get("enrolments").get(0).get("sectionId").asString()).isEqualTo(section.toString());
		// the platform's own read of one enrolment by id (ids, money and states; audited)
		JsonNode one = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-enrolments/" + enrolment, ops, null, 200);
		assertThat(one.get("reference").asString()).isEqualTo(reference);
		assertThat(one.get("status").asString()).isEqualTo("CONFIRMED");
		assertThat(one.get("amountMinor").asLong()).isEqualTo(80_000);
		assertThat(one.get("bookedBy").asString()).isEqualTo(family.userId().toString());
		assertThat(one.toString()).doesNotContain("Referenced");
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.group_enrolment.read' and target_id = ?", enrolment)).isEqualTo(1);
		assertThat(code(call(HttpMethod.GET, PLATFORM_GROUPS + "/group-enrolments/" + UUID.randomUUID(), ops, null, 404))).isEqualTo("tutoring.group_enrolment_not_found");
		for (Persona nobody : List.of(family, tutor.persona())) {
			call(HttpMethod.GET, PLATFORM_GROUPS + "/group-enrolments/" + enrolment, nobody, null, 403);
		}
		// the refund of a cancelled enrolment carries the enrolment's reference (and a lesson's refund its lesson's)
		call(HttpMethod.POST, ENROLMENTS + "/" + enrolment + "/cancel", family, map("reasonCode", "NO_LONGER_NEEDED"), 200);
		JsonNode refunds = call(HttpMethod.GET, PLATFORM + "/refunds?status=REQUESTED&limit=100", admin("gref-finance"), null, 200);
		boolean found = false;
		for (JsonNode r : refunds.get("items")) {
			if (enrolment.toString().equals(r.path("groupEnrolmentId").asString(""))) {
				assertThat(r.get("reference").asString()).isEqualTo(reference);
				found = true;
			}
		}
		assertThat(found).isTrue();
		// derived from the id alone: stable, and no two of a few thousand ids share one
		assertThat(java.util.stream.IntStream.range(0, 3_000)
			.mapToObj((i) -> GroupReferences.enrolment(com.nemaz.school.common.id.Ids.newId()))
			.collect(java.util.stream.Collectors.toSet())).hasSize(3_000);
		assertThat(GroupReferences.enrolment(null)).isNull();
		assertThat(GroupReferences.session(enrolment)).startsWith("GSS-");
	}

	@Test
	void theObserverCapabilityOfASessionFollowsTheJoinWindowAndTheLearnersStanding() throws Exception {
		Tutor tutor = tutor("gobs-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Observed class", 1, 4, 40_000), 2, 10, 2, null);
		Persona family = adult("gobs-family");
		UUID learner = learner(family, "Watcher");
		UUID enrolment = enrolled(family, learner, section);
		List<UUID> sessions = sessionsOf(section);
		Instant first = at(2, 10);
		// not before the window opens, and never while the join itself is closed
		JsonNode early = sessionOf(family, enrolment, 0);
		assertThat(early.get("canJoin").asBoolean()).isFalse();
		assertThat(early.get("canObserve").asBoolean()).isFalse();
		this.clock.moveTo(first.minus(Duration.ofMinutes(5)));
		JsonNode open = sessionOf(family, enrolment, 0);
		assertThat(open.get("canJoin").asBoolean()).isTrue();
		assertThat(open.get("canObserve").asBoolean()).isTrue();
		// the next session of the same time is not open yet
		assertThat(sessionOf(family, enrolment, 1).get("canObserve").asBoolean()).isFalse();
		// what the capability promises, the join gives
		MockHttpServletResponse watch = joinSession(family, sessions.get(0), true);
		assertThat(watch.getStatus()).isEqualTo(200);
		assertThat(this.json.readTree(watch.getContentAsString()).get("role").asString()).isEqualTo("OBSERVER");
		// the learner's row is no longer the adult's to use: exactly what the join refuses
		this.tx.executeWithoutResult((s) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("update tutoring_learners set owner_user_id = ? where id = ?", tutor.id(), learner);
		});
		assertThat(sessionOf(family, enrolment, 0).get("canObserve").asBoolean()).isFalse();
		assertThat(joinSession(family, sessions.get(0), true).getStatus()).isEqualTo(409);
		// after the session ended it is off with the join
		this.clock.moveTo(first.plus(Duration.ofMinutes(61)));
		assertThat(sessionOf(family, enrolment, 0).get("canObserve").asBoolean()).isFalse();
	}

	@org.springframework.beans.factory.annotation.Autowired
	com.nemaz.school.classroom.infrastructure.SimulatedVideoRoomProvider videoProvider;

	@Test
	void aLearnersJoinAnswerNamesTheHostSeatBeforeTheTutorHasJoined() throws Exception {
		Tutor tutor = tutor("ghost-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Host ref class", 1, 4, 40_000), 2, 10, 1, null);
		Persona family = adult("ghost-family");
		Persona second = adult("ghost-second");
		enrolled(family, learner(family, "Early"), section);
		enrolled(second, learner(second, "Later"), section);
		UUID session = sessionsOf(section).get(0);
		this.clock.moveTo(at(2, 10).minus(Duration.ofMinutes(5)));
		// a family joins before the tutor: the answer already carries the host seat's reference, a seat with no join and no presence yet
		JsonNode early = this.json.readTree(joinSession(family, session, false).getContentAsString());
		String hostRef = early.get("hostRef").asString();
		assertThat(hostRef).hasSizeGreaterThanOrEqualTo(16).doesNotContain(tutor.id().toString());
		assertThat(hostRef).isNotEqualTo(this.jdbc.queryForObject("""
				select s.seat_ref from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_id = ? and s.subject_user_id = ?""", String.class, session, family.userId()));
		assertThat(this.jdbc.queryForObject("""
				select s.joins from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_id = ? and s.role = 'HOST'""", Integer.class, session)).isZero();
		// the tutor then joins that same seat; every other family and an observer get the same reference
		JsonNode host = this.json.readTree(joinSession(tutor.persona(), session, false).getContentAsString());
		assertThat(host.get("hostRef").asString()).isEqualTo(hostRef);
		assertThat(this.json.readTree(joinSession(second, session, false).getContentAsString()).get("hostRef").asString()).isEqualTo(hostRef);
		assertThat(this.json.readTree(joinSession(second, session, true).getContentAsString()).get("hostRef").asString()).isEqualTo(hostRef);
		assertThat(this.jdbc.queryForObject("""
				select count(*) from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_id = ? and s.role = 'HOST'""", Integer.class, session)).isEqualTo(1);
		// the provider's id for the tutor is exactly that reference
		String meeting = this.jdbc.queryForObject("select provider_meeting_id from classroom_rooms where owner_type = 'GROUP_SESSION' and owner_id = ?",
				String.class, session);
		assertThat(this.videoProvider.participantsOf(meeting)).anySatisfy((p) -> assertThat(p.customParticipantId()).isEqualTo(hostRef));
	}

	private JsonNode sessionOf(Persona family, UUID enrolment, int index) throws Exception {
		return call(HttpMethod.GET, ENROLMENTS + "/" + enrolment, family, null, 200).get("sessions").get(index);
	}

	@Test
	void sectionViewsCarryTheCopiedAgeGroupsAndTheTutorsMinorsFlagAndFirstSessionAreRead() throws Exception {
		Tutor tutor = tutor("gages-tutor");
		UUID children = publishedSection(tutor, publishedClass(tutor, "Kids class", 1, 4, 40_000, "{PRIMARY,LOWER_SECONDARY}"), 5, 10, 2, null);
		UUID adults = publishedSection(tutor, publishedClass(tutor, "Grown class", 1, 4, 40_000, "{ADULT}"), 5, 14, 2, null);
		Persona family = adult("gages-family");
		// the class changes after the time was published: the time's own copy stays
		UUID kidsClass = this.jdbc.queryForObject("select class_id from tutoring_group_sections where id = ?", UUID.class, children);
		this.jdbc.update("update tutoring_group_classes set age_groups = cast('{UPPER_SECONDARY}' as text[]) where id = ?", kidsClass);
		JsonNode detail = call(HttpMethod.GET, CLASSES + "/" + kidsClass, family, null, 200);
		JsonNode time = detail.get("weeklyTimes").get(0);
		assertThat(ages(time.get("ageGroups"))).containsExactly("PRIMARY", "LOWER_SECONDARY");
		UUID grownClass = this.jdbc.queryForObject("select class_id from tutoring_group_sections where id = ?", UUID.class, adults);
		assertThat(ages(call(HttpMethod.GET, CLASSES + "/" + grownClass, family, null, 200).get("weeklyTimes").get(0).get("ageGroups"))).containsExactly("ADULT");
		// the search's cards carry them too
		JsonNode search = call(HttpMethod.GET, CLASSES + "?limit=50", family, null, 200);
		boolean seen = false;
		for (JsonNode card : search.get("items")) {
			if (grownClass.toString().equals(card.get("id").asString())) {
				assertThat(ages(card.get("weeklyTimes").get(0).get("ageGroups"))).containsExactly("ADULT");
				seen = true;
			}
		}
		assertThat(seen).isTrue();
		// the tutor's own views: the summary, the single time and the platform's reads
		JsonNode mine = call(HttpMethod.GET, TEACHING + "/group-classes/" + kidsClass, tutor.persona(), null, 200);
		assertThat(ages(mine.get("sections").get(0).get("ageGroups"))).containsExactly("PRIMARY", "LOWER_SECONDARY");
		assertThat(ages(call(HttpMethod.GET, TEACHING + "/group-sections/" + children, tutor.persona(), null, 200).get("ageGroups")))
			.containsExactly("PRIMARY", "LOWER_SECONDARY");
		Persona ops = admin("gages-ops");
		JsonNode platform = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections?tutorId=" + tutor.id(), ops, null, 200);
		assertThat(platform.get("items")).hasSize(2);
		for (JsonNode s : platform.get("items")) {
			boolean kids = children.toString().equals(s.get("id").asString());
			assertThat(ages(s.get("ageGroups"))).containsExactlyElementsOf(kids ? List.of("PRIMARY", "LOWER_SECONDARY") : List.of("ADULT"));
			assertThat(s.get("firstSessionAt").asString()).isEqualTo((kids ? at(5, 10) : at(5, 14)).toString());
		}
		assertThat(call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections/" + adults, ops, null, 200).get("firstSessionAt").asString()).isEqualTo(at(5, 14).toString());
		// the tutor passes the checks for minors: a flag only (a list and a single class say the same), nothing about documents
		assertThat(mine.get("mayTeachMinors").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, TEACHING + "/group-classes", tutor.persona(), null, 200).get(0).get("mayTeachMinors").asBoolean()).isTrue();
		assertThat(mine.toString()).doesNotContain("document", "requirement");
		boolean strict = count("select count(*) from verification_requirements where country_code = ? and required_for_minors", COUNTRY) > 0;
		if (strict) {
			this.jdbc.update("update tutor_verification_documents set status = 'REJECTED' where request_id in (select id from tutor_verification_requests where tutor_id = ?)",
					tutor.id());
			assertThat(call(HttpMethod.GET, TEACHING + "/group-classes/" + kidsClass, tutor.persona(), null, 200).get("mayTeachMinors").asBoolean()).isFalse();
		}
	}

	private static List<String> ages(JsonNode node) {
		java.util.ArrayList<String> out = new java.util.ArrayList<>();
		node.forEach((n) -> out.add(n.isString() ? n.asString() : n.toString()));
		return out;
	}

	@Test
	void theTutorReadsTheTeachingLimitsAndThePriceFloorTheCreationChecksAgainst() throws Exception {
		Tutor tutor = tutor("gcap-tutor");
		JsonNode caps = call(HttpMethod.GET, TEACHING + "/group-capabilities", tutor.persona(), null, 200);
		assertThat(caps.get("enabled").asBoolean()).isTrue();
		assertThat(caps.get("countryCode").asString()).isEqualTo(COUNTRY);
		assertThat(caps.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(caps.get("minLearners").asInt()).isEqualTo(1);
		assertThat(caps.get("maxLearners").asInt()).isEqualTo(12);
		assertThat(caps.get("maxSessions").asInt()).isEqualTo(12);
		assertThat(caps.get("floorApplies").asBoolean()).isTrue();
		assertThat(caps.get("mayTeachMinors").asBoolean()).isTrue();
		assertThat(ages(caps.get("durations"))).contains("60");
		// the platform's limits move the answer
		set("tutoring.group_max_learners", 6);
		set("tutoring.group_max_sessions", 8);
		JsonNode changed = call(HttpMethod.GET, TEACHING + "/group-capabilities", tutor.persona(), null, 200);
		assertThat(changed.get("maxLearners").asInt()).isEqualTo(6);
		assertThat(changed.get("maxSessions").asInt()).isEqualTo(8);
		// the floor is the one the creation is checked against
		JsonNode floor = call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=2&mediaFormat=VIDEO", tutor.persona(), null, 200);
		assertThat(floor.get("applies").asBoolean()).isTrue();
		assertThat(floor.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(floor.get("minutes").asInt()).isEqualTo(60);
		assertThat(floor.get("minLearners").asInt()).isEqualTo(2);
		long minimum = floor.get("floorMinor").asLong();
		assertThat(minimum).isPositive();
		JsonNode audio = call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=2&mediaFormat=AUDIO", tutor.persona(), null, 200);
		assertThat(audio.get("floorMinor").asLong()).isLessThan(minimum);
		JsonNode below = call(HttpMethod.POST, TEACHING + "/group-classes", tutor.persona(), classBody(tutor, minimum - 1), 422);
		assertThat(code(below)).isEqualTo("tutoring.price_below_floor");
		assertThat(below.get("floorMinor").asLong()).isEqualTo(minimum);
		call(HttpMethod.POST, TEACHING + "/group-classes", tutor.persona(), classBody(tutor, minimum), 201);
		// closed inputs
		assertThat(code(call(HttpMethod.GET, TEACHING + "/price-floor?minutes=61&minLearners=2", tutor.persona(), null, 400))).isEqualTo("tutoring.duration_invalid");
		assertThat(code(call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=7", tutor.persona(), null, 400))).isEqualTo("tutoring.group_seats_invalid");
		assertThat(code(call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=0", tutor.persona(), null, 400))).isEqualTo("tutoring.group_seats_invalid");
		call(HttpMethod.GET, TEACHING + "/price-floor?minLearners=2", tutor.persona(), null, 400);
		// no commission, no floor
		set("tutoring.commission_enabled", false);
		JsonNode none = call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=2", tutor.persona(), null, 200);
		assertThat(none.get("applies").asBoolean()).isFalse();
		assertThat(none.path("floorMinor").isMissingNode() || none.path("floorMinor").isNull()).isTrue();
		assertThat(call(HttpMethod.GET, TEACHING + "/group-capabilities", tutor.persona(), null, 200).get("floorApplies").asBoolean()).isFalse();
		// group classes switched off: the capabilities still answer (a client learns "off" without an error)
		set("tutoring.group_classes_enabled", false);
		assertThat(call(HttpMethod.GET, TEACHING + "/group-capabilities", tutor.persona(), null, 200).get("enabled").asBoolean()).isFalse();
		// only a tutor reads them: everybody else meets "no profile"
		for (Persona other : List.of(adult("gcap-family"), admin("gcap-admin"))) {
			assertThat(code(call(HttpMethod.GET, TEACHING + "/group-capabilities", other, null, 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.GET, TEACHING + "/price-floor?minutes=60&minLearners=2", other, null, 404))).isEqualTo("tutor.profile_not_found");
		}
		call(HttpMethod.GET, TEACHING + "/group-capabilities", null, null, 401);
	}

	private java.util.Map<String, Object> classBody(Tutor tutor, long price) {
		return map("title", "Floor circle", "description", "Checking the floor", "subjectId", subjectOf(tutor), "ageGroups", List.of("PRIMARY"), "mediaFormat",
				"VIDEO", "pricePerSessionMinor", price, "sessionMinutes", 60, "minLearners", 2, "maxLearners", 4);
	}

}
