package com.nemaz.school.timetable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who reads the published timetable: through class membership, as the teacher of a lesson, as a guardian of one child; never a
 * stranger, never another school, never a teacher's other classes; and the same people in the union calendar.
 */
@IntegrationTest
class TimetableAccessTest extends TimetableTestSupport {

	/** L1: 1A Maths Monday P1 (t1); L2: 1B English Monday P1 (t2); L3: 1A English Monday P2 (t3, who is not a teacher of the class). */
	private record World(Tt t, UUID version, UUID l1, UUID l2, UUID l3) {
	}

	private World world(String label) throws Exception {
		Tt t = tt(label);
		clockAt(MONDAY);
		UUID version = draft(t, "Term 1");
		UUID l1 = lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		UUID l2 = lesson(t, version, t.class1B(), t.english(), 1, t.p(1), t.room2(), t.t2());
		UUID l3 = lesson(t, version, t.class1A(), t.english(), 1, t.p(2), t.room1(), t.t3());
		publish(t, version, "2027-01-04");
		return new World(t, version, l1, l2, l3);
	}

	private String school(Tt t) {
		return "/api/v1/schools/" + t.schoolId();
	}

	private String classWeek(Tt t, UUID classId) {
		return school(t) + "/classes/" + classId + "/timetable?date=2027-01-11";
	}

	private List<String> subjects(JsonNode list) {
		return lessons(list).stream().map((l) -> l.get("subjectName").asString() + "/" + l.get("className").asString()).toList();
	}

	@Test
	void aClassTimetableIsReadByItsPeopleAndTheGuardiansOfItsStudentsOnly() throws Exception {
		Tt t = world("access-class").t();
		for (Persona reader : List.of(t.admin(), t.teacher1(), t.studentA1(), t.gA1())) {
			JsonNode week = get(classWeek(t, t.class1A()), reader);
			assertThat(subjects(week)).as(reader.name()).containsExactly("Maths/1A", "English/1A");
			assertThat(week.get("className").asString()).isEqualTo("1A");
			assertThat(week.get("from").asString()).isEqualTo("2027-01-11");
			assertThat(week.get("to").asString()).isEqualTo("2027-01-17");
		}
		// everybody else gets the answer of an unknown class: another class's teacher, student and guardian, a teacher of a lesson
		// who is not a teacher of the class, links that do not count, strangers, another school's administrator
		for (Persona denied : List.of(t.teacher2(), t.teacher3(), t.studentB1(), t.gB1(), t.gRestricted(), t.gRevoked(), t.gPending(), t.outsider(), t.otherAdmin())) {
			assertThat(failure(HttpMethod.GET, classWeek(t, t.class1A()), denied, null, 404)).as(denied.name()).isEqualTo("class.not_found");
		}
		assertThat(statusOf(HttpMethod.GET, classWeek(t, t.class1A()), null, null)).isEqualTo(401);
		// the class is not found under another school's address
		assertThat(failure(HttpMethod.GET, "/api/v1/schools/" + t.otherSchool() + "/classes/" + t.class1A() + "/timetable", t.otherAdmin(), null, 404))
			.isEqualTo("class.not_found");
		// a student who left the class, and a guardian whose link was revoked a moment ago, are out at once
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now(), left_reason = 'TRANSFERRED_CLASS' where student_id = ?", t.a1());
		assertThat(statusOf(HttpMethod.GET, classWeek(t, t.class1A()), t.studentA1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, classWeek(t, t.class1A()), t.gA1(), null)).isEqualTo(404);
	}

	@Test
	void aGuardianNeverSeesATeachersOtherClassesOrAnotherChildsClass() throws Exception {
		Tt t = world("access-guardian").t();
		assertThat(statusOf(HttpMethod.GET, classWeek(t, t.class1B()), t.gA1(), null)).isEqualTo(404);
		JsonNode week = get(classWeek(t, t.class1A()), t.gA1());
		assertThat(lessons(week)).allSatisfy((lesson) -> assertThat(lesson.get("classId").asString()).isEqualTo(t.class1A().toString()));
		// the other class, its teacher and its room appear nowhere in the answer
		String text = week.toString();
		assertThat(text).doesNotContain(t.class1B().toString(), t.t2().toString(), t.room2().toString(), "1B");
		// the guardian's own view needs the child; "my" without one is for members
		String my = school(t) + "/timetable/my?from=2027-01-11&to=2027-01-17";
		assertThat(statusOf(HttpMethod.GET, my, t.gA1(), null)).isEqualTo(404);
		assertThat(subjects(get(my + "&studentId=" + t.a1(), t.gA1()))).containsExactly("Maths/1A", "English/1A");
		assertThat(subjects(get(my + "&studentId=" + t.b1(), t.gB1()))).containsExactly("English/1B");
		// a child that is not theirs, a restricted, pending or revoked link, a student asking as guardian, a stranger
		for (Persona denied : List.of(t.gB1(), t.gRestricted(), t.gRevoked(), t.gPending(), t.outsider(), t.studentA1(), t.teacher1())) {
			assertThat(failure(HttpMethod.GET, my + "&studentId=" + t.a1(), denied, null, 404)).as(denied.name()).isEqualTo("timetable.student_not_found");
		}
		assertThat(failure(HttpMethod.GET, my + "&studentId=" + t.b1(), t.gA1(), null, 404)).isEqualTo("timetable.student_not_found");
		// a guardian without the academics permission reads nothing of the child
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ?", t.gA1().userId());
		assertThat(failure(HttpMethod.GET, my + "&studentId=" + t.a1(), t.gA1(), null, 404)).isEqualTo("timetable.student_not_found");
		assertThat(statusOf(HttpMethod.GET, classWeek(t, t.class1A()), t.gA1(), null)).isEqualTo(404);
		// nor through the calendar, with or without the child filter
		String calendar = "/api/v1/calendar?from=2027-01-11T00:00:00Z&to=2027-01-12T00:00:00Z&sources=TIMETABLE";
		assertThat(titles(get(calendar, t.gA1()))).isEmpty();
		assertThat(titles(get(calendar + "&studentId=" + t.a1(), t.gA1()))).isEmpty();
	}

	@Test
	void myLessonsAreTheOnesYouTeachOrStudy() throws Exception {
		Tt t = world("access-my").t();
		String my = school(t) + "/timetable/my?from=2027-01-11&to=2027-01-11";
		assertThat(subjects(get(my, t.teacher1()))).containsExactly("Maths/1A");
		assertThat(subjects(get(my, t.teacher2()))).containsExactly("English/1B");
		assertThat(subjects(get(my, t.teacher3()))).containsExactly("English/1A");
		assertThat(subjects(get(my, t.studentA1()))).containsExactly("Maths/1A", "English/1A");
		assertThat(subjects(get(my, t.studentB1()))).containsExactly("English/1B");
		assertThat(subjects(get(my, t.admin()))).isEmpty();
		// strangers do not belong to the school
		assertThat(failure(HttpMethod.GET, my, t.outsider(), null, 404)).isEqualTo("school.not_found");
		assertThat(failure(HttpMethod.GET, my, t.otherAdmin(), null, 404)).isEqualTo("school.not_found");
		// the default window is the next seven days; windows are checked
		assertThat(lessons(get(school(t) + "/timetable/my", t.teacher1()))).hasSize(1);
		assertThat(failure(HttpMethod.GET, school(t) + "/timetable/my?from=2027-01-11&to=2027-01-10", t.teacher1(), null, 400)).isEqualTo("timetable.window_invalid");
		assertThat(failure(HttpMethod.GET, school(t) + "/timetable/my?from=2027-01-01&to=2027-03-01", t.teacher1(), null, 400)).isEqualTo("timetable.window_too_large");
		assertThat(lessons(get(school(t) + "/timetable/my?from=2027-01-04&to=2027-02-14", t.teacher1()))).hasSize(6);
	}

	@Test
	void oneTeachersOrOneRoomsLessonsAreForManagersAndTheTeacherThemself() throws Exception {
		Tt t = world("access-teacher").t();
		String teacher = school(t) + "/timetable/teachers/" + t.t1() + "?from=2027-01-11&to=2027-01-11";
		assertThat(subjects(get(teacher, t.teacher1()))).containsExactly("Maths/1A");
		assertThat(subjects(get(teacher, t.admin()))).containsExactly("Maths/1A");
		for (Persona denied : List.of(t.teacher2(), t.studentA1())) {
			assertThat(statusOf(HttpMethod.GET, teacher, denied, null)).as(denied.name()).isEqualTo(403);
		}
		assertThat(statusOf(HttpMethod.GET, teacher, t.gA1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, teacher, t.otherAdmin(), null)).isEqualTo(404);
		String room = school(t) + "/timetable/rooms/" + t.room1() + "/lessons?from=2027-01-11&to=2027-01-11";
		assertThat(subjects(get(room, t.admin()))).containsExactly("Maths/1A", "English/1A");
		assertThat(statusOf(HttpMethod.GET, room, t.teacher1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, room, t.studentA1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, room, t.otherAdmin(), null)).isEqualTo(404);
		assertThat(failure(HttpMethod.GET, school(t) + "/timetable/rooms/" + UUID.randomUUID() + "/lessons", t.admin(), null, 404)).isEqualTo("timetable.room_not_found");
	}

	@Test
	void theCapabilitiesTellMenusWhatTheCallerMayDo() throws Exception {
		Tt t = world("access-capabilities").t();
		String url = t.base() + "/capabilities";
		JsonNode admin = get(url, t.admin());
		assertThat(admin.get("enabled").asBoolean()).isTrue();
		assertThat(admin.get("canManage").asBoolean()).isTrue();
		assertThat(admin.get("timeZone").asString()).isEqualTo("Africa/Addis_Ababa");
		for (Persona reader : List.of(t.teacher1(), t.studentA1(), t.gA1())) {
			JsonNode caps = get(url, reader);
			assertThat(caps.get("enabled").asBoolean()).as(reader.name()).isTrue();
			assertThat(caps.get("canManage").asBoolean()).as(reader.name()).isFalse();
		}
		for (Persona denied : List.of(t.outsider(), t.otherAdmin(), t.gRevoked(), t.gPending(), t.gRestricted())) {
			assertThat(statusOf(HttpMethod.GET, url, denied, null)).as(denied.name()).isEqualTo(404);
		}
	}

	@Test
	void theTimetableIsASourceOfTheCalendarForTheSamePeopleAndOnlyWhileTheSchoolHasIt() throws Exception {
		World w = world("access-calendar");
		Tt t = w.t();
		String window = "/api/v1/calendar?from=2027-01-11T00:00:00Z&to=2027-01-12T00:00:00Z&sources=TIMETABLE";
		List<String> expected = List.of("Maths", "English");
		assertThat(titles(get(window, t.teacher1()))).containsExactly("Maths");
		assertThat(titles(get(window, t.teacher2()))).containsExactly("English");
		assertThat(titles(get(window, t.teacher3()))).containsExactly("English");
		assertThat(titles(get(window, t.studentA1()))).isEqualTo(expected);
		assertThat(titles(get(window, t.gA1()))).isEqualTo(expected);
		assertThat(titles(get(window + "&studentId=" + t.a1(), t.gA1()))).isEqualTo(expected);
		assertThat(titles(get(window, t.gB1()))).containsExactly("English");
		// nothing for a school administrator who teaches nothing, a stranger, links that do not count, another school
		for (Persona none : List.of(t.admin(), t.outsider(), t.gRestricted(), t.gRevoked(), t.gPending(), t.otherAdmin())) {
			assertThat(titles(get(window, none))).as(none.name()).isEmpty();
		}
		// the item: its source, the lesson's own time and zone, its class and room
		JsonNode first = get(window, t.studentA1()).get("items").get(0);
		assertThat(first.get("source").asString()).isEqualTo("TIMETABLE");
		assertThat(first.get("kind").asString()).isEqualTo("LESSON");
		assertThat(first.get("id").asString()).isEqualTo("TIMETABLE:" + w.l1() + "@2027-01-11");
		assertThat(first.get("startAt").asString()).isEqualTo("2027-01-11T05:00:00Z");
		assertThat(first.get("endAt").asString()).isEqualTo("2027-01-11T05:45:00Z");
		assertThat(first.get("timeZone").asString()).isEqualTo("Africa/Addis_Ababa");
		assertThat(first.get("classId").asString()).isEqualTo(t.class1A().toString());
		assertThat(first.get("allDay").asBoolean()).isFalse();
		assertThat(first.get("location").asString()).isEqualTo("Room 1");
		// the window is cut by instants: ending where the lesson starts, or starting where it ends, leaves it out
		assertThat(titles(get("/api/v1/calendar?from=2027-01-11T00:00:00Z&to=2027-01-11T05:00:00Z&sources=TIMETABLE", t.teacher1()))).isEmpty();
		assertThat(titles(get("/api/v1/calendar?from=2027-01-11T05:45:00Z&to=2027-01-12T00:00:00Z&sources=TIMETABLE", t.teacher1()))).isEmpty();
		// without a sources list the union includes it; a cancelled lesson stays, as cancelled
		assertThat(titles(get("/api/v1/calendar?from=2027-01-11T00:00:00Z&to=2027-01-12T00:00:00Z", t.teacher1()))).contains("Maths");
		call(HttpMethod.POST, t.base() + "/overrides", t.admin(), java.util.Map.of("entryId", w.l1(), "onDate", "2027-01-11", "type", "CANCELLED"), 201);
		JsonNode cancelled = get(window, t.teacher1()).get("items").get(0);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.get("modified").asBoolean()).isTrue();
		// a school that does not have the timetable contributes nothing
		this.configuration.setFeatureOverride("timetable", SettingScope.school(t.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(titles(get(window, t.teacher1()))).isEmpty();
		assertThat(titles(get(window, t.studentA1()))).isEmpty();
	}

	private List<String> titles(JsonNode page) {
		List<String> out = new ArrayList<>();
		page.get("items").forEach((item) -> out.add(item.get("title").asString()));
		return out;
	}

}
