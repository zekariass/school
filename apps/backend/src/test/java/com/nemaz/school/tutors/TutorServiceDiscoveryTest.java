package com.nemaz.school.tutors;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, discovery by service: the cards (services offered, the starting price, the media formats), the filters (teaching type,
 * delivery mode, media format, length, price, day and time, the area of a home service), the profile (each active service with
 * prices and lengths, verified qualifications only, canBook) and the safeguarding gate for children. Every filter must describe one
 * ACTIVE service; the order is the directory's and has no money in it.
 */
@IntegrationTest
class TutorServiceDiscoveryTest extends TutorServicesTestSupport {

	private static final String PLAIN_REQUIREMENT = "/api/v1/platform/tutors/requirements/ET/POLICE_CLEARANCE";

	@Autowired
	TutorSafeguardingChecks safeguarding;

	@AfterEach
	void requirementBack() throws Exception {
		// the seed of the owner's decision (D58): the police clearance is required before teaching children
		call(HttpMethod.PATCH, PLAIN_REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", true), 200);
	}

	private String tag;

	private Persona family;

	private Persona a;

	private Persona b;

	private Persona c;

	private Persona d;

	private UUID homeArea;

	/** a: online video (30 for 200.00, 60 for 350.00); b: online audio (60 for 150.00); c: at home (60 for 200.00); d: listed without services. */
	private void world() throws Exception {
		// most of these tests are not about the clearance: it is off for them (the tests of the gate switch it on)
		call(HttpMethod.PATCH, PLAIN_REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", false), 200);
		noCommission();
		homeOn();
		this.tag = "dsc" + Long.toHexString(System.nanoTime());
		this.family = family("dsc-family");
		this.a = listedTutor("dsc-a", this.tag + " maths");
		this.b = listedTutor("dsc-b", this.tag + " maths");
		this.c = listedTutor("dsc-c", this.tag + " maths");
		this.d = listedTutor("dsc-d", this.tag + " maths");
		createService(this.a, online(subjectIds(this.a), "VIDEO", price(30, 20_000), price(60, 35_000)), 201);
		createService(this.b, online(subjectIds(this.b), "AUDIO", price(60, 15_000)), 201);
		this.homeArea = area("Discovery home area");
		createService(this.c, home(subjectIds(this.c), places(this.c, this.homeArea), price(60, 20_000)), 201);
	}

	private List<UUID> search(String filters) throws Exception {
		List<UUID> ids = new ArrayList<>();
		call(HttpMethod.GET, DIR + "/search?q=" + this.tag + ((filters == null) ? "" : "&" + filters), this.family, null, 200).get("items")
			.forEach((card) -> ids.add(UUID.fromString(card.get("tutorId").asString())));
		return ids;
	}

	private JsonNode card(Persona tutor) throws Exception {
		return call(HttpMethod.GET, DIR + "/search?q=" + this.tag, this.family, null, 200).get("items").valueStream()
			.filter((i) -> i.get("tutorId").asString().equals(tutor.userId().toString()))
			.findFirst()
			.orElseThrow();
	}

	private void assertFound(String filters, Persona... expected) throws Exception {
		assertThat(search(filters)).as(filters).containsExactlyInAnyOrderElementsOf(java.util.Arrays.stream(expected).map(Persona::userId).toList());
	}

	// --- cards ---------------------------------------------------------------------------------------------------

	@Test
	void aCardShowsTheServicesOfferedTheStartingPriceAndTheMediaFormatsAndNoRating() throws Exception {
		world();
		JsonNode cardA = card(this.a);
		assertThat(cardA.get("services")).hasSize(1);
		assertThat(cardA.get("services").get(0).get("teachingType").asString()).isEqualTo("INDIVIDUAL");
		assertThat(cardA.get("services").get(0).get("deliveryMode").asString()).isEqualTo("ONLINE");
		assertThat(cardA.get("services").get(0).get("mediaFormat").asString()).isEqualTo("VIDEO");
		assertThat(cardA.get("startingPrice").get("priceMinor").asLong()).isEqualTo(20_000);
		assertThat(cardA.get("startingPrice").get("durationMinutes").asInt()).isEqualTo(30);
		assertThat(cardA.get("startingPrice").get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(cardA.get("mediaFormats").valueStream().map(JsonNode::asString).toList()).containsExactly("VIDEO");
		assertThat(card(this.b).get("mediaFormats").valueStream().map(JsonNode::asString).toList()).containsExactly("AUDIO");
		JsonNode cardC = card(this.c);
		assertThat(cardC.get("services").get(0).get("deliveryMode").asString()).isEqualTo("HOME");
		assertThat(absent(cardC.get("services").get(0), "mediaFormat")).isTrue();
		assertThat(cardC.get("mediaFormats")).isEmpty();
		// a tutor without services keeps a card with none, and no price
		JsonNode cardD = card(this.d);
		assertThat(cardD.get("services")).isEmpty();
		assertThat(absent(cardD, "startingPrice")).isTrue();
		// no rating, no review count, no total: nothing about quality or quantity beyond what the tutor wrote
		assertThat(cardA.toString().toLowerCase()).doesNotContain("rating").doesNotContain("review").doesNotContain("stars");
		// a paused service is gone from the card; while home tutorials are off a home service is not shown either
		UUID serviceA = id(call(HttpMethod.GET, SERVICES, this.a, null, 200).get("services").get(0), "id");
		call(HttpMethod.POST, SERVICES + "/" + serviceA + "/pause", this.a, null, 200);
		assertThat(card(this.a).get("services")).isEmpty();
		assertThat(absent(card(this.a), "startingPrice")).isTrue();
		set("tutoring.home_enabled", false);
		assertThat(card(this.c).get("services")).isEmpty();
		// the order is the directory's: no money in it
		JsonNode ordering = call(HttpMethod.GET, DIR + "/search?q=" + this.tag, this.family, null, 200).get("ordering");
		assertThat(ordering.get("paidPlacement").asBoolean()).isFalse();
		assertThat(ordering.get("factors").valueStream().map(JsonNode::asString).toList()).containsExactly("RELEVANCE", "RECENT_ACTIVITY", "DAILY_ROTATION");
	}

	// --- filters -------------------------------------------------------------------------------------------------

	@Test
	void teachingTypeDeliveryModeAndMediaFormatFilterOnActiveServices() throws Exception {
		world();
		assertFound(null, this.a, this.b, this.c, this.d);
		assertFound("teachingType=INDIVIDUAL", this.a, this.b, this.c);
		assertFound("teachingType=GROUP"); // the parameter exists, nothing matches until group classes
		assertFound("deliveryMode=ONLINE", this.a, this.b);
		assertFound("deliveryMode=HOME", this.c);
		assertFound("mediaFormat=VIDEO", this.a);
		assertFound("mediaFormat=AUDIO", this.b);
		assertFound("deliveryMode=HOME&mediaFormat=VIDEO");
		// home tutorials switched off: no home service is found
		set("tutoring.home_enabled", false);
		assertFound("deliveryMode=HOME");
		assertFound("teachingType=INDIVIDUAL", this.a, this.b);
	}

	@Test
	void lengthAndPriceFilterTheSameServiceAtTheChosenLengthOrPer60Minutes() throws Exception {
		world();
		assertFound("duration=30", this.a);
		assertFound("duration=60", this.a, this.b, this.c);
		assertFound("duration=45");
		// without a length a price is normalised to 60 minutes: a's 30 minutes for 200.00 is 400.00 an hour
		assertFound("minPrice=30000", this.a);
		assertFound("maxPrice=16000", this.b);
		assertFound("minPrice=18000&maxPrice=30000", this.c);
		// with a length the price is that length's price
		assertFound("duration=30&maxPrice=25000", this.a);
		assertFound("duration=60&minPrice=18000&maxPrice=30000", this.c);
		assertFound("duration=60&maxPrice=16000", this.b);
		// every condition holds for one service: a's video price cannot satisfy an audio filter
		assertFound("deliveryMode=ONLINE&mediaFormat=AUDIO&maxPrice=16000", this.b);
		assertFound("deliveryMode=ONLINE&mediaFormat=AUDIO&minPrice=30000");
		// another currency matches nothing; a range that cannot hold is refused
		assertFound("minPrice=1&currencyCode=USD");
		call(HttpMethod.GET, DIR + "/search?q=" + this.tag + "&minPrice=5&maxPrice=1", this.family, null, 400);
		call(HttpMethod.GET, DIR + "/search?q=" + this.tag + "&duration=1", this.family, null, 400);
	}

	@Test
	void dayAndTimeWindowsAreTheTutorsOwnWeeklyPatternAndTheAreaOfAHomeServiceNarrowsHome() throws Exception {
		world();
		call(HttpMethod.PUT, TUTORS + "/me/availability", this.a, map("slots", List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "12:00"))), 200);
		call(HttpMethod.PUT, TUTORS + "/me/availability", this.b, map("slots", List.of(map("dayOfWeek", 1, "startTime", "14:00", "endTime", "16:00"))), 200);
		call(HttpMethod.PUT, TUTORS + "/me/availability", this.c, map("slots", List.of(map("dayOfWeek", 2, "startTime", "09:00", "endTime", "12:00"))), 200);
		assertFound("day=1&timeFrom=10:00&timeTo=11:00", this.a);
		assertFound("timeFrom=14:30&timeTo=15:00", this.b);
		assertFound("day=2&timeFrom=09:00&timeTo=10:00", this.c);
		assertFound("day=1&timeFrom=12:00&timeTo=13:00"); // a window that ends when the asked one starts does not overlap
		assertFound("timeFrom=11:00&timeTo=15:00", this.a, this.b, this.c);
		assertFound("day=1", this.a, this.b);
		call(HttpMethod.GET, DIR + "/search?q=" + this.tag + "&timeFrom=10:00", this.family, null, 400);
		call(HttpMethod.GET, DIR + "/search?q=" + this.tag + "&timeFrom=11:00&timeTo=10:00", this.family, null, 400);
		// the area of a home service: its own places, the area and everything inside it
		assertFound("deliveryMode=HOME&areaId=" + this.homeArea, this.c);
		assertFound("deliveryMode=HOME&areaId=" + area("Discovery elsewhere"));
		assertFound("areaId=" + this.homeArea, this.c);
		// the places of a tutor are not the places of an online service: nobody both teaches online and has a place there
		assertFound("deliveryMode=ONLINE&areaId=" + this.homeArea);
	}

	// --- the profile ---------------------------------------------------------------------------------------------

	@Test
	void theProfileListsActiveServicesWithPricesAndLengthsAndSaysWhetherTheyCanBeBooked() throws Exception {
		world();
		JsonNode profile = call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200);
		assertThat(profile.get("services")).hasSize(1);
		JsonNode service = profile.get("services").get(0);
		assertThat(service.get("deliveryMode").asString()).isEqualTo("ONLINE");
		assertThat(service.get("mediaFormat").asString()).isEqualTo("VIDEO");
		assertThat(service.get("subjects").valueStream().map(JsonNode::asString).toList()).containsExactly(this.tag + " maths");
		assertThat(service.get("prices").valueStream().map((p) -> p.get("durationMinutes").asInt() + ":" + p.get("priceMinor").asLong()).toList())
			.containsExactly("30:20000", "60:35000");
		assertThat(service.get("minNoticeHours").asInt()).isEqualTo(12);
		assertThat(service.get("bookingHorizonDays").asInt()).isEqualTo(30);
		// the marketplace ships off: nothing can be booked yet
		assertThat(service.get("canBook").asBoolean()).isFalse();
		marketplaceOn();
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("services").get(0).get("canBook").asBoolean()).isTrue();
		// a home service shows its places and the travel description
		JsonNode home = call(HttpMethod.GET, DIR + "/tutors/" + this.c.userId(), this.family, null, 200).get("services").get(0);
		assertThat(home.get("areas")).hasSize(1);
		assertThat(absent(home, "mediaFormat")).isTrue();
		// no rating, no contact data
		assertThat(profile.toString().toLowerCase()).doesNotContain("rating").doesNotContain("phone").doesNotContain("email");
		// a paused service is not on the profile
		call(HttpMethod.POST, SERVICES + "/" + id(call(HttpMethod.GET, SERVICES, this.a, null, 200).get("services").get(0), "id") + "/pause", this.a, null, 200);
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("services")).isEmpty();
	}

	@Test
	void aTutorWhoHasNotMetTheRequirementsForMinorsCannotBeBookedForChildrenOnlyForAdults() throws Exception {
		world();
		marketplaceOn();
		// the platform marks the police clearance as required before a tutor teaches children (and no tutor has one accepted)
		JsonNode policy = call(HttpMethod.PATCH, PLAIN_REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", true), 200);
		assertThat(policy.get("requiredForMinors").asBoolean()).isTrue();
		assertThat(this.safeguarding.mayTeachMinors(this.a.userId())).isFalse();
		assertThat(this.safeguarding.mayTeachMinors(UUID.randomUUID())).isFalse();
		assertThat(this.safeguarding.mayTeachMinors(null)).isFalse();
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("services").get(0).get("canBook").asBoolean()).isFalse();
		// a service open to adults only needs no clearance
		UUID service = id(call(HttpMethod.GET, SERVICES, this.a, null, 200).get("services").get(0), "id");
		call(HttpMethod.PATCH, SERVICES + "/" + service, this.a, map("ageGroups", List.of("ADULT")), 200);
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("services").get(0).get("canBook").asBoolean()).isTrue();
		call(HttpMethod.PATCH, SERVICES + "/" + service, this.a, map("clearAgeGroups", true), 200);
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("services").get(0).get("canBook").asBoolean()).isFalse();
		// an accepted document for that requirement makes the tutor pass; a pending or rejected one does not
		UUID media = readyDocument(this.a);
		this.jdbc.update("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id, status)
				select r.id, q.id, ?, 'PENDING' from tutor_verification_requests r, verification_requirements q
				 where r.tutor_id = ? and q.country_code = 'ET' and q.code = 'POLICE_CLEARANCE' order by r.created_at desc limit 1""", media, this.a.userId());
		assertThat(this.safeguarding.mayTeachMinors(this.a.userId())).isFalse();
		this.jdbc.update("update tutor_verification_documents set status = 'REJECTED', reason_code = 'UNREADABLE' where media_id = ?", media);
		assertThat(this.safeguarding.mayTeachMinors(this.a.userId())).isFalse();
		this.jdbc.update("update tutor_verification_documents set status = 'ACCEPTED', reason_code = null where media_id = ?", media);
		assertThat(this.safeguarding.mayTeachMinors(this.a.userId())).isTrue();
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("services").get(0).get("canBook").asBoolean()).isTrue();
		// the other tutors still do not pass; a tutor who is no longer verified does not either
		assertThat(this.safeguarding.mayTeachMinors(this.b.userId())).isFalse();
		this.jdbc.update("update tutor_profiles set verification_status = 'SUSPENDED' where user_id = ?", this.a.userId());
		assertThat(this.safeguarding.mayTeachMinors(this.a.userId())).isFalse();
		this.jdbc.update("update tutor_profiles set verification_status = 'VERIFIED' where user_id = ?", this.a.userId());
		// with nothing required for minors every verified tutor passes
		call(HttpMethod.PATCH, PLAIN_REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", false), 200);
		assertThat(this.safeguarding.mayTeachMinors(this.b.userId())).isTrue();
	}

	@Test
	void aRequirementWithoutADocumentCannotBeRequiredForMinorsAndOnlyAdministratorsChangeIt() throws Exception {
		this.jdbc.update("update verification_requirements set requires_document = false where country_code = 'ET' and code = 'POLICE_CLEARANCE'");
		try {
			assertThat(code(call(HttpMethod.PATCH, PLAIN_REQUIREMENT, this.personas.platformAdmin(), map("requiredForMinors", true), 400))).isEqualTo("tutor.requirement_needs_document");
		}
		finally {
			this.jdbc.update("update verification_requirements set requires_document = true where country_code = 'ET' and code = 'POLICE_CLEARANCE'");
		}
		call(HttpMethod.PATCH, PLAIN_REQUIREMENT, reviewer("minors-reviewer"), map("requiredForMinors", true), 403);
		// the seed: the police clearance is required for minors (owner decision of 10 December 2026), the identity document is not
		JsonNode seeded = call(HttpMethod.GET, "/api/v1/platform/tutors/requirements/ET", this.personas.platformAdmin(), null, 200);
		assertThat(seeded.valueStream().filter((r) -> r.get("requiredForMinors").asBoolean()).map((r) -> r.get("code").asString()).toList())
			.containsExactly("POLICE_CLEARANCE");
	}

	@Test
	void onlyVerifiedQualificationsAreShownAsTypeTitleInstitutionAndYear() throws Exception {
		world();
		this.jdbc.update("""
				insert into tutor_qualifications (tutor_id, qualification_type, title, institution, year_awarded, verification_status, reason_code, document_media_id)
				values (?, 'DEGREE', 'BSc Mathematics', 'Example University', 2015, 'VERIFIED', null, ?),
				       (?, 'CERTIFICATE', 'Pending certificate', 'Somewhere', 2020, 'PENDING', null, null),
				       (?, 'DIPLOMA', 'Rejected diploma', null, null, 'REJECTED', 'MISMATCH', null)""", this.a.userId(), readyDocument(this.a), this.a.userId(), this.a.userId());
		JsonNode qualifications = call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).get("qualifications");
		assertThat(qualifications).hasSize(1);
		JsonNode q = qualifications.get(0);
		assertThat(q.get("type").asString()).isEqualTo("DEGREE");
		assertThat(q.get("title").asString()).isEqualTo("BSc Mathematics");
		assertThat(q.get("institution").asString()).isEqualTo("Example University");
		assertThat(q.get("yearAwarded").asInt()).isEqualTo(2015);
		assertThat(q.propertyNames()).containsExactlyInAnyOrder("type", "title", "institution", "yearAwarded");
		// the whole answer has no trace of a document, a status or a reason
		String all = call(HttpMethod.GET, DIR + "/tutors/" + this.a.userId(), this.family, null, 200).toString();
		assertThat(all).doesNotContain("MISMATCH").doesNotContain("Pending certificate").doesNotContain("Rejected diploma").doesNotContain("documentMediaId")
			.doesNotContain("reasonCode");
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + this.b.userId(), this.family, null, 200).get("qualifications")).isEmpty();
	}

}
