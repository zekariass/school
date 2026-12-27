package com.nemaz.school.calendar;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.RecordingTranslationProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Translate" of events (proposed decision D76): school calendar events for those who see them (the calendar's own rule),
 * never parent meetings or personal events, off by default, the class's students' names masked.
 */
@IntegrationTest
class EventTranslationTest extends CalendarTestSupport {

	@Autowired
	RecordingTranslationProvider translator;

	@AfterEach
	void resetTranslator() {
		this.translator.reset();
	}

	private static String url(UUID id) {
		return event(id) + "/translation?language=om";
	}

	@Test
	void classEventsForTheirAudienceWithTheClassNamesMasked() throws Exception {
		Cal c = cal("ev-tr-class");
		UUID id = create(c, c.admin(), with(timed("Science fair", "CLASS", now().plus(Duration.ofDays(3))), "classId",
				c.class1A().toString(), "description", "Abel and his classmates show their projects"));
		String name = this.jdbc.queryForObject("select given_name from users where id = ?", String.class, c.a1());
		assertThat(failure(HttpMethod.POST, url(id), c.gA1(), null, 403)).isEqualTo("event.translation_disabled");
		setting(c.schoolId(), "calendar.translation.enabled", true);
		assertThat(failure(HttpMethod.POST, url(id), c.gA1(), null, 503)).isEqualTo("translation.unavailable");
		this.translator.available(true);
		for (Persona outsider : List.of(c.gB1(), c.gX(), c.gRevoked(), c.outsider(), c.otherAdmin(), c.studentB1())) {
			assertThat(statusOf(HttpMethod.POST, url(id), outsider, null)).as(outsider.name()).isEqualTo(404);
		}
		assertThat(this.translator.received()).isEmpty();
		JsonNode translated = call(HttpMethod.POST, url(id), c.gA1(), null, 200);
		assertThat(translated.get("title").asString()).isEqualTo("[om] Science fair");
		assertThat(translated.get("body").asString()).startsWith("[om] ").contains(name);
		assertThat(translated.get("machineTranslated").asBoolean()).isTrue();
		assertThat(this.translator.received()).hasSize(2);
		this.translator.received().forEach((r) -> assertThat(r.text()).doesNotContain(name));
		// a school event too, for the school's families
		UUID school = schoolEvent(c, "Holiday", now().plus(Duration.ofDays(5)));
		JsonNode holiday = call(HttpMethod.POST, url(school), c.gX(), null, 200);
		assertThat(holiday.get("title").asString()).isEqualTo("[om] Holiday");
		assertThat(holiday.path("body").isNull() || holiday.path("body").isMissingNode()).isTrue();
	}

	@Test
	void parentMeetingsAndPersonalEventsAreNeverTranslated() throws Exception {
		Cal c = cal("ev-tr-meeting");
		setting(c.schoolId(), "calendar.translation.enabled", true);
		this.translator.available(true);
		UUID meeting = meeting(c, c.lead1A(), c.a1());
		assertThat(failure(HttpMethod.POST, url(meeting), c.gA1(), null, 403)).isEqualTo("event.translation_not_allowed");
		assertThat(failure(HttpMethod.POST, url(meeting), c.lead1A(), null, 403)).isEqualTo("event.translation_not_allowed");
		UUID personal = UUID.fromString(call(HttpMethod.POST, "/api/v1/me/events", c.gA1(),
				timed("Dentist", null, now().plus(Duration.ofDays(1))), 201).get("id").asString());
		assertThat(failure(HttpMethod.POST, url(personal), c.gA1(), null, 403)).isEqualTo("event.translation_not_allowed");
		assertThat(this.translator.received()).isEmpty();
	}

}
