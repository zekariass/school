package com.nemaz.school.timetable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * A school with the timetable switched on (SCHOOL_BASIC plus the flag), an academic year from 2026-09-01 to 2027-07-31, two
 * classes with three subjects and their teachers, a bell schedule with four lesson periods and a break, two rooms, students and
 * every kind of guardian link. The school's zone is Africa/Addis_Ababa (UTC+3, no daylight saving); tests move the clock to a
 * Monday, 2027-01-04, so "today" is a known date. Notifications of the timetable are sent by event listeners: tests wait for them.
 */
abstract class TimetableTestSupport extends AuthTestSupport {

	/** Monday 2027-01-04, 10:00 in the school's zone. */
	protected static final Instant MONDAY = Instant.parse("2027-01-04T07:00:00Z");

	@Autowired
	protected PlatformConfigurationService configuration;

	@Autowired
	protected SettingsService settings;

	protected record Tt(UUID schoolId, Persona admin, UUID year, UUID class1A, UUID class1B, UUID maths, UUID english, UUID science,
			UUID t1, Persona teacher1, UUID t2, Persona teacher2, UUID t3, Persona teacher3, UUID schedule, List<UUID> periods,
			UUID breakPeriod, UUID room1, UUID room2, UUID a1, Persona studentA1, UUID b1, Persona studentB1, Persona gA1, Persona gB1,
			Persona gRestricted, Persona gRevoked, Persona gPending, Persona outsider, Persona otherAdmin, UUID otherSchool) {

		String base() {
			return "/api/v1/schools/" + this.schoolId + "/timetable";
		}

		UUID p(int number) {
			return this.periods.get(number - 1);
		}

	}

	protected Tt tt(String label) throws Exception {
		UUID school = this.personas.newSchool(label);
		subscribe(school);
		this.configuration.setFeatureOverride("timetable", SettingScope.school(school), true, null, this.personas.platformAdmin().userId());
		UUID year = this.personas.currentYear(school);
		this.jdbc.update("update academic_years set starts_on = date '2026-09-01', ends_on = date '2027-07-31' where id = ?", year);
		Persona admin = this.personas.schoolAdmin(school, label + "-admin");
		UUID class1A = this.personas.newClass(school, "1A");
		UUID class1B = this.personas.newClass(school, "1B");
		UUID maths = subject(school, "Maths", "M");
		UUID english = subject(school, "English", "E");
		UUID science = subject(school, "Science", "S");
		for (UUID c : List.of(class1A, class1B)) {
			for (UUID s : List.of(maths, english, science)) {
				this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", c, s, school);
			}
		}
		UUID t1 = this.personas.newTeacher(school, label + "-t1");
		UUID t2 = this.personas.newTeacher(school, label + "-t2");
		UUID t3 = this.personas.newTeacher(school, label + "-t3");
		this.personas.addTeacherToClass(school, class1A, t1, "LEAD", null);
		this.personas.addTeacherToClass(school, class1B, t2, "LEAD", null);
		UUID a1 = this.personas.newStudent(school, "Abel");
		this.personas.addStudentToClass(school, class1A, a1);
		UUID b1 = this.personas.newStudent(school, "Dawit");
		this.personas.addStudentToClass(school, class1B, b1);
		Persona gA1 = guardian(label + "-gA1", a1, "ACTIVE", false);
		Persona gB1 = guardian(label + "-gB1", b1, "ACTIVE", false);
		Persona gRestricted = guardian(label + "-gRestricted", a1, "ACTIVE", true);
		Persona gRevoked = guardian(label + "-gRevoked", a1, "REVOKED", false);
		Persona gPending = guardian(label + "-gPending", a1, "PENDING", false);
		UUID otherSchool = this.personas.newSchool(label + "-other");
		Persona otherAdmin = this.personas.schoolAdmin(otherSchool, label + "-other-admin");
		Tt partial = new Tt(school, admin, year, class1A, class1B, maths, english, science, t1,
				this.personas.personaFor(label + "-t1", t1), t2, this.personas.personaFor(label + "-t2", t2), t3,
				this.personas.personaFor(label + "-t3", t3), null, List.of(), null, null, null, a1,
				this.personas.personaFor(label + "-abel", a1), b1, this.personas.personaFor(label + "-dawit", b1), gA1, gB1, gRestricted,
				gRevoked, gPending, this.personas.newUser(label + "-outsider"), otherAdmin, otherSchool);
		JsonNode schedule = call(HttpMethod.POST, partial.base() + "/bell-schedules", admin, with(Map.of("name", "Default", "makeDefault", true), "periods",
				List.of(period(1, "LESSON", "08:00", "08:45"), period(2, "LESSON", "08:50", "09:35"), period(3, "LESSON", "09:50", "10:35"),
						period(4, "LESSON", "10:40", "11:25"), period(5, "BREAK", "11:25", "11:45"))), 201);
		List<UUID> lessons = new ArrayList<>();
		UUID breakPeriod = null;
		for (JsonNode p : schedule.get("periods")) {
			if ("LESSON".equals(p.get("kind").asString())) {
				lessons.add(UUID.fromString(p.get("id").asString()));
			}
			else {
				breakPeriod = UUID.fromString(p.get("id").asString());
			}
		}
		UUID room1 = UUID.fromString(call(HttpMethod.POST, partial.base() + "/rooms", admin, Map.of("name", "Room 1"), 201).get("id").asString());
		UUID room2 = UUID.fromString(call(HttpMethod.POST, partial.base() + "/rooms", admin, Map.of("name", "Room 2"), 201).get("id").asString());
		return new Tt(school, admin, year, class1A, class1B, maths, english, science, t1, partial.teacher1(), t2, partial.teacher2(), t3,
				partial.teacher3(), UUID.fromString(schedule.get("id").asString()), lessons, breakPeriod, room1, room2, a1,
				partial.studentA1(), b1, partial.studentB1(), gA1, gB1, gRestricted, gRevoked, gPending, partial.outsider(), otherAdmin,
				otherSchool);
	}

	protected void subscribe(UUID school) {
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", school);
	}

	private UUID subject(UUID school, String name, String code) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, ?, ?)", id, school, name, code);
		return id;
	}

	private Persona guardian(String label, UUID student, String status, boolean restricted) {
		Persona persona = this.personas.newUser(label);
		this.personas.linkGuardian(student, persona.userId(), status, restricted);
		return persona;
	}

	protected static Map<String, Object> period(int no, String kind, String from, String to) {
		return Map.of("periodNo", no, "kind", kind, "startsAt", from, "endsAt", to);
	}

	@SafeVarargs
	protected static Map<String, Object> with(Map<String, Object> body, Object... keyValues) {
		Map<String, Object> copy = new LinkedHashMap<>(body);
		for (int i = 0; i < keyValues.length; i += 2) {
			copy.put((String) keyValues[i], keyValues[i + 1]);
		}
		return copy;
	}

	// --- building a timetable ---------------------------------------------------------------------

	protected UUID draft(Tt t, String name) throws Exception {
		return id(call(HttpMethod.POST, t.base() + "/versions", t.admin(),
				Map.of("name", name, "academicYearId", t.year(), "bellScheduleId", t.schedule()), 201));
	}

	protected static Map<String, Object> lessonBody(UUID classId, UUID subjectId, int weekday, UUID periodId, UUID roomId, UUID... teachers) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("classId", classId);
		body.put("subjectId", subjectId);
		body.put("weekday", weekday);
		body.put("periodId", periodId);
		if (roomId != null) {
			body.put("roomId", roomId);
		}
		List<Map<String, Object>> list = new ArrayList<>();
		for (UUID teacher : teachers) {
			list.add(Map.of("teacherId", teacher));
		}
		body.put("teachers", list);
		return body;
	}

	/** Places a lesson as the school administrator; returns its id. */
	protected UUID lesson(Tt t, UUID version, UUID classId, UUID subjectId, int weekday, UUID periodId, UUID roomId, UUID... teachers)
			throws Exception {
		return id(call(HttpMethod.POST, t.base() + "/versions/" + version + "/entries", t.admin(),
				lessonBody(classId, subjectId, weekday, periodId, roomId, teachers), 201));
	}

	protected JsonNode publish(Tt t, UUID version, String effectiveFrom) throws Exception {
		return call(HttpMethod.POST, t.base() + "/versions/" + version + "/publish", t.admin(), Map.of("effectiveFrom", effectiveFrom), 200);
	}

	/** A published version with one lesson (1A, Maths, Monday P1, room 1, teacher 1), effective from the given date. */
	protected UUID published(Tt t, String effectiveFrom) throws Exception {
		UUID version = draft(t, "Term");
		lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		publish(t, version, effectiveFrom);
		return version;
	}

	protected static UUID id(JsonNode node) {
		return UUID.fromString(node.get("id").asString());
	}

	protected void setting(UUID schoolId, String key, Object value) {
		this.settings.set(key, SettingScope.school(schoolId), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	// --- calls ------------------------------------------------------------------------------------

	protected ResultActions perform(HttpMethod method, String url, Persona as, Object body) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url);
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		if (as != null) {
			builder = builder.with(as.bearer());
		}
		return this.mvc.perform(builder);
	}

	protected JsonNode call(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isEqualTo(status);
		String content = response.getContentAsString();
		return content.isBlank() ? null : this.json.readTree(content);
	}

	protected JsonNode get(String url, Persona as) throws Exception {
		return call(HttpMethod.GET, url, as, null, 200);
	}

	protected int statusOf(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

	/** The error code of a failing call. */
	protected String failure(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		return call(method, url, as, body, status).get("code").asString();
	}

	protected void clockAt(Instant instant) {
		this.clock.moveTo(instant);
	}

	// --- reading lessons ---------------------------------------------------------------------------

	protected List<JsonNode> lessons(JsonNode list) {
		List<JsonNode> out = new ArrayList<>();
		list.get("lessons").forEach(out::add);
		return out;
	}

	/** "date subject" of every lesson, in order. */
	protected List<String> summary(JsonNode list) {
		return lessons(list).stream().map((l) -> l.get("date").asString() + " " + l.get("subjectName").asString() + " " + l.get("status").asString()).toList();
	}

	protected List<JsonNode> inbox(UUID userId, String type) {
		List<JsonNode> out = new ArrayList<>();
		for (Map<String, Object> row : this.jdbc.queryForList("select title, body, data::text as data from notifications where user_id = ? and type_code = ? order by created_at",
				userId, type)) {
			out.add(this.json.valueToTree(row));
		}
		return out;
	}

	protected void awaitInbox(UUID userId, String type, int count) {
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(inbox(userId, type)).hasSize(count));
	}

	/**
	 * Waits until the listeners of the timetable events that name {@code id} (a version or an override) have completed, and until the
	 * fan-out of the school's timetable notifications is through, so that "nobody else was told" can be asserted.
	 */
	protected void settle(UUID schoolId, UUID id) {
		await("timetable events of " + id).atMost(java.time.Duration.ofSeconds(30))
			.pollInterval(java.time.Duration.ofMillis(50))
			.until(() -> this.jdbc.queryForObject("""
					select count(*) from event_publication where completion_date is null and event_type like '%.timetable.%'
					  and position(?::text in serialized_event::text) > 0""", Integer.class, id.toString()) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, schoolId, "TIMETABLE%");
	}

}
