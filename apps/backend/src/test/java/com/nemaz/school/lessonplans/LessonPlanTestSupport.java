package com.nemaz.school.lessonplans;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * A school with lesson planning and the timetable on (SCHOOL_BASIC plus the flags), the academic year 2026-09-01 to 2027-07-31
 * with one term, classes 1A and 1B with maths and english, and the people of the rules. "Today" is Monday 2027-01-04. Nothing
 * here is a real syllabus or a real person.
 */
abstract class LessonPlanTestSupport extends AuthTestSupport {

	protected static final Instant MONDAY_INSTANT = Instant.parse("2027-01-04T07:00:00Z");

	protected static final String MONDAY = "2027-01-04";

	@Autowired
	protected PlatformConfigurationService configuration;

	@Autowired
	protected SettingsService settings;

	/**
	 * {@code lead} is the lead teacher of 1A, {@code other} the lead of 1B, {@code english} the english teacher of 1A,
	 * {@code assistant} an assistant of 1A, {@code head} a teacher of no class (appointed as reviewer by the tests that need a
	 * head of department), {@code reader} holds only {@code school.lesson_plans.read}.
	 */
	protected record World(UUID school, Persona admin, UUID year, UUID term, UUID class1A, UUID class1B, UUID maths, UUID englishSubject,
			Persona lead, Persona other, Persona english, Persona assistant, Persona head, Persona reader, UUID student, Persona studentPersona,
			Persona guardian, Persona outsider, UUID otherSchool, Persona otherAdmin, Persona otherTeacher) {

		String base() {
			return "/api/v1/schools/" + this.school;
		}

		String plans() {
			return base() + "/lesson-plans";
		}

	}

	@BeforeEach
	void today() {
		this.clock.moveTo(MONDAY_INSTANT);
	}

	protected World world(String label) {
		UUID school = school(label);
		UUID year = this.personas.currentYear(school);
		this.jdbc.update("update academic_years set starts_on = date '2026-09-01', ends_on = date '2027-07-31' where id = ?", year);
		UUID term = Ids.newId();
		this.jdbc.update("""
				insert into academic_periods (id, academic_year_id, school_id, name, period_type, sequence, starts_on, ends_on)
				values (?, ?, ?, 'Term 2', 'TERM', 2, date '2027-01-04', date '2027-03-26')""", term, year, school);
		Persona admin = this.personas.schoolAdmin(school, label + "-admin");
		UUID class1A = this.personas.newClass(school, "1A");
		UUID class1B = this.personas.newClass(school, "1B");
		UUID maths = subject(school, "Maths", "M");
		UUID english = subject(school, "English", "E");
		for (UUID c : List.of(class1A, class1B)) {
			for (UUID s : List.of(maths, english)) {
				this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", c, s, school);
			}
		}
		Persona lead = teacher(school, label + "-lead");
		Persona other = teacher(school, label + "-other-lead");
		Persona englishTeacher = teacher(school, label + "-english");
		Persona assistant = teacher(school, label + "-assistant");
		Persona head = teacher(school, label + "-head");
		this.personas.addTeacherToClass(school, class1A, lead.userId(), "LEAD", null);
		this.personas.addTeacherToClass(school, class1B, other.userId(), "LEAD", null);
		this.personas.addTeacherToClass(school, class1A, englishTeacher.userId(), "SUBJECT_TEACHER", english);
		this.personas.addTeacherToClass(school, class1A, assistant.userId(), "ASSISTANT", null);
		Persona reader = this.personas.withPlatformPermissions(Permissions.SCHOOL_READ, Permissions.SCHOOL_LESSON_PLANS_READ);
		UUID student = this.personas.newStudent(school, label + "-kid");
		this.personas.addStudentToClass(school, class1A, student);
		Persona guardian = this.personas.newUser(label + "-guardian");
		this.personas.linkGuardian(student, guardian.userId(), "ACTIVE", false);
		UUID otherSchool = school(label + "-elsewhere");
		return new World(school, admin, year, term, class1A, class1B, maths, english, lead, other, englishTeacher, assistant, head, reader,
				student, this.personas.personaFor(label + "-kid", student), guardian, this.personas.newUser(label + "-outsider"), otherSchool,
				this.personas.schoolAdmin(otherSchool, label + "-other-admin"), teacher(otherSchool, label + "-other-teacher"));
	}

	/** A school entitled to and switched on for lesson planning and the timetable. */
	protected UUID school(String label) {
		UUID school = this.personas.newSchool(label);
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", school);
		feature(school, "lesson_planning", true);
		feature(school, "timetable", true);
		return school;
	}

	protected void feature(UUID school, String key, boolean on) {
		this.configuration.setFeatureOverride(key, SettingScope.school(school), on, null, this.personas.platformAdmin().userId());
	}

	protected Persona teacher(UUID school, String label) {
		return this.personas.personaFor(label, this.personas.newTeacher(school, label));
	}

	protected UUID subject(UUID school, String name, String code) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, ?, ?)", id, school, name, code);
		return id;
	}

	// --- plans ------------------------------------------------------------------------------------

	protected static Map<String, Object> body(Object... keyValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put((String) keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	protected static Map<String, Object> daily(World w, String date, Object... more) {
		Map<String, Object> map = body("planLevel", "DAILY", "classId", w.class1A(), "subjectId", w.maths(), "title", "Fractions", "planDate", date);
		map.putAll(body(more));
		return map;
	}

	/** Content that fills every required section of the sample daily template. */
	protected static Map<String, Object> complete(Object... more) {
		Map<String, Object> map = body("objectives", "Compare fractions", "lesson_content", "Halves and quarters", "activities",
				List.of(body("description", "Warm up", "minutes", 5), body("description", "Group work", "minutes", 20)), "assessment", "Exit question");
		map.putAll(body(more));
		return map;
	}

	protected JsonNode createPlan(World w, Persona as, Map<String, Object> body) throws Exception {
		return call(HttpMethod.POST, w.plans(), as, body, 201);
	}

	/** A daily maths plan of 1A by its lead teacher with every required section filled in. */
	protected UUID draft(World w) throws Exception {
		return planId(createPlan(w, w.lead(), daily(w, MONDAY, "content", complete())));
	}

	protected UUID submitted(World w) throws Exception {
		UUID plan = draft(w);
		call(HttpMethod.POST, w.plans() + "/" + plan + "/submit", w.lead(), null, 200);
		return plan;
	}

	protected static UUID planId(JsonNode detail) {
		return UUID.fromString(detail.get("plan").get("id").asString());
	}

	protected static List<UUID> ids(JsonNode page) {
		List<UUID> out = new ArrayList<>();
		page.get("items").forEach((i) -> out.add(UUID.fromString(i.get("id").asString())));
		return out;
	}

	protected JsonNode plan(World w, Persona as, UUID plan) throws Exception {
		return call(HttpMethod.GET, w.plans() + "/" + plan, as, null, 200);
	}

	protected JsonNode review(World w, Persona as, UUID plan, int revision, String decision, String comment, int status) throws Exception {
		return call(HttpMethod.POST, w.plans() + "/" + plan + "/review", as,
				body("revision", revision, "decision", decision, "comment", comment), status);
	}

	// --- the timetable ------------------------------------------------------------------------------

	/**
	 * A published timetable from Monday 2027-01-04: maths of 1A led by {@code lead} on Monday and Wednesday in period 1 (the
	 * Wednesday one co-taught by {@code english}), maths of 1B led by {@code other} on Monday in period 2. Returns the entry ids
	 * in that order.
	 */
	protected List<UUID> publishedTimetable(World w) throws Exception {
		String base = w.base() + "/timetable";
		JsonNode schedule = call(HttpMethod.POST, base + "/bell-schedules", w.admin(),
				body("name", "Default", "makeDefault", true, "periods",
						List.of(body("periodNo", 1, "kind", "LESSON", "startsAt", "08:00", "endsAt", "08:45"),
								body("periodNo", 2, "kind", "LESSON", "startsAt", "09:00", "endsAt", "09:45"))),
				201);
		UUID p1 = UUID.fromString(schedule.get("periods").get(0).get("id").asString());
		UUID p2 = UUID.fromString(schedule.get("periods").get(1).get("id").asString());
		UUID version = UUID.fromString(call(HttpMethod.POST, base + "/versions", w.admin(),
				body("name", "Term", "academicYearId", w.year(), "bellScheduleId", schedule.get("id").asString()), 201).get("id").asString());
		List<UUID> entries = new ArrayList<>();
		entries.add(entry(w, version, w.class1A(), 1, p1, w.lead().userId()));
		entries.add(entry(w, version, w.class1A(), 3, p1, w.lead().userId(), w.english().userId()));
		entries.add(entry(w, version, w.class1B(), 1, p2, w.other().userId()));
		call(HttpMethod.POST, base + "/versions/" + version + "/publish", w.admin(), body("effectiveFrom", MONDAY), 200);
		return entries;
	}

	private UUID entry(World w, UUID version, UUID classId, int weekday, UUID period, UUID... teachers) throws Exception {
		List<Map<String, Object>> list = new ArrayList<>();
		for (UUID teacher : teachers) {
			list.add(body("teacherId", teacher));
		}
		return UUID.fromString(call(HttpMethod.POST, w.base() + "/timetable/versions/" + version + "/entries", w.admin(),
				body("classId", classId, "subjectId", w.maths(), "weekday", weekday, "periodId", period, "teachers", list), 201).get("id").asString());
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

	protected String failure(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		return call(method, url, as, body, status).get("code").asString();
	}

}
