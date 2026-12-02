package com.nemaz.school.timetable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Bell schedules and periods, rooms and period requirements: the rules, and who may read and write. */
@IntegrationTest
class TimetableSetupTest extends TimetableTestSupport {

	@Test
	void bellPeriodsNeverOverlapAndKeepUniqueNumbers() throws Exception {
		Tt t = tt("setup-periods");
		String url = t.base() + "/bell-schedules/" + t.schedule();
		// a period needs to end after it starts
		assertThat(failure(HttpMethod.POST, url + "/periods", t.admin(), period(9, "LESSON", "13:00", "13:00"), 400))
			.isEqualTo("timetable.period_times_invalid");
		// 08:45 to 08:50 is free, 08:40 to 08:55 is not
		assertThat(failure(HttpMethod.POST, url + "/periods", t.admin(), period(9, "LESSON", "08:40", "08:55"), 409))
			.isEqualTo("timetable.period_overlap");
		assertThat(failure(HttpMethod.POST, url + "/periods", t.admin(), period(2, "LESSON", "13:00", "13:45"), 409))
			.isEqualTo("timetable.period_no_taken");
		JsonNode added = call(HttpMethod.POST, url + "/periods", t.admin(), period(6, "LESSON", "08:45", "08:50"), 201);
		assertThat(added.get("periods")).hasSize(6);
		// changing a period holds the same rules
		String p6 = added.get("periods").get(5).get("id").asString();
		assertThat(failure(HttpMethod.PATCH, url + "/periods/" + p6, t.admin(), Map.of("endsAt", "09:00"), 409)).isEqualTo("timetable.period_overlap");
		assertThat(call(HttpMethod.PATCH, url + "/periods/" + p6, t.admin(), Map.of("endsAt", "08:49", "kind", "BREAK"), 200)
			.get("periods").get(5).get("kind").asString()).isEqualTo("BREAK");
		// a period used by a lesson cannot be deleted
		UUID draft = draft(t, "d");
		lesson(t, draft, t.class1A(), t.maths(), 1, t.p(1), null);
		assertThat(failure(HttpMethod.DELETE, url + "/periods/" + t.p(1), t.admin(), null, 409)).isEqualTo("timetable.period_in_use");
		call(HttpMethod.DELETE, url + "/periods/" + p6, t.admin(), null, 204);
		assertThat(get(url, t.admin()).get("periods")).hasSize(5);
	}

	@Test
	void aScheduleHasOneDefaultAndTheListShowsWhetherItIsFrozen() throws Exception {
		Tt t = tt("setup-default");
		JsonNode second = call(HttpMethod.POST, t.base() + "/bell-schedules", t.admin(),
				Map.of("name", "Exam week", "makeDefault", true, "periods", List.of(period(1, "LESSON", "09:00", "10:00"))), 201);
		assertThat(second.get("defaultSchedule").asBoolean()).isTrue();
		JsonNode all = get(t.base() + "/bell-schedules", t.teacher1());
		assertThat(all.findValuesAsString("name")).contains("Default", "Exam week");
		assertThat(all.findValues("defaultSchedule").stream().filter(JsonNode::asBoolean)).hasSize(1);
		// archiving takes the default away and keeps the schedule
		JsonNode archived = call(HttpMethod.PATCH, t.base() + "/bell-schedules/" + second.get("id").asString(), t.admin(), Map.of("status", "ARCHIVED"), 200);
		assertThat(archived.get("defaultSchedule").asBoolean()).isFalse();
		assertThat(archived.get("frozen").asBoolean()).isFalse();
		// a published timetable freezes the schedule it uses
		clockAt(MONDAY);
		published(t, "2027-01-11");
		String url = t.base() + "/bell-schedules/" + t.schedule();
		assertThat(get(url, t.admin()).get("frozen").asBoolean()).isTrue();
		assertThat(failure(HttpMethod.POST, url + "/periods", t.admin(), period(7, "LESSON", "14:00", "14:45"), 409))
			.isEqualTo("timetable.bell_schedule_in_use");
		assertThat(failure(HttpMethod.PATCH, url + "/periods/" + t.p(1), t.admin(), Map.of("startsAt", "07:00"), 409))
			.isEqualTo("timetable.bell_schedule_in_use");
		assertThat(failure(HttpMethod.DELETE, url + "/periods/" + t.p(2), t.admin(), null, 409)).isEqualTo("timetable.bell_schedule_in_use");
		// renaming is still fine
		assertThat(call(HttpMethod.PATCH, url, t.admin(), Map.of("name", "Main"), 200).get("name").asString()).isEqualTo("Main");
	}

	@Test
	void roomNamesAreUniqueAmongActiveRoomsAndRoomsAreDeactivatedNotDeleted() throws Exception {
		Tt t = tt("setup-rooms");
		assertThat(failure(HttpMethod.POST, t.base() + "/rooms", t.admin(), Map.of("name", "room 1"), 409)).isEqualTo("timetable.room_name_taken");
		JsonNode lab = call(HttpMethod.POST, t.base() + "/rooms", t.admin(), Map.of("name", "Lab", "roomType", "LAB", "capacity", 24), 201);
		assertThat(lab.get("roomType").asString()).isEqualTo("LAB");
		String labUrl = t.base() + "/rooms/" + lab.get("id").asString();
		JsonNode off = call(HttpMethod.PATCH, labUrl, t.admin(), Map.of("active", false), 200);
		assertThat(off.get("active").asBoolean()).isFalse();
		// the name is free again once the room is inactive; an inactive room is not offered to lessons
		call(HttpMethod.POST, t.base() + "/rooms", t.admin(), Map.of("name", "Lab"), 201);
		UUID draft = draft(t, "d");
		assertThat(failure(HttpMethod.POST, t.base() + "/versions/" + draft + "/entries", t.admin(),
				lessonBody(t.class1A(), t.maths(), 1, t.p(1), UUID.fromString(lab.get("id").asString()), t.t1()), 400)).isEqualTo("timetable.room_invalid");
		assertThat(failure(HttpMethod.PATCH, t.base() + "/rooms/" + UUID.randomUUID(), t.admin(), Map.of("name", "x"), 404)).isEqualTo("timetable.room_not_found");
		assertThat(get(t.base() + "/rooms", t.teacher1()).findValuesAsString("name")).contains("Room 1", "Room 2", "Lab");
	}

	@Test
	void requirementsAreOnePerClassAndSubjectAndNeedAnActiveTeacherAndTheClassesOwnSubject() throws Exception {
		Tt t = tt("setup-requirements");
		String url = t.base() + "/requirements";
		JsonNode first = call(HttpMethod.PUT, url, t.admin(), Map.of("classId", t.class1A(), "subjectId", t.maths(), "periodsPerWeek", 4, "teacherId", t.t1()), 200);
		assertThat(first.get("maxPerDay").asInt()).isEqualTo(2);
		// a second call replaces it
		JsonNode second = call(HttpMethod.PUT, url, t.admin(),
				Map.of("classId", t.class1A(), "subjectId", t.maths(), "periodsPerWeek", 5, "maxPerDay", 1, "needsDouble", true), 200);
		assertThat(second.get("id").asString()).isEqualTo(first.get("id").asString());
		assertThat(second.get("periodsPerWeek").asInt()).isEqualTo(5);
		assertThat(second.get("needsDouble").asBoolean()).isTrue();
		assertThat(second.hasNonNull("teacherId")).isFalse();
		assertThat(get(url + "?classId=" + t.class1A(), t.teacher1())).hasSize(1);
		assertThat(get(url + "?classId=" + t.class1B(), t.teacher1())).isEmpty();
		// a subject the class does not have, another school's class, a student as teacher
		UUID alien = UUID.randomUUID();
		this.jdbc.update("insert into subjects (id, school_id, name) values (?, ?, 'Art')", alien, t.schoolId());
		assertThat(failure(HttpMethod.PUT, url, t.admin(), Map.of("classId", t.class1A(), "subjectId", alien, "periodsPerWeek", 1), 400))
			.isEqualTo("timetable.subject_invalid");
		assertThat(failure(HttpMethod.PUT, url, t.admin(), Map.of("classId", UUID.randomUUID(), "subjectId", t.maths(), "periodsPerWeek", 1), 400))
			.isEqualTo("timetable.class_invalid");
		assertThat(failure(HttpMethod.PUT, url, t.admin(), Map.of("classId", t.class1A(), "subjectId", t.english(), "periodsPerWeek", 1, "teacherId", t.a1()), 400))
			.isEqualTo("timetable.teacher_invalid");
		call(HttpMethod.PUT, url, t.admin(), Map.of("classId", t.class1A(), "subjectId", t.maths(), "periodsPerWeek", 21), 400);
		call(HttpMethod.DELETE, url + "/" + first.get("id").asString(), t.admin(), null, 204);
		assertThat(failure(HttpMethod.DELETE, url + "/" + first.get("id").asString(), t.admin(), null, 404)).isEqualTo("timetable.requirement_not_found");
	}

	@Test
	void onlyTimetableManagersWriteMembersReadAndAnotherSchoolSeesNothing() throws Exception {
		Tt t = tt("setup-access");
		Map<String, Object> room = Map.of("name", "Hall");
		// members of the school read the setup, and cannot write it
		for (Persona member : new Persona[] { t.teacher1(), t.teacher3(), t.studentA1() }) {
			assertThat(statusOf(HttpMethod.GET, t.base() + "/bell-schedules", member, null)).as(member.name()).isEqualTo(200);
			assertThat(statusOf(HttpMethod.GET, t.base() + "/rooms", member, null)).as(member.name()).isEqualTo(200);
			assertThat(statusOf(HttpMethod.POST, t.base() + "/rooms", member, room)).as(member.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.PUT, t.base() + "/requirements", member,
					Map.of("classId", t.class1A(), "subjectId", t.maths(), "periodsPerWeek", 1))).as(member.name()).isEqualTo(403);
		}
		// people who cannot see the school (a guardian is not a member of it), another school's administrator: 404
		for (Persona stranger : new Persona[] { t.gA1(), t.outsider(), t.otherAdmin() }) {
			assertThat(statusOf(HttpMethod.GET, t.base() + "/bell-schedules", stranger, null)).as(stranger.name()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.POST, t.base() + "/rooms", stranger, room)).as(stranger.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.GET, t.base() + "/bell-schedules", null, null)).isEqualTo(401);
		// somebody who holds the permission at the school but is not an administrator may build
		Persona planner = this.personas.newUser("setup-planner");
		this.personas.grant(planner.userId(), "SCHOOL_ADMIN", AccessScope.school(t.schoolId()));
		assertThat(statusOf(HttpMethod.POST, t.base() + "/rooms", planner, room)).isEqualTo(201);
	}

	@Test
	void aSchoolWithoutTheTimetableAnswers403EvenToItsAdministrator() throws Exception {
		Tt t = tt("setup-off");
		this.configuration.setFeatureOverride("timetable", SettingScope.school(t.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.GET, t.base() + "/bell-schedules", t.admin(), null, 403)).isEqualTo("timetable.feature_disabled");
		assertThat(failure(HttpMethod.POST, t.base() + "/rooms", t.admin(), Map.of("name", "Hall"), 403)).isEqualTo("timetable.feature_disabled");
		assertThat(failure(HttpMethod.GET, t.base() + "/versions", t.admin(), null, 403)).isEqualTo("timetable.feature_disabled");
		assertThat(failure(HttpMethod.GET, "/api/v1/schools/" + t.schoolId() + "/classes/" + t.class1A() + "/timetable", t.teacher1(), null, 403))
			.isEqualTo("timetable.feature_disabled");
		// the menus ask first: enabled=false, no manage
		JsonNode capabilities = get(t.base() + "/capabilities", t.admin());
		assertThat(capabilities.get("enabled").asBoolean()).isFalse();
		assertThat(capabilities.get("canManage").asBoolean()).isFalse();
	}

	@Test
	void theFeatureShipsOffAndIsEntitledFromTheBasicPlan() {
		assertThat(this.jdbc.queryForObject("select default_enabled from feature_definitions where key = 'timetable'", Boolean.class)).isFalse();
		assertThat(this.jdbc.queryForList("""
				select p.code from plan_entitlements e join subscription_plans p on p.id = e.plan_id
				where e.feature_key = 'timetable' and e.enabled order by p.code""", String.class))
			.containsExactly("ENTERPRISE", "SCHOOL_BASIC", "SCHOOL_PREMIUM", "SCHOOL_STANDARD");
		// a school that was never given the timetable does not have it, plan or no plan
		UUID plain = this.personas.newSchool("setup-default-off");
		subscribe(plain);
		assertThat(this.jdbc.queryForObject("select count(*) from feature_overrides where feature_key = 'timetable' and school_id = ?", Integer.class, plain)).isZero();
	}

}
