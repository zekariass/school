package com.nemaz.school.attendance;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The link of per-period rolls to the published timetable (M7d with M37): the slots of a timetabled class and date are the periods
 * of that day's lessons, a new period roll takes the lesson's subject, a cancelled lesson is not offered, "my lessons" lists what
 * the caller teaches, and none of it changes who may take a roll. The school's zone is Africa/Addis_Ababa (UTC+3); the clock is
 * moved to Monday 2027-01-04. The timetable: Monday P1 Maths (the lead teacher), Monday P3 English (the subject teacher),
 * Wednesday P2 Maths (the lead teacher); periods 08:00-08:45, 08:50-09:35, 09:50-10:35, 10:40-11:25.
 */
@IntegrationTest
class AttendanceTimetableApiTest extends QrTestSupport {

	private static final Instant MONDAY = Instant.parse("2027-01-04T07:00:00Z");

	private static final String MONDAY_DATE = "2027-01-04";

	@Autowired
	private PlatformConfigurationService configuration;

	private record Tt(Setup s, UUID maths, UUID english, UUID p1Entry, UUID p3Entry, UUID wedEntry) {

		String base() {
			return this.s.api() + "/timetable";
		}

	}

	private Setup school(String label) {
		Setup s = setup(label);
		setting(s.schoolId(), "attendance.slots", List.of("DAY", "P1", "P2"));
		this.clock.moveTo(MONDAY);
		return s;
	}

	private UUID maths(Setup s) {
		return this.jdbc.queryForObject("select id from subjects where school_id = ? and code = 'M'", UUID.class, s.schoolId());
	}

	private UUID english(Setup s) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, 'English', 'E')", id, s.schoolId());
		return id;
	}

	private void teaches(Setup s, UUID subject) {
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", s.classId(), subject, s.schoolId());
	}

	/** Switches the timetable on for the school and builds the weekly timetable above; published when asked. */
	private Tt timetable(Setup s, boolean publish) throws Exception {
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", s.schoolId());
		this.configuration.setFeatureOverride("timetable", SettingScope.school(s.schoolId()), true, null, this.personas.platformAdmin().userId());
		UUID year = this.personas.currentYear(s.schoolId());
		this.jdbc.update("update academic_years set starts_on = date '2026-09-01', ends_on = date '2027-07-31' where id = ?", year);
		UUID maths = maths(s);
		UUID english = english(s);
		teaches(s, english);
		if (this.jdbc.queryForObject("select count(*) from class_subjects where class_id = ? and subject_id = ?", Integer.class, s.classId(),
				maths) == 0) {
			teaches(s, maths);
		}
		Tt t = new Tt(s, maths, english, null, null, null);
		List<Map<String, Object>> periods = List.of(period(1, "08:00", "08:45"), period(2, "08:50", "09:35"), period(3, "09:50", "10:35"),
				period(4, "10:40", "11:25"));
		JsonNode schedule = call(HttpMethod.POST, t.base() + "/bell-schedules", s.admin(),
				map("name", "Default", "makeDefault", true, "periods", periods), 201);
		List<UUID> ids = new ArrayList<>();
		schedule.get("periods").forEach((p) -> ids.add(UUID.fromString(p.get("id").asString())));
		UUID version = uuid(call(HttpMethod.POST, t.base() + "/versions", s.admin(),
				map("name", "Term", "academicYearId", year, "bellScheduleId", uuid(schedule, "id")), 201), "id");
		UUID p1 = entry(t, version, 1, ids.get(0), maths, s.leadId());
		UUID p3 = entry(t, version, 1, ids.get(2), english, s.subjectId());
		UUID wed = entry(t, version, 3, ids.get(1), maths, s.leadId());
		if (publish) {
			call(HttpMethod.POST, t.base() + "/versions/" + version + "/publish", s.admin(), map("effectiveFrom", MONDAY_DATE), 200);
		}
		return new Tt(s, maths, english, p1, p3, wed);
	}

	private static Map<String, Object> period(int no, String from, String to) {
		return map("periodNo", no, "kind", "LESSON", "startsAt", from, "endsAt", to);
	}

	private UUID entry(Tt t, UUID version, int weekday, UUID period, UUID subject, UUID teacher) throws Exception {
		return uuid(call(HttpMethod.POST, t.base() + "/versions/" + version + "/entries", t.s().admin(),
				map("classId", t.s().classId(), "subjectId", subject, "weekday", weekday, "periodId", period, "teachers",
						List.of(map("teacherId", teacher))),
				201), "id");
	}

	private void override(Tt t, Map<String, Object> body) throws Exception {
		call(HttpMethod.POST, t.base() + "/overrides", t.s().admin(), body, 201);
	}

	private JsonNode view(Setup s, Persona as, String date, String slot) throws Exception {
		return get(s.rollUrl() + "?date=" + date + ((slot == null) ? "" : "&slot=" + slot), as);
	}

	private static List<String> slots(JsonNode view) {
		List<String> out = new ArrayList<>();
		view.get("slots").forEach((n) -> out.add(n.asString()));
		return out;
	}

	private static Map<String, Object> roll(String date, String slot, UUID subject, Map<String, Object>... marks) {
		Map<String, Object> body = rollBody(java.time.LocalDate.parse(date), false, marks);
		body.put("slot", slot);
		if (subject != null) {
			body.put("subjectId", subject);
		}
		return body;
	}

	private JsonNode lessonsOf(Setup s, Persona as, String query) throws Exception {
		return get(s.api() + "/attendance/my-lessons" + query, as);
	}

	private static List<String> slotsOfLessons(JsonNode mine) {
		List<String> out = new ArrayList<>();
		mine.get("lessons").forEach((l) -> out.add(l.get("slot").asString()));
		return out;
	}

	// --- the slots ----------------------------------------------------------------------------

	@Test
	void withoutAPublishedTimetableTheSlotsAreTheSchoolsAsBefore() throws Exception {
		Setup s = school("At school no timetable");
		JsonNode before = view(s, s.lead(), MONDAY_DATE, null);
		assertThat(slots(before)).containsExactly("DAY", "P1", "P2");
		assertThat(before.get("periods")).isEmpty();
		// the timetable is on and a draft exists, but nothing is published
		timetable(s, false);
		JsonNode draft = view(s, s.lead(), MONDAY_DATE, null);
		assertThat(slots(draft)).containsExactly("DAY", "P1", "P2");
		assertThat(draft.get("periods")).isEmpty();
		assertThat(absent(view(s, s.lead(), MONDAY_DATE, "P1"), "subjectId")).isTrue();
		assertThat(get(s.api() + "/attendance/my-lessons", s.lead()).get("lessons")).isEmpty();
	}

	@Test
	void theSlotsOfATimetabledClassAreTheLessonsOfThatDay() throws Exception {
		Setup s = school("At school slots");
		Tt t = timetable(s, true);
		JsonNode monday = view(s, s.lead(), MONDAY_DATE, null);
		assertThat(slots(monday)).containsExactly("DAY", "P1", "P3");
		assertThat(monday.get("slot").asString()).isEqualTo("DAY");
		JsonNode p1 = monday.get("periods").get(0);
		assertThat(p1.get("slot").asString()).isEqualTo("P1");
		assertThat(p1.get("periodNo").asInt()).isEqualTo(1);
		assertThat(uuid(p1, "subjectId")).isEqualTo(t.maths());
		assertThat(p1.get("subjectName").asString()).isEqualTo("Maths");
		assertThat(Instant.parse(p1.get("startsAt").asString())).isEqualTo(Instant.parse("2027-01-04T05:00:00Z"));
		assertThat(Instant.parse(p1.get("endsAt").asString())).isEqualTo(Instant.parse("2027-01-04T05:45:00Z"));
		assertThat(p1.get("state").asString()).isEqualTo("SCHEDULED");
		assertThat(p1.get("mine").asBoolean()).isTrue();
		assertThat(p1.get("taken").asBoolean()).isFalse();
		JsonNode p3 = monday.get("periods").get(1);
		assertThat(p3.get("subjectName").asString()).isEqualTo("English");
		assertThat(Instant.parse(p3.get("startsAt").asString())).isEqualTo(Instant.parse("2027-01-04T06:50:00Z"));
		assertThat(p3.get("mine").asBoolean()).isFalse();
		// the school enabled P2, but the class has no lesson in it on Monday: not offered, not writable
		call(HttpMethod.GET, s.rollUrl() + "?date=" + MONDAY_DATE + "&slot=P2", s.lead(), null, 400);
		assertThat(errorCode(take(s, s.lead(), roll(MONDAY_DATE, "P2", null, mark(s.s1(), "PRESENT")), 400)))
			.isEqualTo("attendance.slot_not_enabled");
		assertThat(countRecords(s.classId())).isZero();
		// another weekday has other lessons; a day without lessons offers the whole-day slot only
		assertThat(slots(view(s, s.lead(), "2027-01-06", null))).containsExactly("DAY", "P2");
		JsonNode tuesday = view(s, s.lead(), "2027-01-05", null);
		assertThat(slots(tuesday)).containsExactly("DAY");
		assertThat(tuesday.get("periods")).isEmpty();
		assertThat(slots(view(s, s.lead(), "2027-01-09", null))).containsExactly("DAY");
		// a date before the version took effect is as before the timetable
		assertThat(slots(view(s, s.lead(), "2027-01-03", null))).containsExactly("DAY", "P1", "P2");
		assertThat(t.p1Entry()).isNotNull();
	}

	@Test
	void aNewPeriodRollTakesTheLessonsSubjectAndStaysWithIt() throws Exception {
		Setup s = school("At school subject");
		Tt t = timetable(s, true);
		JsonNode before = view(s, s.lead(), MONDAY_DATE, "P3");
		assertThat(uuid(before, "subjectId")).isEqualTo(t.english());
		assertThat(before.get("subjectName").asString()).isEqualTo("English");
		assertThat(absent(before, "sessionId")).isTrue();
		// a client that names another subject for a new roll of that period is refused, nothing written
		assertThat(errorCode(take(s, s.lead(), roll(MONDAY_DATE, "P3", t.maths(), mark(s.s1(), "PRESENT")), 409)))
			.isEqualTo("attendance.subject_mismatch");
		assertThat(countRecords(s.classId())).isZero();
		// no subject named: the roll is created for the lesson's
		take(s, s.lead(), roll(MONDAY_DATE, "P3", null, mark(s.s1(), "PRESENT")), 200);
		assertThat(this.jdbc.queryForObject("select subject_id from attendance_sessions where class_id = ? and slot = 'P3'", UUID.class,
				s.classId())).isEqualTo(t.english());
		JsonNode after = view(s, s.lead(), MONDAY_DATE, "P3");
		assertThat(after.get("subjectName").asString()).isEqualTo("English");
		assertThat(view(s, s.lead(), MONDAY_DATE, null).get("periods").get(1).get("taken").asBoolean()).isTrue();
		// naming the lesson's own subject is fine, any other is still a mismatch (the roll is fixed once created)
		take(s, s.lead(), roll(MONDAY_DATE, "P3", t.english(), mark(s.s2(), "ABSENT")), 200);
		assertThat(errorCode(take(s, s.lead(), roll(MONDAY_DATE, "P3", t.maths(), mark(s.s3(), "ABSENT")), 409)))
			.isEqualTo("attendance.subject_mismatch");
		assertThat(countRecords(s.classId())).isEqualTo(2);
		// the period of the other lesson is its own roll, with its own subject
		take(s, s.lead(), roll(MONDAY_DATE, "P1", t.maths(), mark(s.s1(), "LATE")), 200);
		assertThat(this.jdbc.queryForObject("select subject_id from attendance_sessions where class_id = ? and slot = 'P1'", UUID.class,
				s.classId())).isEqualTo(t.maths());
	}

	@Test
	void aRollTakenBeforeThePublicationStaysReadableAndCorrectable() throws Exception {
		Setup s = school("At school before");
		teaches(s, maths(s));
		take(s, s.lead(), roll(MONDAY_DATE, "P2", maths(s), mark(s.s1(), "PRESENT")), 200);
		Tt t = timetable(s, true);
		// Monday's lessons are P1 and P3, but the roll of P2 exists: it stays on offer, with its own subject
		JsonNode monday = view(s, s.lead(), MONDAY_DATE, null);
		assertThat(slots(monday)).containsExactly("DAY", "P1", "P2", "P3");
		JsonNode p2 = view(s, s.lead(), MONDAY_DATE, "P2");
		assertThat(uuid(p2, "subjectId")).isEqualTo(t.maths());
		assertThat(student(p2, s.s1()).get("record").get("status").asString()).isEqualTo("PRESENT");
		take(s, s.lead(), roll(MONDAY_DATE, "P2", maths(s), mark(s.s2(), "ABSENT")), 200);
		assertThat(countRecords(s.classId())).isEqualTo(2);
		// a roll without a subject (taken freely) is never given the lesson's later
		take(s, s.lead(), roll(MONDAY_DATE, "P1", null, mark(s.s1(), "PRESENT")), 200);
		assertThat(this.jdbc.queryForObject("select subject_id from attendance_sessions where class_id = ? and slot = 'P1'", UUID.class,
				s.classId())).isEqualTo(t.maths());
	}

	@Test
	void aCancelledLessonIsNotOfferedAndASubstituteIsListedInsteadOfTheUsualTeacher() throws Exception {
		Setup s = school("At school overrides");
		Tt t = timetable(s, true);
		override(t, map("entryId", t.p3Entry(), "onDate", MONDAY_DATE, "type", "CANCELLED", "reasonCode", "EVENT"));
		override(t, map("entryId", t.p1Entry(), "onDate", MONDAY_DATE, "type", "SUBSTITUTE", "substituteTeacherId", s.otherTeacher().userId(),
				"reasonCode", "ABSENCE"));
		JsonNode monday = view(s, s.lead(), MONDAY_DATE, null);
		assertThat(slots(monday)).containsExactly("DAY", "P1");
		assertThat(monday.get("periods")).hasSize(1);
		assertThat(monday.get("periods").get(0).get("state").asString()).isEqualTo("SUBSTITUTED");
		assertThat(monday.get("periods").get(0).get("mine").asBoolean()).isFalse();
		assertThat(errorCode(take(s, s.lead(), roll(MONDAY_DATE, "P3", null, mark(s.s1(), "PRESENT")), 400)))
			.isEqualTo("attendance.slot_not_enabled");
		// my lessons: the cancelled lesson is nobody's, the substituted one is the substitute's and no longer the lead's
		assertThat(lessonsOf(s, s.lead(), "").get("lessons")).isEmpty();
		assertThat(lessonsOf(s, s.subject(), "").get("lessons")).isEmpty();
		JsonNode cover = lessonsOf(s, s.otherTeacher(), "").get("lessons");
		assertThat(cover).hasSize(1);
		assertThat(cover.get(0).get("slot").asString()).isEqualTo("P1");
		assertThat(cover.get(0).get("state").asString()).isEqualTo("SUBSTITUTED");
		assertThat(cover.get(0).get("className").asString()).isEqualTo("1A");
		// covering a lesson gives no right to take the class's roll (nor to see it): the class's rules decide, as before
		assertThat(cover.get(0).get("canTake").asBoolean()).isFalse();
		call(HttpMethod.GET, s.rollUrl() + "?date=" + MONDAY_DATE + "&slot=P1", s.otherTeacher(), null, 404);
		take(s, s.otherTeacher(), roll(MONDAY_DATE, "P1", null, mark(s.s1(), "PRESENT")), 404);
		assertThat(countRecords(s.classId())).isZero();
	}

	// --- my lessons ----------------------------------------------------------------------------

	@Test
	void myLessonsListsWhatTheCallerTeachesWithTheStateOfTheRoll() throws Exception {
		Setup s = school("At school my lessons");
		Tt t = timetable(s, true);
		JsonNode lead = lessonsOf(s, s.lead(), "");
		assertThat(lead.get("date").asString()).isEqualTo(MONDAY_DATE);
		assertThat(lead.get("timeZone").asString()).isEqualTo("Africa/Addis_Ababa");
		assertThat(slotsOfLessons(lead)).containsExactly("P1");
		JsonNode first = lead.get("lessons").get(0);
		assertThat(uuid(first, "classId")).isEqualTo(s.classId());
		assertThat(first.get("className").asString()).isEqualTo("1A");
		assertThat(uuid(first, "subjectId")).isEqualTo(t.maths());
		assertThat(first.get("subjectName").asString()).isEqualTo("Maths");
		assertThat(Instant.parse(first.get("startsAt").asString())).isEqualTo(Instant.parse("2027-01-04T05:00:00Z"));
		assertThat(first.get("canTake").asBoolean()).isTrue();
		assertThat(first.get("taken").asBoolean()).isFalse();
		assertThat(first.get("marked").asInt()).isZero();
		assertThat(slotsOfLessons(lessonsOf(s, s.subject(), ""))).containsExactly("P3");
		assertThat(slotsOfLessons(lessonsOf(s, s.lead(), "?date=2027-01-01"))).isEmpty();
		assertThat(lessonsOf(s, s.otherTeacher(), "").get("lessons")).isEmpty();
		assertThat(lessonsOf(s, s.admin(), "").get("lessons")).isEmpty();
		// taking the roll shows on the list
		take(s, s.lead(), roll(MONDAY_DATE, "P1", null, mark(s.s1(), "PRESENT"), mark(s.s2(), "ABSENT")), 200);
		JsonNode taken = lessonsOf(s, s.lead(), "?date=" + MONDAY_DATE).get("lessons").get(0);
		assertThat(taken.get("taken").asBoolean()).isTrue();
		assertThat(taken.get("marked").asInt()).isEqualTo(2);
		// a date in the future (beyond the tolerance) or long ago is refused like a roll's
		assertThat(errorCode(call(HttpMethod.GET, s.api() + "/attendance/my-lessons?date=2027-01-06", s.lead(), null, 409)))
			.isEqualTo("attendance.date_in_future");
		assertThat(errorCode(call(HttpMethod.GET, s.api() + "/attendance/my-lessons?date=2025-01-01", s.lead(), null, 400)))
			.isEqualTo("attendance.date_too_old");
		// somebody who cannot see the school learns nothing
		call(HttpMethod.GET, s.api() + "/attendance/my-lessons", this.personas.newUser("outsider-" + Ids.newId()), null, 404);
	}

	@Test
	void theTimetableOffSendsNoLessonsAndLeavesTheSlotsAlone() throws Exception {
		Setup s = school("At school off");
		timetable(s, true);
		this.configuration.setFeatureOverride("timetable", SettingScope.school(s.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(slots(view(s, s.lead(), MONDAY_DATE, null))).containsExactly("DAY", "P1", "P2");
		assertThat(lessonsOf(s, s.lead(), "").get("lessons")).isEmpty();
	}

	// --- access --------------------------------------------------------------------------------

	@Test
	void whoMayTakeAPeriodRollIsStillTheClassesRuleNotTheLessons() throws Exception {
		Setup s = school("At school access");
		timetable(s, true);
		// P1 is the lead teacher's lesson; the class's subject teacher may take it as before, an outsider teacher may not see the class
		take(s, s.subject(), roll(MONDAY_DATE, "P1", null, mark(s.s1(), "PRESENT")), 200);
		take(s, s.otherTeacher(), roll(MONDAY_DATE, "P1", null, mark(s.s2(), "PRESENT")), 404);
		take(s, s.student1(), roll(MONDAY_DATE, "P1", null, mark(s.s2(), "PRESENT")), 403);
		take(s, s.guardian1(), roll(MONDAY_DATE, "P1", null, mark(s.s2(), "PRESENT")), 403);
		call(HttpMethod.GET, s.rollUrl() + "?date=" + MONDAY_DATE + "&slot=P1", s.guardian1(), null, 403);
		assertThat(countRecords(s.classId())).isEqualTo(1);
		// a student sees no lessons to take
		assertThat(lessonsOf(s, s.student1(), "").get("lessons")).isEmpty();
	}

	// --- the sync queue, the QR code and school-local dates --------------------------------------

	@Test
	void anOfflineOperationUsesTheTimetablesSlotsAndSubject() throws Exception {
		Setup s = school("At school sync");
		Tt t = timetable(s, true);
		UUID device = Ids.newId();
		Map<String, Object> good = syncOp(device, s, "P3", mark(s.s1(), "PRESENT"));
		Map<String, Object> noLesson = syncOp(device, s, "P2", mark(s.s1(), "PRESENT"));
		JsonNode results = call(HttpMethod.POST, "/api/v1/sync", s.subject(), map("operations", List.of(good, noLesson)), 200).get("results");
		assertThat(results.get(0).get("status").asString()).isEqualTo("APPLIED");
		assertThat(results.get(1).get("status").asString()).isEqualTo("REJECTED");
		assertThat(this.jdbc.queryForObject("select subject_id from attendance_sessions where class_id = ? and slot = 'P3'", UUID.class,
				s.classId())).isEqualTo(t.english());
		assertThat(this.jdbc.queryForObject("select count(*) from attendance_sessions where class_id = ? and slot = 'P2'", Integer.class,
				s.classId())).isZero();
	}

	@SafeVarargs
	private Map<String, Object> syncOp(UUID device, Setup s, String slot, Map<String, Object>... marks) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schoolId", s.schoolId());
		payload.put("classId", s.classId());
		payload.put("date", MONDAY_DATE);
		payload.put("slot", slot);
		payload.put("records", new ArrayList<>(List.of(marks)));
		Map<String, Object> op = new LinkedHashMap<>();
		op.put("deviceId", device);
		op.put("clientOperationId", Ids.newId());
		op.put("operationType", "ATTENDANCE_MARK");
		op.put("entityType", "ATTENDANCE_SESSION");
		op.put("payload", payload);
		op.put("clientCreatedAt", Instant.now().toString());
		return op;
	}

	@Test
	void aClassCodeOpenedForAPeriodTakesTheLessonsSubject() throws Exception {
		Setup s = school("At school qr");
		Tt t = timetable(s, true);
		methods(s, ALL_METHODS.toArray(String[]::new));
		moveClockTo("2027-01-04T09:00:05Z");
		assertThat(errorCode(openCode(s, s.lead(), map("slot", "P2"), 400))).isEqualTo("attendance.slot_not_enabled");
		JsonNode session = openCode(s, s.lead(), map("slot", "P3"), 201);
		UUID id = uuid(session, "id");
		assertThat(this.jdbc.queryForObject("select subject_id from attendance_qr_sessions where id = ?", UUID.class, id)).isEqualTo(t.english());
		checkIn(s, id, s.student1(), currentCode(id), 200);
		JsonNode roll = view(s, s.lead(), MONDAY_DATE, "P3");
		assertThat(uuid(roll, "subjectId")).isEqualTo(t.english());
		assertThat(student(roll, s.s1()).get("record").get("source").asString()).isEqualTo("QR_ROTATING");
	}

	@Test
	void datesAreTheSchoolsNotTheServers() throws Exception {
		Setup s = school("At school zone");
		timetable(s, true);
		// 01:30 on Monday in Addis Ababa is still Sunday in UTC
		moveClockTo("2027-01-03T22:30:00Z");
		JsonNode mine = lessonsOf(s, s.lead(), "");
		assertThat(mine.get("date").asString()).isEqualTo(MONDAY_DATE);
		assertThat(slotsOfLessons(mine)).containsExactly("P1");
		take(s, s.lead(), roll(MONDAY_DATE, "P1", null, mark(s.s1(), "PRESENT")), 200);
		JsonNode view = get(s.rollUrl() + "?slot=P1", s.lead());
		assertThat(view.get("date").asString()).isEqualTo(MONDAY_DATE);
		assertThat(slots(view)).containsExactly("DAY", "P1", "P3");
	}

}
