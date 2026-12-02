package com.nemaz.school.timetable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** One-date changes of a published lesson: rules, what viewers see, and who is told (generically). */
@IntegrationTest
class TimetableOverrideTest extends TimetableTestSupport {

	/** The published lessons of the tests: L1 1A Maths Mon P1 room 1 (t1), L2 1B English Mon P1 room 2 (t2), L3 1A English Mon P2 room 1 (t3). */
	private record World(Tt t, UUID version, UUID l1, UUID l2, UUID l3) {
	}

	private World world(String label, String effectiveFrom) throws Exception {
		Tt t = tt(label);
		clockAt(MONDAY);
		UUID version = draft(t, "Term 1");
		UUID l1 = lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		UUID l2 = lesson(t, version, t.class1B(), t.english(), 1, t.p(1), t.room2(), t.t2());
		UUID l3 = lesson(t, version, t.class1A(), t.english(), 1, t.p(2), t.room1(), t.t3());
		publish(t, version, effectiveFrom);
		return new World(t, version, l1, l2, l3);
	}

	private String overrides(Tt t) {
		return t.base() + "/overrides";
	}

	private Map<String, Object> substitute(UUID entry, String date, UUID teacher) {
		return Map.of("entryId", entry, "onDate", date, "type", "SUBSTITUTE", "substituteTeacherId", teacher, "reasonCode", "ABSENCE");
	}

	private String week(Tt t, UUID classId, String date) {
		return "/api/v1/schools/" + t.schoolId() + "/classes/" + classId + "/timetable?date=" + date;
	}

	@Test
	void aSubstitutionShowsInEveryViewAndTellsTheSubstituteAndTheClassGuardiansOnly() throws Exception {
		World w = world("override-sub", "2027-01-04");
		Tt t = w.t();
		JsonNode created = call(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-11", t.t3()), 201);
		assertThat(created.get("type").asString()).isEqualTo("SUBSTITUTE");
		assertThat(created.get("substituteTeacherId").asString()).isEqualTo(t.t3().toString());
		assertThat(created.get("classId").asString()).isEqualTo(t.class1A().toString());
		// the class sees the substitute, the other date is as published
		JsonNode week = get(week(t, t.class1A(), "2027-01-11"), t.teacher1());
		assertThat(summary(week)).containsExactly("2027-01-11 Maths SUBSTITUTED", "2027-01-11 English SCHEDULED");
		assertThat(lessons(week).get(0).get("substituteName").asString()).isNotBlank();
		assertThat(lessons(week).get(0).get("substituteTeacherId").asString()).isEqualTo(t.t3().toString());
		assertThat(summary(get(week(t, t.class1A(), "2027-01-18"), t.teacher1()))).containsExactly("2027-01-18 Maths SCHEDULED", "2027-01-18 English SCHEDULED");
		// a guardian of the class sees it too; the substitute has it among their own lessons, the original teacher still has it (substituted)
		assertThat(summary(get(week(t, t.class1A(), "2027-01-11"), t.gA1())).get(0)).isEqualTo("2027-01-11 Maths SUBSTITUTED");
		String my = "/api/v1/schools/" + t.schoolId() + "/timetable/my?from=2027-01-11&to=2027-01-11";
		assertThat(summary(get(my, t.teacher3()))).containsExactly("2027-01-11 Maths SUBSTITUTED", "2027-01-11 English SCHEDULED");
		assertThat(summary(get(my, t.teacher1()))).containsExactly("2027-01-11 Maths SUBSTITUTED");
		assertThat(summary(get("/api/v1/schools/" + t.schoolId() + "/timetable/teachers/" + t.t3() + "?from=2027-01-11&to=2027-01-11", t.admin())))
			.containsExactly("2027-01-11 Maths SUBSTITUTED", "2027-01-11 English SCHEDULED");
		// the substitute and the guardian of the class are told; nobody else
		settle(t.schoolId(), id(created));
		awaitInbox(t.t3(), "TIMETABLE_LESSON_CHANGED", 1);
		awaitInbox(t.gA1().userId(), "TIMETABLE_LESSON_CHANGED", 1);
		for (UUID nobody : List.of(t.t1(), t.t2(), t.a1(), t.b1(), t.gB1().userId(), t.gRestricted().userId(), t.gRevoked().userId(), t.gPending().userId(),
				t.admin().userId(), t.outsider().userId())) {
			assertThat(inbox(nobody, "TIMETABLE_LESSON_CHANGED")).as(nobody.toString()).isEmpty();
		}
		JsonNode toGuardian = inbox(t.gA1().userId(), "TIMETABLE_LESSON_CHANGED").get(0);
		JsonNode toSubstitute = inbox(t.t3(), "TIMETABLE_LESSON_CHANGED").get(0);
		assertThat(toGuardian.get("title").asString()).isEqualTo("A lesson changed");
		assertThat(toGuardian.get("data").asString()).contains("/timetable/classes/" + t.class1A() + "?date=2027-01-11");
		assertThat(toSubstitute.get("data").asString()).contains("/timetable?date=2027-01-11");
		for (JsonNode note : List.of(toGuardian, toSubstitute)) {
			String text = note.get("title").asString() + note.get("body").asString() + note.get("data").asString();
			assertThat(text).doesNotContain("Maths", "English", "ABSENCE", "absence", "1A", "Abel");
		}
		// the school can stop telling guardians; the substitute is still told
		setting(t.schoolId(), "timetable.notify_guardians", false);
		JsonNode second = call(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-18", t.t3()), 201);
		settle(t.schoolId(), id(second));
		awaitInbox(t.t3(), "TIMETABLE_LESSON_CHANGED", 2);
		assertThat(inbox(t.gA1().userId(), "TIMETABLE_LESSON_CHANGED")).hasSize(1);
		// the audit entry holds ids, the date and the type: not the reason
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'timetable.override.create' and target_id = ?", String.class, id(created));
		assertThat(metadata).contains("2027-01-11").contains("SUBSTITUTE").doesNotContain("ABSENCE");
	}

	@Test
	void aCancelledLessonStaysVisibleAsCancelledAndTakingItBackTellsTheSamePeopleAgain() throws Exception {
		World w = world("override-cancel", "2027-01-04");
		Tt t = w.t();
		JsonNode created = call(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l2(), "onDate", "2027-01-11", "type", "CANCELLED", "reasonCode", "EVENT"), 201);
		assertThat(summary(get(week(t, t.class1B(), "2027-01-11"), t.studentB1()))).containsExactly("2027-01-11 English CANCELLED");
		settle(t.schoolId(), id(created));
		awaitInbox(t.gB1().userId(), "TIMETABLE_LESSON_CHANGED", 1);
		assertThat(inbox(t.t2(), "TIMETABLE_LESSON_CHANGED")).isEmpty();
		assertThat(inbox(t.gA1().userId(), "TIMETABLE_LESSON_CHANGED")).isEmpty();
		// the reason is kept for the school, listed for the managers only
		JsonNode listed = get(overrides(t) + "?from=2027-01-04&to=2027-01-31", t.admin());
		assertThat(listed).hasSize(1);
		assertThat(listed.get(0).get("reasonCode").asString()).isEqualTo("EVENT");
		// taking it back restores the lesson and tells them again
		call(HttpMethod.DELETE, overrides(t) + "/" + id(created), t.admin(), null, 204);
		assertThat(summary(get(week(t, t.class1B(), "2027-01-11"), t.studentB1()))).containsExactly("2027-01-11 English SCHEDULED");
		settle(t.schoolId(), id(created));
		awaitInbox(t.gB1().userId(), "TIMETABLE_LESSON_CHANGED", 2);
		assertThat(get(overrides(t) + "?from=2027-01-04&to=2027-01-31", t.admin())).isEmpty();
		assertThat(failure(HttpMethod.DELETE, overrides(t) + "/" + id(created), t.admin(), null, 404)).isEqualTo("timetable.override_not_found");
	}

	@Test
	void aRoomChangeMovesTheLessonBetweenTheRoomViewsAndNeedsAFreeRoom() throws Exception {
		World w = world("override-room", "2027-01-04");
		Tt t = w.t();
		String room = "/api/v1/schools/" + t.schoolId() + "/timetable/rooms/";
		String when = "?from=2027-01-11&to=2027-01-11";
		// room 2 holds L2 at the same time that day
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-01-11", "type", "ROOM_CHANGE", "roomId", t.room2()), 409))
			.isEqualTo("timetable.room_busy");
		UUID hall = UUID.fromString(call(HttpMethod.POST, t.base() + "/rooms", t.admin(), Map.of("name", "Hall"), 201).get("id").asString());
		JsonNode created = call(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-01-11", "type", "ROOM_CHANGE", "roomId", hall), 201);
		JsonNode lesson = lessons(get(week(t, t.class1A(), "2027-01-11"), t.teacher1())).get(0);
		assertThat(lesson.get("status").asString()).isEqualTo("ROOM_CHANGED");
		assertThat(lesson.get("roomName").asString()).isEqualTo("Hall");
		assertThat(summary(get(room + hall + "/lessons" + when, t.admin()))).containsExactly("2027-01-11 Maths ROOM_CHANGED");
		assertThat(summary(get(room + t.room1() + "/lessons" + when, t.admin()))).containsExactly("2027-01-11 English SCHEDULED");
		// the hall is taken for that time now; a cancelled lesson frees its room
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l2(), "onDate", "2027-01-11", "type", "ROOM_CHANGE", "roomId", hall), 409))
			.isEqualTo("timetable.room_busy");
		call(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l2(), "onDate", "2027-01-18", "type", "CANCELLED"), 201);
		assertThat(statusOf(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-01-18", "type", "ROOM_CHANGE", "roomId", t.room2()))).isEqualTo(201);
		assertThat(created.get("roomId").asString()).isEqualTo(hall.toString());
	}

	@Test
	void everyRuleOfAnOverrideIsEnforced() throws Exception {
		World w = world("override-rules", "2027-01-11");
		Tt t = w.t();
		// before the version applies, on a day that is not the lesson's weekday, in the past
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-01-04", "type", "CANCELLED"), 409)).isEqualTo("timetable.override_outside_effect");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-01-12", "type", "CANCELLED"), 400)).isEqualTo("timetable.override_weekday_mismatch");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2026-12-28", "type", "CANCELLED"), 409)).isEqualTo("timetable.override_in_past");
		// the day of the lesson, today, is allowed once the version applies
		clockAt(Instant.parse("2027-01-11T05:00:00Z"));
		assertThat(statusOf(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l3(), "onDate", "2027-01-11", "type", "CANCELLED"))).isEqualTo(201);
		clockAt(MONDAY);
		// one change per lesson and date
		call(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-01-18", "type", "CANCELLED"), 201);
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-18", t.t3()), 409)).isEqualTo("timetable.override_exists");
		// a substitute: not one who teaches the lesson, a student, a teacher busy at that time, one already covering another lesson then
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-25", t.t1()), 400)).isEqualTo("timetable.substitute_invalid");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-25", t.a1()), 400)).isEqualTo("timetable.substitute_invalid");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-25", t.t2()), 409)).isEqualTo("timetable.substitute_busy");
		call(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-01-25", t.t3()), 201);
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l2(), "2027-01-25", t.t3()), 409)).isEqualTo("timetable.substitute_busy");
		// a teacher whose own lesson is cancelled that day is free
		call(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l2(), "onDate", "2027-02-01", "type", "CANCELLED"), 201);
		assertThat(statusOf(HttpMethod.POST, overrides(t), t.admin(), substitute(w.l1(), "2027-02-01", t.t2()))).isEqualTo(201);
		// the shape of each kind
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-02-08", "type", "CANCELLED", "roomId", t.room2()), 400)).isEqualTo("timetable.override_invalid");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-02-08", "type", "SUBSTITUTE"), 400)).isEqualTo("timetable.substitute_invalid");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-02-08", "type", "ROOM_CHANGE", "roomId", t.room1()), 400)).isEqualTo("timetable.room_invalid");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-02-08", "type", "ROOM_CHANGE"), 400)).isEqualTo("timetable.room_invalid");
		// an unknown lesson; a lesson of a draft
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", UUID.randomUUID(), "onDate", "2027-02-08", "type", "CANCELLED"), 404)).isEqualTo("timetable.entry_not_found");
		UUID draft = draft(t, "Next");
		UUID drafted = lesson(t, draft, t.class1A(), t.science(), 1, t.p(3), null);
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", drafted, "onDate", "2027-02-08", "type", "CANCELLED"), 409)).isEqualTo("timetable.version_not_published");
		// a change of a day that has passed cannot be taken back
		UUID passing = id(call(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", w.l1(), "onDate", "2027-02-15", "type", "CANCELLED"), 201));
		clockAt(Instant.parse("2027-02-16T07:00:00Z"));
		assertThat(failure(HttpMethod.DELETE, overrides(t) + "/" + passing, t.admin(), null, 409)).isEqualTo("timetable.override_in_past");
	}

	@Test
	void onlyTimetableManagersChangeLessonsAndTheListIsTheirs() throws Exception {
		World w = world("override-access", "2027-01-04");
		Tt t = w.t();
		Map<String, Object> body = Map.of("entryId", w.l1(), "onDate", "2027-01-11", "type", "CANCELLED");
		for (var member : List.of(t.teacher1(), t.teacher3(), t.studentA1())) {
			assertThat(statusOf(HttpMethod.POST, overrides(t), member, body)).as(member.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, overrides(t), member, null)).as(member.name()).isEqualTo(403);
		}
		for (var stranger : List.of(t.gA1(), t.outsider(), t.otherAdmin())) {
			assertThat(statusOf(HttpMethod.POST, overrides(t), stranger, body)).as(stranger.name()).isEqualTo(404);
		}
		UUID id = id(call(HttpMethod.POST, overrides(t), t.admin(), body, 201));
		assertThat(statusOf(HttpMethod.DELETE, overrides(t) + "/" + id, t.teacher1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, overrides(t) + "/" + id, t.otherAdmin(), null)).isEqualTo(404);
		// the lesson of another school is not found by this school's administrator
		World other = world("override-access-other", "2027-01-04");
		assertThat(failure(HttpMethod.POST, overrides(t), t.admin(), Map.of("entryId", other.l1(), "onDate", "2027-01-11", "type", "CANCELLED"), 404)).isEqualTo("timetable.entry_not_found");
		// a window longer than 92 days
		assertThat(failure(HttpMethod.GET, overrides(t) + "?from=2027-01-04&to=2027-08-01", t.admin(), null, 400)).isEqualTo("timetable.window_too_large");
	}

}
