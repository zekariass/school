package com.nemaz.school.tutors;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, the bookable slots of a service (read only): the tutor's weekly windows in the tutor's zone minus days off, notice, horizon,
 * buffer and busy times; the audience of the profile read; its own rate limit that fails closed. The arithmetic itself (daylight
 * saving included) is {@link SlotCalculatorTest}.
 */
@IntegrationTest
class TutorSlotsApiTest extends TutorServicesTestSupport {

	/** The zone of the tutor country's default: where the weekly windows of these tests are. */
	private static final ZoneId ZONE = ZoneId.of("Africa/Addis_Ababa");

	@Autowired
	ControllableRateLimitStore rateLimits;

	@AfterEach
	void restoreRateLimits() {
		this.rateLimits.restore();
	}

	private Persona family;

	private Persona tutor;

	private UUID service;

	/** A tutor with a Monday window 09:00 to 12:00 (the country's zone) and an online service for 30 and 60 minutes. */
	private void world(int notice, int horizon, int buffer) throws Exception {
		noCommission();
		this.family = family("slots-family");
		this.tutor = listedTutor("slots-tutor", "Maths");
		call(HttpMethod.PUT, TUTORS + "/me/availability", this.tutor, map("slots", List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "12:00"))), 200);
		this.service = id(createService(this.tutor, map("deliveryMode", "ONLINE", "mediaFormat", "VIDEO", "subjectIds", subjectIds(this.tutor), "minNoticeHours", notice,
				"bookingHorizonDays", horizon, "bufferMinutes", buffer, "prices", List.of(price(60, 35_000), price(30, 20_000)))), "id");
	}

	private JsonNode createService(Persona tutor, java.util.Map<String, Object> body) throws Exception {
		return createService(tutor, body, 201);
	}

	private static Instant tomorrow() {
		return LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	private String slotsUrl(UUID tutorId, UUID serviceId, int duration, Instant from, Instant to) {
		return DIR + "/tutors/" + tutorId + "/services/" + serviceId + "/slots?duration=" + duration + "&from=" + from + "&to=" + to;
	}

	private List<ZonedDateTime> starts(JsonNode answer) {
		List<ZonedDateTime> starts = new ArrayList<>();
		answer.get("slots").forEach((s) -> starts.add(Instant.parse(s.get("startsAt").asString()).atZone(ZONE)));
		return starts;
	}

	// --- the answer ------------------------------------------------------------------------------------------------

	@Test
	void theSlotsAreTheWeeklyWindowsInTheTutorsZoneForTheAskedLength() throws Exception {
		world(0, 60, 0);
		Instant from = tomorrow();
		JsonNode answer = call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, from.plusSeconds(14 * 86_400L)), this.family, null, 200);
		assertThat(answer.get("timeZone").asString()).isEqualTo(ZONE.getId());
		assertThat(answer.get("durationMinutes").asInt()).isEqualTo(60);
		assertThat(answer.get("price").get("priceMinor").asLong()).isEqualTo(35_000);
		assertThat(answer.get("price").get("currencyCode").asString()).isEqualTo("ETB");
		List<ZonedDateTime> starts = starts(answer);
		// two Mondays in fourteen days, five starts each (9:00 to 11:00 on the half hour, the hour ending by noon)
		assertThat(starts).hasSize(10).allSatisfy((s) -> {
			assertThat(s.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
			assertThat(s.toLocalTime()).isBetween(LocalTime.of(9, 0), LocalTime.of(11, 0));
		});
		assertThat(starts.getFirst().toLocalTime()).isEqualTo(LocalTime.of(9, 0));
		// each slot is exactly its length
		answer.get("slots").forEach((s) -> assertThat(Instant.parse(s.get("endsAt").asString()).getEpochSecond() - Instant.parse(s.get("startsAt").asString()).getEpochSecond())
			.isEqualTo(3600));
		// thirty minutes: two more starts per Monday
		JsonNode half = call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 30, from, from.plusSeconds(14 * 86_400L)), this.family, null, 200);
		assertThat(half.get("slots")).hasSize(2 * 5 + 2 * 1).hasSize(12);
		assertThat(half.get("price").get("priceMinor").asLong()).isEqualTo(20_000);
		// nothing is written: the same question gives the same answer
		assertThat(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, from.plusSeconds(14 * 86_400L)), this.family, null, 200)).isEqualTo(answer);
	}

	@Test
	void daysOffNoticeHorizonBufferAndBusyTimesTakeSlotsAway() throws Exception {
		world(0, 60, 0);
		Instant from = tomorrow();
		Instant to = from.plusSeconds(14 * 86_400L);
		List<ZonedDateTime> all = starts(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, to), this.family, null, 200));
		LocalDate firstMonday = all.getFirst().toLocalDate();
		// a whole Monday off
		JsonNode off = call(HttpMethod.POST, TUTORS + "/me/availability/exceptions", this.tutor, map("startsOn", firstMonday.toString(), "endsOn", firstMonday.toString()), 201);
		List<ZonedDateTime> afterOff = starts(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, to), this.family, null, 200));
		assertThat(afterOff).hasSize(5).allSatisfy((s) -> assertThat(s.toLocalDate()).isNotEqualTo(firstMonday));
		call(HttpMethod.DELETE, TUTORS + "/me/availability/exceptions/" + id(off, "id"), this.tutor, null, 204);
		// an hour off on the first Monday (10:00 to 11:00) leaves 09:00 and 11:00
		call(HttpMethod.POST, TUTORS + "/me/availability/exceptions", this.tutor,
				map("startsOn", firstMonday.toString(), "endsOn", firstMonday.toString(), "startTime", "10:00", "endTime", "11:00"), 201);
		List<ZonedDateTime> partial = starts(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, to), this.family, null, 200));
		assertThat(partial.stream().filter((s) -> s.toLocalDate().equals(firstMonday)).map(ZonedDateTime::toLocalTime).toList())
			.containsExactly(LocalTime.of(9, 0), LocalTime.of(11, 0));
		// the tutor's other lessons (the booking milestone reports them through the port): 09:00 to 10:00 on the other Monday
		LocalDate secondMonday = firstMonday.plusDays(7);
		this.busy.add(this.tutor.userId(), ZonedDateTime.of(secondMonday, LocalTime.of(9, 0), ZONE).toInstant(), ZonedDateTime.of(secondMonday, LocalTime.of(10, 0), ZONE).toInstant());
		List<ZonedDateTime> withBusy = starts(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, to), this.family, null, 200));
		assertThat(withBusy.stream().filter((s) -> s.toLocalDate().equals(secondMonday)).map(ZonedDateTime::toLocalTime).toList())
			.containsExactly(LocalTime.of(10, 0), LocalTime.of(10, 30), LocalTime.of(11, 0));
		// a buffer of 30 minutes keeps the half hour after it free too
		call(HttpMethod.PATCH, SERVICES + "/" + this.service, this.tutor, map("bufferMinutes", 30), 200);
		List<ZonedDateTime> buffered = starts(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, to), this.family, null, 200));
		assertThat(buffered.stream().filter((s) -> s.toLocalDate().equals(secondMonday)).map(ZonedDateTime::toLocalTime).toList())
			.containsExactly(LocalTime.of(10, 30), LocalTime.of(11, 0));
		// a booking horizon and a notice that leave nothing in the range
		call(HttpMethod.PATCH, SERVICES + "/" + this.service, this.tutor, map("bufferMinutes", 0, "minNoticeHours", 720), 200);
		assertThat(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, to), this.family, null, 200).get("slots")).isEmpty();
		call(HttpMethod.PATCH, SERVICES + "/" + this.service, this.tutor, map("minNoticeHours", 0, "bookingHorizonDays", 1), 200);
		assertThat(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from.plusSeconds(7 * 86_400L), to), this.family, null, 200).get("slots")).isEmpty();
	}

	@Test
	void theRangeIsAtMostFourteenDaysAndTheLengthMustBeOneOfTheServicesPrices() throws Exception {
		world(0, 60, 0);
		Instant from = tomorrow();
		assertThat(code(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, from.plusSeconds(15 * 86_400L)), this.family, null, 400)))
			.isEqualTo("tutoring.slots_range_invalid");
		assertThat(code(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, from), this.family, null, 400))).isEqualTo("tutoring.slots_range_invalid");
		call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, from.plusSeconds(14 * 86_400L)), this.family, null, 200);
		assertThat(code(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 45, from, from.plusSeconds(86_400L)), this.family, null, 404))).isEqualTo("tutor.service_not_found");
		assertThat(code(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), UUID.randomUUID(), 60, from, from.plusSeconds(86_400L)), this.family, null, 404))).isEqualTo("tutor.service_not_found");
	}

	// --- who -------------------------------------------------------------------------------------------------------

	@Test
	void theAudienceIsTheProfilesAndAPausedServiceOrAnUnlistedTutorIsNotThere() throws Exception {
		world(0, 60, 0);
		Instant from = tomorrow();
		String url = slotsUrl(this.tutor.userId(), this.service, 60, from, from.plusSeconds(86_400L));
		// a student has no directory; an adult who is not verified is refused; anonymous callers too
		assertThat(code(call(HttpMethod.GET, url, this.personas.get(Name.STUDENT_A1), null, 404))).isEqualTo("tutor.directory_not_found");
		Persona unverified = this.personas.newUser("slots-unverified");
		this.jdbc.update("update users set date_of_birth = ? where id = ?", java.sql.Date.valueOf(LocalDate.now(ZoneOffset.UTC).minusYears(10)), unverified.userId());
		call(HttpMethod.GET, url, unverified, null, 403);
		call(HttpMethod.GET, url, null, null, 401);
		// a tutor who is not in the directory is not found, whatever the reason
		this.jdbc.update("update tutor_profiles set listing_status = 'SUSPENDED' where user_id = ?", this.tutor.userId());
		assertThat(code(call(HttpMethod.GET, url, this.family, null, 404))).isEqualTo("tutor.directory_not_found");
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED' where user_id = ?", this.tutor.userId());
		// another tutor's service id is not this tutor's
		Persona other = listedTutor("slots-other", "Maths");
		assertThat(code(call(HttpMethod.GET, slotsUrl(other.userId(), this.service, 60, from, from.plusSeconds(86_400L)), this.family, null, 404))).isEqualTo("tutor.service_not_found");
		// a paused service has no slots; the directory off is the directory's own 403
		call(HttpMethod.POST, SERVICES + "/" + this.service + "/pause", this.tutor, null, 200);
		assertThat(code(call(HttpMethod.GET, url, this.family, null, 404))).isEqualTo("tutor.service_not_found");
		call(HttpMethod.POST, SERVICES + "/" + this.service + "/resume", this.tutor, null, 200);
		call(HttpMethod.GET, url, this.family, null, 200);
		setDirectory(false);
		assertThat(code(call(HttpMethod.GET, url, this.family, null, 403))).isEqualTo("tutor.directory_disabled");
	}

	@Test
	void aHomeServiceHasNoSlotsWhileHomeTutorialsAreOffAndTheLimitFailsClosed() throws Exception {
		world(0, 60, 0);
		homeOn();
		List<UUID> places = places(this.tutor, area("Slots place"));
		UUID home = id(createService(this.tutor, home(subjectIds(this.tutor), places, price(60, 10_000)), 201), "id");
		Instant from = tomorrow();
		String url = slotsUrl(this.tutor.userId(), home, 60, from, from.plusSeconds(86_400L));
		call(HttpMethod.GET, url, this.family, null, 200);
		set("tutoring.home_enabled", false);
		assertThat(code(call(HttpMethod.GET, url, this.family, null, 404))).isEqualTo("tutor.service_not_found");
		// the limit is its own and fails closed: with the counters unavailable the request is not processed
		this.rateLimits.set(ControllableRateLimitStore.State.DOWN);
		assertThat(code(call(HttpMethod.GET, slotsUrl(this.tutor.userId(), this.service, 60, from, from.plusSeconds(86_400L)), this.family, null, 503))).isEqualTo("rate_limit.unavailable");
	}

}
