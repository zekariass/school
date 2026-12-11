package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * The home tutorial tests (M48): the marketplace and home tutorials switched on (and back to the shipped defaults afterwards), the
 * requirement of "required for minors" off unless a test asks, a tutor in the directory with an ACTIVE HOME service that covers an area, a
 * family with a learner in a woreda inside that area, and helpers for the two sets of endpoints. The requests (and with them their areas
 * and sealed addresses) are removed after each test, before the reference rows the tests made.
 */
abstract class HomeRequestTestSupport extends TutorServicesTestSupport {

	static final String HOME = "/api/v1/tutoring/home-requests";

	static final String TUTOR_HOME = "/api/v1/tutors/me/home-requests";

	static final String LEARNERS = "/api/v1/tutoring/learners";

	/** The people and places of one arrangement: the tutor and their HOME service, the family, the learner (a child of 9) and the family's area. */
	record World(Persona tutor, UUID serviceId, UUID serviceArea, UUID familyArea, Persona family, UUID learnerId) {
	}

	private List<UUID> minorsRequirements = List.of();

	@BeforeEach
	void homeWorld() {
		marketplaceOn();
		homeOn();
		this.minorsRequirements = this.jdbc.queryForList("select id from verification_requirements where required_for_minors", UUID.class);
		this.jdbc.update("update verification_requirements set required_for_minors = false");
	}

	@AfterEach
	void homeCleanUp() {
		this.jdbc.update("delete from tutoring_home_requests");
		for (String key : List.of("tutoring.home_address_retention_days", "tutoring.home_request_expiry_hours")) {
			try {
				this.settings.clear(key, com.nemaz.school.tenancy.SettingScope.platform(), this.personas.platformAdmin().userId());
			}
			catch (com.nemaz.school.common.error.ApiException ex) {
				// nothing to clear
			}
		}
		this.jdbc.update("update verification_requirements set required_for_minors = false");
		for (UUID id : this.minorsRequirements) {
			this.jdbc.update("update verification_requirements set required_for_minors = true where id = ?", id);
		}
	}

	/** A listed tutor with an ACTIVE HOME service (60 and 90 minutes, a 30 minute buffer) covering one sub-city, and a family with a child in a woreda of it. */
	protected World world(String label) throws Exception {
		return world(label, null);
	}

	protected World world(String label, List<String> ageGroups) throws Exception {
		Persona tutor = listedTutor(label + "-tutor", "Maths");
		UUID serviceArea = area(label + " sub-city");
		List<UUID> places = places(tutor, serviceArea);
		java.util.Map<String, Object> service = map("deliveryMode", "HOME", "subjectIds", subjectIds(tutor), "locationIds", places, "minNoticeHours", 12,
				"bookingHorizonDays", 30, "bufferMinutes", 30, "prices", List.of(price(60, 2_000), price(90, 3_000)));
		if (ageGroups != null) {
			service.put("ageGroups", ageGroups);
		}
		UUID serviceId = id(createService(tutor, service, 201), "id");
		Persona family = family(label + "-family");
		UUID learner = id(call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "Child" + label.replaceAll("[^A-Za-z]", ""), "birthYear",
				LocalDate.now(ZoneOffset.UTC).getYear() - 9, "birthMonth", 3), 201), "id");
		UUID familyArea = area(label + " woreda", serviceArea);
		assertThat(visible(family, tutor)).as("the tutor is in the directory").isTrue();
		return new World(tutor, serviceId, serviceArea, familyArea, family, learner);
	}

	/** Another family (an adult with a child of 9 of their own). */
	protected World withAnotherFamily(World w, String label) throws Exception {
		Persona family = family(label + "-family");
		UUID learner = id(call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "Other" + label.replaceAll("[^A-Za-z]", ""), "birthYear",
				LocalDate.now(ZoneOffset.UTC).getYear() - 9, "birthMonth", 3), 201), "id");
		return new World(w.tutor(), w.serviceId(), w.serviceArea(), w.familyArea(), family, learner);
	}

	/** A day at ten o'clock UTC, {@code days} from the clock's today. */
	protected Instant day(int days) {
		return this.clock.instant().truncatedTo(ChronoUnit.DAYS).plus(Duration.ofDays(days)).plus(Duration.ofHours(10));
	}

	protected static java.util.Map<String, Object> time(Instant startsAt, int minutes) {
		return map("startsAt", startsAt.toString(), "durationMinutes", minutes);
	}

	@SafeVarargs
	protected final java.util.Map<String, Object> body(World w, java.util.Map<String, Object>... times) {
		return map("tutorId", w.tutor().userId(), "serviceId", w.serviceId(), "learnerId", w.learnerId(), "areaId", w.familyArea(), "preferredTimes", List.of(times));
	}

	/** A valid request of the world's family: two preferred times, 60 minutes each, three and four days ahead. */
	protected java.util.Map<String, Object> valid(World w) {
		return body(w, time(day(3), 60), time(day(4), 60));
	}

	protected JsonNode ask(World w) throws Exception {
		return call(HttpMethod.POST, HOME, w.family(), valid(w), 201);
	}

	protected UUID asked(World w) throws Exception {
		return id(ask(w), "id");
	}

	/** The request after the tutor accepted all its preferred times. */
	protected UUID accepted(World w) throws Exception {
		UUID id = asked(w);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		return id;
	}

	protected ResultActions post(String url, Persona as, Object body, String idempotencyKey) throws Exception {
		var builder = request(HttpMethod.POST, url).with(as.bearer()).contentType(MediaType.APPLICATION_JSON);
		if (body != null) {
			builder = builder.content(this.json.writeValueAsString(body));
		}
		if (idempotencyKey != null) {
			builder = builder.header("Idempotency-Key", idempotencyKey);
		}
		return this.mvc.perform(builder);
	}

	protected String status(String url, Persona as) throws Exception {
		return call(HttpMethod.GET, url, as, null, 200).get("status").asString();
	}

	protected String dbStatus(UUID id) {
		return this.jdbc.queryForObject("select status from tutoring_home_requests where id = ?", String.class, id);
	}

	protected String envelope(UUID id) {
		return this.jdbc.queryForObject("select address_envelope from tutoring_home_requests where id = ?", String.class, id);
	}

}
