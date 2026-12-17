package com.nemaz.school.tutors;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, the tutor's services: who may manage them, what a service needs, the price floor (and its fail-closed refusal without an
 * exchange rate), the profile summary that follows the active services, the reviewed words, and what happens when a subject or a
 * place a service points at goes away.
 */
@IntegrationTest
class TutorServicesTest extends TutorServicesTestSupport {

	private static final String ME = TUTORS + "/me";

	private String status(Persona tutor, UUID service) throws Exception {
		return call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services").valueStream()
			.filter((s) -> s.get("id").asString().equals(service.toString()))
			.findFirst()
			.orElseThrow()
			.get("status")
			.asString();
	}

	// --- who ---------------------------------------------------------------------------------------------------------

	@Test
	void onlyATutorManagesServicesAndTheDirectoryMustBeOn() throws Exception {
		Persona plain = adult("svc-plain");
		Persona student = this.personas.get(Name.STUDENT_A1);
		Persona tutor = tutor("svc-who-tutor");
		Persona other = tutor("svc-who-other");
		noCommission();
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		List<UUID> subjects = subjectIds(tutor);
		for (Persona who : List.of(plain, student)) {
			assertThat(code(call(HttpMethod.GET, SERVICES, who, null, 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.POST, SERVICES, who, online(subjects, "VIDEO", price(60, 1000)), 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.GET, ME + "/availability/exceptions", who, null, 404))).isEqualTo("tutor.profile_not_found");
		}
		JsonNode created = createService(tutor, online(subjects, "VIDEO", price(60, 1000)), 201);
		UUID id = id(created, "id");
		// another tutor's service is not there
		assertThat(code(call(HttpMethod.PATCH, SERVICES + "/" + id, other, map("bufferMinutes", 5), 404))).isEqualTo("tutor.service_not_found");
		assertThat(code(call(HttpMethod.POST, SERVICES + "/" + id + "/pause", other, null, 404))).isEqualTo("tutor.service_not_found");
		assertThat(code(call(HttpMethod.DELETE, SERVICES + "/" + id, other, null, 404))).isEqualTo("tutor.service_not_found");
		setDirectory(false);
		assertThat(code(call(HttpMethod.GET, SERVICES, tutor, null, 403))).isEqualTo("tutor.directory_disabled");
		assertThat(code(call(HttpMethod.POST, SERVICES, tutor, online(subjects, "VIDEO", price(60, 1000)), 403))).isEqualTo("tutor.directory_disabled");
	}

	// --- what a service needs ----------------------------------------------------------------------------------------

	@Test
	void aServiceNeedsItsModeMediaSubjectsAndAPricePerLengthFromThePlatformsList() throws Exception {
		noCommission();
		Persona tutor = tutor("svc-needs-tutor");
		Persona other = tutor("svc-needs-other");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths", "Physics")), 200);
		call(HttpMethod.PUT, ME + "/subjects", other, map("subjects", List.of("Chemistry")), 200);
		List<UUID> subjects = subjectIds(tutor);
		// the list the platform allows, the currency of prices and the marketplace state
		JsonNode empty = call(HttpMethod.GET, SERVICES, tutor, null, 200);
		assertThat(empty.get("services")).isEmpty();
		assertThat(empty.get("durations").valueStream().map(JsonNode::asInt).toList()).containsExactly(30, 45, 60, 90);
		assertThat(empty.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(empty.get("homeEnabled").asBoolean()).isFalse();
		assertThat(empty.get("bookingOpen").asBoolean()).isFalse();
		// online needs a media format, home must not have one
		assertThat(code(createService(tutor, map("deliveryMode", "ONLINE", "subjectIds", subjects, "prices", List.of(price(60, 1000))), 400))).isEqualTo("tutoring.service_invalid");
		// subjects must be the tutor's own, each once
		assertThat(code(createService(tutor, online(subjectIds(other), "VIDEO", price(60, 1000)), 400))).isEqualTo("tutoring.service_invalid");
		assertThat(code(createService(tutor, online(List.of(subjects.get(0), subjects.get(0)), "VIDEO", price(60, 1000)), 400))).isEqualTo("tutoring.service_invalid");
		assertThat(code(createService(tutor, online(List.of(Ids.newId()), "VIDEO", price(60, 1000)), 400))).isEqualTo("tutoring.service_invalid");
		// lengths come from the platform's list, once each
		assertThat(code(createService(tutor, online(subjects, "VIDEO", price(50, 1000)), 400))).isEqualTo("tutoring.duration_invalid");
		assertThat(code(createService(tutor, online(subjects, "VIDEO", price(60, 1000), price(60, 2000)), 400))).isEqualTo("tutoring.service_invalid");
		// an online service has no places and no travel description
		assertThat(code(createService(tutor, map("deliveryMode", "ONLINE", "mediaFormat", "VIDEO", "subjectIds", subjects, "locationIds", List.of(Ids.newId()), "prices",
				List.of(price(60, 1000))), 400))).isEqualTo("tutoring.service_invalid");
		// the platform may change the list of lengths
		set("tutoring.durations", List.of(20, 60));
		assertThat(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("durations").valueStream().map(JsonNode::asInt).toList()).containsExactly(20, 60);
		assertThat(code(createService(tutor, online(subjects, "VIDEO", price(30, 1000)), 400))).isEqualTo("tutoring.duration_invalid");
		JsonNode created = createService(tutor, map("deliveryMode", "ONLINE", "mediaFormat", "AUDIO", "subjectIds", subjects, "ageGroups", List.of("ADULT", "PRIMARY"),
				"minNoticeHours", 24, "bookingHorizonDays", 60, "bufferMinutes", 15, "prices", List.of(price(20, 500), price(60, 1200))), 201);
		assertThat(created.get("deliveryMode").asString()).isEqualTo("ONLINE");
		assertThat(created.get("mediaFormat").asString()).isEqualTo("AUDIO");
		assertThat(created.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(created.get("subjects")).hasSize(2);
		assertThat(created.get("ageGroups").valueStream().map(JsonNode::asString).toList()).containsExactly("PRIMARY", "ADULT");
		assertThat(created.get("minNoticeHours").asInt()).isEqualTo(24);
		assertThat(created.get("bookingHorizonDays").asInt()).isEqualTo(60);
		assertThat(created.get("bufferMinutes").asInt()).isEqualTo(15);
		assertThat(created.get("prices")).hasSize(2);
		assertThat(created.get("prices").get(0).get("currencyCode").asString()).isEqualTo("ETB");
		// one service per delivery mode
		assertThat(code(createService(tutor, online(subjects, "VIDEO", price(60, 1000)), 409))).isEqualTo("tutoring.service_exists");
		// an update replaces the lists and keeps what it does not name
		UUID id = id(created, "id");
		JsonNode changed = call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("prices", List.of(price(60, 1500)), "bufferMinutes", 0), 200);
		assertThat(changed.get("prices")).hasSize(1);
		assertThat(changed.get("minNoticeHours").asInt()).isEqualTo(24);
		assertThat(changed.get("bufferMinutes").asInt()).isEqualTo(0);
		assertThat(code(call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("subjectIds", subjectIds(other)), 400))).isEqualTo("tutoring.service_invalid");
		assertThat(code(call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("travelDescription", "Near the market"), 400))).isEqualTo("tutoring.service_invalid");
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("minNoticeHours", 721), 400);
		// delete
		call(HttpMethod.DELETE, SERVICES + "/" + id, tutor, null, 204);
		assertThat(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services")).isEmpty();
	}

	@Test
	void aHomeServiceNeedsHomeOpenAndAtLeastOneOfTheTutorsOwnPlaces() throws Exception {
		noCommission();
		Persona tutor = tutor("svc-home-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		List<UUID> subjects = subjectIds(tutor);
		List<UUID> places = places(tutor, area("Home area one"), area("Home area two"));
		assertThat(code(createService(tutor, home(subjects, places, price(60, 1000)), 403))).isEqualTo("tutoring.home_disabled");
		homeOn();
		assertThat(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("homeEnabled").asBoolean()).isTrue();
		// places are required and must be the tutor's own
		assertThat(code(createService(tutor, map("deliveryMode", "HOME", "subjectIds", subjects, "prices", List.of(price(60, 1000))), 400))).isEqualTo("tutoring.service_invalid");
		Persona other = tutor("svc-home-other");
		List<UUID> foreign = places(other, area("Foreign place"));
		assertThat(code(createService(tutor, home(subjects, foreign, price(60, 1000)), 400))).isEqualTo("tutoring.service_invalid");
		// a home service has no media format
		assertThat(code(createService(tutor, map("deliveryMode", "HOME", "mediaFormat", "VIDEO", "subjectIds", subjects, "locationIds", places, "prices",
				List.of(price(60, 1000))), 400))).isEqualTo("tutoring.service_invalid");
		JsonNode created = createService(tutor, map("deliveryMode", "HOME", "subjectIds", subjects, "locationIds", places, "travelDescription", "I come to you",
				"prices", List.of(price(60, 2000))), 201);
		assertThat(created.get("locations")).hasSize(2);
		assertThat(created.get("travelDescription").asString()).isEqualTo("I come to you");
		assertThat(absent(created, "mediaFormat")).isTrue();
	}

	// --- the price floor ---------------------------------------------------------------------------------------------

	@Test
	void anOnlinePriceBelowTheFloorIsRefusedWithTheFloorAndWithoutAnExchangeRateTheCurrencyFailsClosed() throws Exception {
		Persona tutor = tutor("svc-floor-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		List<UUID> subjects = subjectIds(tutor);
		// commission is on (15 %) and no exchange rate is set for the birr: online prices are refused, and the view says why
		JsonNode view = call(HttpMethod.GET, SERVICES, tutor, null, 200);
		assertThat(view.get("floorsUnavailable").asBoolean()).isTrue();
		assertThat(view.get("floors")).isEmpty();
		assertThat(code(createService(tutor, online(subjects, "VIDEO", price(60, 999_999_999)), 422))).isEqualTo("tutoring.fx_rate_missing");
		// 130 birr to one unit of the cost currency: video, 60 minutes = 0.002 x 60 x 2 x 1.5 / 0.15 = 2.40 -> 312.00 birr
		set("classroom.cost.fx.ETB", 130);
		view = call(HttpMethod.GET, SERVICES, tutor, null, 200);
		assertThat(view.get("floorsUnavailable").asBoolean()).isFalse();
		long videoFloor = view.get("floors").valueStream()
			.filter((f) -> f.get("mediaFormat").asString().equals("VIDEO") && f.get("durationMinutes").asInt() == 60)
			.findFirst()
			.orElseThrow()
			.get("floorMinor")
			.asLong();
		assertThat(videoFloor).isEqualTo(31_200);
		long audioFloor = view.get("floors").valueStream()
			.filter((f) -> f.get("mediaFormat").asString().equals("AUDIO") && f.get("durationMinutes").asInt() == 60)
			.findFirst()
			.orElseThrow()
			.get("floorMinor")
			.asLong();
		assertThat(audioFloor).isEqualTo(7_800);
		JsonNode refused = createService(tutor, online(subjects, "VIDEO", price(60, 31_199)), 422);
		assertThat(code(refused)).isEqualTo("tutoring.price_below_floor");
		assertThat(refused.get("floorMinor").asLong()).isEqualTo(31_200);
		assertThat(refused.get("durationMinutes").asInt()).isEqualTo(60);
		assertThat(refused.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(refused.get("detail").asString()).contains("312.00 ETB");
		// one price of two below its floor: the whole request is refused and nothing is written
		assertThat(code(createService(tutor, online(subjects, "VIDEO", price(60, 31_200), price(30, 100)), 422))).isEqualTo("tutoring.price_below_floor");
		assertThat(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services")).isEmpty();
		UUID id = id(createService(tutor, online(subjects, "VIDEO", price(60, 31_200)), 201), "id");
		// a price change below the floor is refused too; the same price in an audio service is fine at the audio floor
		assertThat(code(call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("prices", List.of(price(60, 31_000))), 422))).isEqualTo("tutoring.price_below_floor");
		// the platform raises a rate: a paused service cannot resume below the new floor
		call(HttpMethod.POST, SERVICES + "/" + id + "/pause", tutor, null, 200);
		set("classroom.cost.video_per_minute_micro_usd", 4000);
		assertThat(code(call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 422))).isEqualTo("tutoring.price_below_floor");
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("prices", List.of(price(60, 62_400))), 200);
		assertThat(call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 200).get("status").asString()).isEqualTo("ACTIVE");
	}

	@Test
	void withoutACommissionThereIsNoFloor() throws Exception {
		Persona tutor = tutor("svc-nofloor-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		List<UUID> subjects = subjectIds(tutor);
		noCommission();
		JsonNode view = call(HttpMethod.GET, SERVICES, tutor, null, 200);
		assertThat(view.get("floors")).isEmpty();
		assertThat(view.get("floorsUnavailable").asBoolean()).isFalse();
		createService(tutor, online(subjects, "VIDEO", price(60, 100)), 201);
		// a commission of zero is no commission either
		call(HttpMethod.DELETE, SERVICES + "/" + id(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services").get(0), "id"), tutor, null, 204);
		set("tutoring.commission_enabled", true);
		set("tutoring.commission_bps", 0);
		createService(tutor, online(subjects, "VIDEO", price(60, 100)), 201);
	}

	// --- the profile summary -----------------------------------------------------------------------------------------

	@Test
	void theProfileSummaryFollowsTheActiveServicesAndTheOldSettingsStopAtThem() throws Exception {
		noCommission();
		Persona tutor = tutor("svc-summary-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		List<UUID> subjects = subjectIds(tutor);
		// a tutor listed before services keeps what they set: nothing is made from old data
		JsonNode before = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(before.get("teachesInPerson").asBoolean()).isTrue();
		assertThat(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services")).isEmpty();
		UUID online = id(createService(tutor, online(subjects, "VIDEO", price(30, 25_000), price(60, 40_000)), 201), "id");
		JsonNode settings = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(settings.get("teachesOnline").asBoolean()).isTrue();
		assertThat(settings.get("teachesInPerson").asBoolean()).isFalse();
		assertThat(settings.get("rate").get("fromMinor").asLong()).isEqualTo(25_000);
		assertThat(settings.get("rate").get("unit").asString()).isEqualTo("SESSION");
		assertThat(settings.get("rate").get("currencyCode").asString()).isEqualTo("ETB");
		// the delivery flags and the rate are the services' now
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("teachesInPerson", true), 409))).isEqualTo("tutor.settings_from_services");
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("rateFromMinor", 1, "rateUnit", "HOUR", "currencyCode", "ETB"), 409)))
			.isEqualTo("tutor.settings_from_services");
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("clearRate", true), 409))).isEqualTo("tutor.settings_from_services");
		// the other settings still change, and the same value is no change
		call(HttpMethod.PATCH, ME + "/directory", tutor, map("acceptingLearners", false, "teachesOnline", true), 200);
		// a cheaper service of another mode lowers the starting rate and sets the other flag
		homeOn();
		List<UUID> places = places(tutor, area("Summary area"));
		UUID home = id(createService(tutor, home(subjects, places, price(60, 9_000)), 201), "id");
		settings = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(settings.get("teachesInPerson").asBoolean()).isTrue();
		assertThat(settings.get("rate").get("fromMinor").asLong()).isEqualTo(9_000);
		// pausing removes a service from the summary; both paused: nowhere and no rate
		call(HttpMethod.POST, SERVICES + "/" + home + "/pause", tutor, null, 200);
		assertThat(call(HttpMethod.GET, ME, tutor, null, 200).get("settings").get("rate").get("fromMinor").asLong()).isEqualTo(25_000);
		call(HttpMethod.POST, SERVICES + "/" + online + "/pause", tutor, null, 200);
		settings = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(settings.get("teachesOnline").asBoolean()).isFalse();
		assertThat(settings.get("teachesInPerson").asBoolean()).isFalse();
		assertThat(absent(settings, "rate")).isTrue();
		// pausing twice is the same; resuming brings it back
		assertThat(call(HttpMethod.POST, SERVICES + "/" + online + "/pause", tutor, null, 200).get("status").asString()).isEqualTo("PAUSED");
		assertThat(call(HttpMethod.POST, SERVICES + "/" + online + "/resume", tutor, null, 200).get("status").asString()).isEqualTo("ACTIVE");
		assertThat(call(HttpMethod.GET, ME, tutor, null, 200).get("settings").get("teachesOnline").asBoolean()).isTrue();
		// deleting the last services leaves the tutor teaching nowhere until they say how they teach again
		call(HttpMethod.DELETE, SERVICES + "/" + online, tutor, null, 204);
		call(HttpMethod.DELETE, SERVICES + "/" + home, tutor, null, 204);
		settings = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(settings.get("teachesOnline").asBoolean()).isFalse();
		call(HttpMethod.PATCH, ME + "/directory", tutor, map("teachesOnline", true), 200);
	}

	// --- reviewed words ----------------------------------------------------------------------------------------------

	@Test
	void theWordsOfAServiceAreReviewedWithTheListingAndNumbersAreNot() throws Exception {
		noCommission();
		Persona tutor = listedTutor("svc-words-tutor", "Maths");
		Persona family = family("svc-words-family");
		assertThat(visible(family, tutor)).isTrue();
		List<UUID> subjects = subjectIds(tutor);
		// a service without words changes nothing the reviewers see
		UUID id = id(createService(tutor, online(subjects, "VIDEO", price(60, 1000)), 201), "id");
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("prices", List.of(price(60, 2000)), "bufferMinutes", 10), 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		// its description is words families read: the listing goes back to review and out of the directory
		int rev = Integer.parseInt(profileColumn(tutor, "listing_content_rev"));
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("description", "Patient lessons with worked examples."), 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("PENDING_REVIEW");
		assertThat(Integer.parseInt(profileColumn(tutor, "listing_content_rev"))).isEqualTo(rev + 1);
		assertThat(visible(family, tutor)).isFalse();
		// the reviewer sees the words
		JsonNode queue = call(HttpMethod.GET, REVIEW + "/listing-reviews", reviewer("svc-words-reviewer"), null, 200);
		JsonNode item = queue.get("items").valueStream().filter((i) -> i.get("tutorId").asString().equals(tutor.userId().toString())).findFirst().orElseThrow();
		assertThat(item.get("serviceTexts").valueStream().map(JsonNode::asString).toList()).containsExactly("Patient lessons with worked examples.");
		approveListing(tutor);
		assertThat(visible(family, tutor)).isTrue();
		// a paused service's words are not shown, so they wait until it resumes
		call(HttpMethod.POST, SERVICES + "/" + id + "/pause", tutor, null, 200);
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("description", "A new description written while paused."), 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("PENDING_REVIEW");
		approveListing(tutor);
		// pausing and resuming again changes no words: still listed
		call(HttpMethod.POST, SERVICES + "/" + id + "/pause", tutor, null, 200);
		call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		// a description is plain text and at most 1,000 characters
		assertThat(code(call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("description", "x".repeat(1001)), 400))).isEqualTo("validation_failed");
		// removing the words needs no review
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("clearDescription", true), 200);
		assertThat(absent(call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services").get(0), "description")).isTrue();
	}

	@Test
	void wordsChangedAtAnyTimeStayUnreviewedUntilAReviewerApprovesWhateverTheStatus() throws Exception {
		noCommission();
		Persona tutor = listedTutor("svc-pause-tutor", "Maths");
		Persona reviewer = reviewer("svc-pause-reviewer");
		UUID id = id(createService(tutor, online(subjectIds(tutor), "VIDEO", price(60, 1000)), 201), "id");
		// the words are edited and the service is paused while the listing waits for review: the reviewer still sees them
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("description", "Words typed just before pausing."), 200);
		call(HttpMethod.POST, SERVICES + "/" + id + "/pause", tutor, null, 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("PENDING_REVIEW");
		JsonNode item = call(HttpMethod.GET, REVIEW + "/listing-reviews", reviewer, null, 200).get("items").valueStream()
			.filter((i) -> i.get("tutorId").asString().equals(tutor.userId().toString()))
			.findFirst()
			.orElseThrow();
		assertThat(item.get("serviceTexts").valueStream().map(JsonNode::asString).toList()).containsExactly("Words typed just before pausing.");
		assertThat(this.jdbc.queryForObject("select unreviewed_text from tutor_services where id = ?", Boolean.class, id)).isTrue();
		// approving the listing is what clears the flag; resuming afterwards needs no second review
		approveListing(tutor);
		assertThat(this.jdbc.queryForObject("select unreviewed_text from tutor_services where id = ?", Boolean.class, id)).isFalse();
		call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		// the other order: paused first, words changed meanwhile: the listing is not touched, the flag is set, resuming sends it to review and the queue shows the text
		call(HttpMethod.POST, SERVICES + "/" + id + "/pause", tutor, null, 200);
		call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("description", "Written while paused."), 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		assertThat(this.jdbc.queryForObject("select unreviewed_text from tutor_services where id = ?", Boolean.class, id)).isTrue();
		call(HttpMethod.POST, SERVICES + "/" + id + "/resume", tutor, null, 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("PENDING_REVIEW");
		// and a service the system paused (it lost its subject) keeps the flag too: no way round the review
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Chemistry")), 200);
		assertThat(this.jdbc.queryForObject("select status from tutor_services where id = ?", String.class, id)).isEqualTo("PAUSED");
		assertThat(this.jdbc.queryForObject("select unreviewed_text from tutor_services where id = ?", Boolean.class, id)).isTrue();
		JsonNode queue = call(HttpMethod.GET, REVIEW + "/listing-reviews", reviewer, null, 200).get("items").valueStream()
			.filter((i) -> i.get("tutorId").asString().equals(tutor.userId().toString()))
			.findFirst()
			.orElseThrow();
		assertThat(queue.get("serviceTexts").valueStream().map(JsonNode::asString).toList()).containsExactly("Written while paused.");
	}

	@Test
	void aNullAgeGroupIsAMistakeNotAServerError() throws Exception {
		noCommission();
		Persona tutor = tutor("svc-null-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		java.util.List<Object> withNull = new java.util.ArrayList<>();
		withNull.add("ADULT");
		withNull.add(null);
		assertThat(code(createService(tutor, map("deliveryMode", "ONLINE", "mediaFormat", "VIDEO", "subjectIds", subjectIds(tutor), "ageGroups", withNull, "prices",
				List.of(price(60, 1000))), 400))).isEqualTo("tutoring.service_invalid");
		UUID id = id(createService(tutor, online(subjectIds(tutor), "VIDEO", price(60, 1000)), 201), "id");
		assertThat(code(call(HttpMethod.PATCH, SERVICES + "/" + id, tutor, map("ageGroups", withNull), 400))).isEqualTo("tutoring.service_invalid");
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("ageGroups", withNull), 400))).isEqualTo("tutor.age_groups_invalid");
	}

	@Test
	void aFloorThatDoesNotFitANumberIs422AndTheViewSaysFloorsAreUnavailable() throws Exception {
		Persona tutor = tutor("svc-huge-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		set("classroom.cost.fx.ETB", 1_000_000_000);
		set("classroom.cost.video_per_minute_micro_usd", 1_000_000);
		set("classroom.cost.safety_factor_pct", 1000);
		set("tutoring.commission_bps", 1);
		set("tutoring.durations", List.of(480));
		assertThat(code(createService(tutor, online(subjectIds(tutor), "VIDEO", price(480, 1_000_000_000_000L)), 422))).isEqualTo("tutoring.price_floor_unreachable");
		JsonNode view = call(HttpMethod.GET, SERVICES, tutor, null, 200);
		assertThat(view.get("floorsUnavailable").asBoolean()).isTrue();
		assertThat(view.get("floors")).isEmpty();
	}

	@Test
	void aHomeServiceDoesNotMakeATutorInPersonOrSetTheRateWhileHomeTutorialsAreOff() throws Exception {
		noCommission();
		homeOn();
		Persona tutor = tutor("svc-homeoff-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		List<UUID> subjects = subjectIds(tutor);
		createService(tutor, online(subjects, "VIDEO", price(60, 9_000)), 201);
		createService(tutor, home(subjects, places(tutor, area("Home off area")), price(60, 3_000)), 201);
		JsonNode on = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(on.get("teachesInPerson").asBoolean()).isTrue();
		assertThat(on.get("rate").get("fromMinor").asLong()).isEqualTo(3_000);
		// the switch goes off: the summary follows (a listener recomputes) and the old in-person filter agrees at once
		set("tutoring.home_enabled", false);
		org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(20)).until(() -> !profileColumn(tutor, "teaches_in_person").equals("true"));
		JsonNode off = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(off.get("teachesInPerson").asBoolean()).isFalse();
		assertThat(off.get("rate").get("fromMinor").asLong()).isEqualTo(9_000);
		Persona family = family("svc-homeoff-family");
		assertThat(call(HttpMethod.GET, DIR + "/search?mode=IN_PERSON&acceptingOnly=false", family, null, 200).get("items").valueStream()
			.noneMatch((c) -> c.get("tutorId").asString().equals(tutor.userId().toString()))).isTrue();
		// and back on
		homeOn();
		org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(20)).until(() -> profileColumn(tutor, "teaches_in_person").equals("true"));
		// a home service made while the switch is off cannot exist (403), so the only way here is a switch turned off later
	}

	// --- what a service points at ------------------------------------------------------------------------------------

	@Test
	void aServiceThatLosesAllItsSubjectsOrPlacesIsPausedNotLeftBroken() throws Exception {
		noCommission();
		homeOn();
		Persona tutor = tutor("svc-reconcile-tutor");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths", "Physics")), 200);
		List<UUID> subjects = subjectIds(tutor);
		UUID areaA = area("Reconcile A");
		UUID areaB = area("Reconcile B");
		List<UUID> places = places(tutor, areaA, areaB);
		UUID online = id(createService(tutor, online(subjects, "VIDEO", price(60, 1000)), 201), "id");
		UUID home = id(createService(tutor, home(subjects, places, price(60, 1000)), 201), "id");
		// replacing the places keeps the rows of areas that stay, so the home service keeps its place
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", areaA, "neighbourhood", "Near the bridge"))), 200);
		JsonNode homeView = call(HttpMethod.GET, SERVICES, tutor, null, 200).get("services").valueStream().filter((s) -> s.get("id").asString().equals(home.toString())).findFirst().orElseThrow();
		assertThat(homeView.get("locations")).hasSize(1);
		assertThat(homeView.get("status").asString()).isEqualTo("ACTIVE");
		// dropping every place pauses the home service
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of()), 200);
		assertThat(status(tutor, home)).isEqualTo("PAUSED");
		assertThat(code(call(HttpMethod.POST, SERVICES + "/" + home + "/resume", tutor, null, 400))).isEqualTo("tutoring.service_invalid");
		// dropping one of two subjects leaves the online service alone; dropping both pauses it
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths")), 200);
		assertThat(status(tutor, online)).isEqualTo("ACTIVE");
		call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Chemistry")), 200);
		assertThat(status(tutor, online)).isEqualTo("PAUSED");
		assertThat(code(call(HttpMethod.POST, SERVICES + "/" + online + "/resume", tutor, null, 400))).isNotEmpty();
		JsonNode settings = call(HttpMethod.GET, ME, tutor, null, 200).get("settings");
		assertThat(settings.get("teachesOnline").asBoolean()).isFalse();
	}

	// --- days off ----------------------------------------------------------------------------------------------------

	@Test
	void daysOffAreAddedListedAndRemovedByTheirOwnerAndMustMakeSense() throws Exception {
		Persona tutor = tutor("svc-off-tutor");
		Persona other = tutor("svc-off-other");
		String url = ME + "/availability/exceptions";
		String today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
		String in3 = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(3).toString();
		String in5 = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(5).toString();
		String yesterday = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(3).toString();
		assertThat(call(HttpMethod.GET, url, tutor, null, 200).get("items")).isEmpty();
		JsonNode range = call(HttpMethod.POST, url, tutor, map("startsOn", in3, "endsOn", in5), 201);
		assertThat(range.get("timeZone").asString()).isNotEmpty();
		JsonNode window = call(HttpMethod.POST, url, tutor, map("startsOn", in3, "endsOn", in3, "startTime", "10:00", "endTime", "11:30", "timeZone", "Africa/Nairobi"), 201);
		assertThat(window.get("timeZone").asString()).isEqualTo("Africa/Nairobi");
		assertThat(call(HttpMethod.GET, url, tutor, null, 200).get("items")).hasSize(2);
		assertThat(call(HttpMethod.GET, url, other, null, 200).get("items")).isEmpty();
		// nonsense is refused
		for (Object body : List.of(map("startsOn", in5, "endsOn", in3), map("startsOn", yesterday, "endsOn", yesterday),
				map("startsOn", in3, "endsOn", in5, "startTime", "10:00", "endTime", "11:00"), map("startsOn", in3, "endsOn", in3, "startTime", "10:00"),
				map("startsOn", in3, "endsOn", in3, "startTime", "11:00", "endTime", "10:00"), map("startsOn", today, "endsOn", today, "timeZone", "Mars/Base"),
				map("startsOn", in3, "endsOn", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(900).toString()))) {
			assertThat(code(call(HttpMethod.POST, url, tutor, body, 400))).as(String.valueOf(body)).isEqualTo("tutoring.time_off_invalid");
		}
		// only the owner removes one
		UUID id = id(range, "id");
		assertThat(code(call(HttpMethod.DELETE, url + "/" + id, other, null, 404))).isEqualTo("tutor.time_off_not_found");
		call(HttpMethod.DELETE, url + "/" + id, tutor, null, 204);
		assertThat(call(HttpMethod.GET, url, tutor, null, 200).get("items")).hasSize(1);
		assertThat(code(call(HttpMethod.DELETE, url + "/" + id, tutor, null, 404))).isEqualTo("tutor.time_off_not_found");
	}

}
