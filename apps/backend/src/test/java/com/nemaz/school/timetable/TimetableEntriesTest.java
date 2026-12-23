package com.nemaz.school.timetable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** The builder: lessons of a draft, clash detection that mirrors the unique indexes, the coverage check, copying. */
@IntegrationTest
class TimetableEntriesTest extends TimetableTestSupport {

	private String entries(Tt t, UUID version) {
		return t.base() + "/versions/" + version + "/entries";
	}

	private JsonNode clash(Tt t, UUID version, Map<String, Object> body, String code) throws Exception {
		JsonNode problem = call(HttpMethod.POST, entries(t, version), t.admin(), body, 409);
		assertThat(problem.get("code").asString()).isEqualTo(code);
		return problem;
	}

	@Test
	void aClassATeacherAndARoomAreEachInOnePlacePerWeekdayAndPeriod() throws Exception {
		Tt t = tt("entries-clash");
		UUID version = draft(t, "Term 1");
		UUID first = lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		// the same class in the same slot, even with another subject, teacher and room
		JsonNode byClass = clash(t, version, lessonBody(t.class1A(), t.english(), 1, t.p(1), t.room2(), t.t2()), "timetable.clash_class");
		assertThat(byClass.get("clashes")).hasSize(1);
		assertThat(byClass.get("clashes").get(0).get("kind").asString()).isEqualTo("CLASS");
		assertThat(byClass.get("clashes").get(0).get("entryId").asString()).isEqualTo(first.toString());
		// the same teacher with another class
		JsonNode byTeacher = clash(t, version, lessonBody(t.class1B(), t.maths(), 1, t.p(1), t.room2(), t.t1()), "timetable.clash_teacher");
		assertThat(byTeacher.get("clashes").get(0).get("teacherId").asString()).isEqualTo(t.t1().toString());
		// the same room
		clash(t, version, lessonBody(t.class1B(), t.maths(), 1, t.p(1), t.room1(), t.t2()), "timetable.clash_room");
		// every clash is listed, the class one first (it names the problem)
		JsonNode all = clash(t, version, lessonBody(t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1()), "timetable.clash_class");
		assertThat(all.get("clashes").findValuesAsString("kind")).containsExactly("CLASS", "TEACHER", "ROOM");
		// another period, another weekday, another version: no clash
		lesson(t, version, t.class1B(), t.maths(), 1, t.p(2), t.room1(), t.t1());
		lesson(t, version, t.class1B(), t.maths(), 2, t.p(1), t.room1(), t.t1());
		UUID other = draft(t, "Term 2");
		lesson(t, other, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		// lessons without a room never clash on rooms, and a lesson may have no teacher yet
		lesson(t, version, t.class1B(), t.english(), 3, t.p(1), null);
		lesson(t, version, t.class1A(), t.english(), 3, t.p(1), null);
		assertThat(get(entries(t, version), t.admin())).hasSize(5);
	}

	@Test
	void theCheckAnswersWhatTheIndexesWouldAndWritesNothing() throws Exception {
		Tt t = tt("entries-check");
		UUID version = draft(t, "Term 1");
		UUID first = lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		Map<String, Object> probe = lessonBody(t.class1B(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		JsonNode busy = call(HttpMethod.POST, entries(t, version) + "/check", t.admin(), probe, 200);
		assertThat(busy.get("ok").asBoolean()).isFalse();
		assertThat(busy.get("clashes").findValuesAsString("kind")).containsExactly("TEACHER", "ROOM");
		// the free slot is free
		JsonNode free = call(HttpMethod.POST, entries(t, version) + "/check", t.admin(), with(probe, "weekday", 2), 200);
		assertThat(free.get("ok").asBoolean()).isTrue();
		assertThat(free.get("clashes")).isEmpty();
		// a lesson being moved does not clash with itself
		JsonNode self = call(HttpMethod.POST, entries(t, version) + "/check", t.admin(),
				with(lessonBody(t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1()), "entryId", first), 200);
		assertThat(self.get("ok").asBoolean()).isTrue();
		assertThat(get(entries(t, version), t.admin())).hasSize(1);
		// a published version is not built on any more
		clockAt(MONDAY);
		publish(t, version, "2027-01-11");
		assertThat(failure(HttpMethod.POST, entries(t, version) + "/check", t.admin(), probe, 409)).isEqualTo("timetable.version_not_draft");
	}

	@Test
	void movingALessonKeepsItsTeachersInStepAndRefusesAnOccupiedSlot() throws Exception {
		Tt t = tt("entries-move");
		UUID version = draft(t, "Term 1");
		UUID maths = lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), t.room1(), t.t1());
		lesson(t, version, t.class1B(), t.english(), 1, t.p(2), t.room2(), t.t2());
		String url = entries(t, version) + "/" + maths;
		// onto the slot of the teacher's other lesson: the teacher clash; of the class: the class clash
		lesson(t, version, t.class1A(), t.science(), 1, t.p(3), t.room2(), t.t3());
		assertThat(failure(HttpMethod.PUT, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(3), t.room1(), t.t1()), 409))
			.isEqualTo("timetable.clash_class");
		assertThat(failure(HttpMethod.PUT, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(2), t.room1(), t.t2()), 409))
			.isEqualTo("timetable.clash_teacher");
		assertThat(failure(HttpMethod.PUT, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(2), t.room2(), t.t1()), 409))
			.isEqualTo("timetable.clash_room");
		// a free slot: the lesson moves, with its new teachers, and the copy of weekday and period in the teacher rows moves with it
		JsonNode moved = call(HttpMethod.PUT, url, t.admin(), lessonBody(t.class1A(), t.maths(), 4, t.p(4), t.room1(), t.t3(), t.t1()), 200);
		assertThat(moved.get("weekday").asInt()).isEqualTo(4);
		assertThat(moved.get("periodId").asString()).isEqualTo(t.p(4).toString());
		assertThat(moved.get("teachers").findValuesAsString("role")).containsExactly("LEAD", "CO");
		assertThat(moved.get("teachers").get(0).get("teacherId").asString()).isEqualTo(t.t3().toString());
		List<Map<String, Object>> rows = this.jdbc.queryForList("select weekday, period_id, role from timetable_entry_teachers where entry_id = ?", maths);
		assertThat(rows).hasSize(2).allSatisfy((row) -> {
			assertThat(((Number) row.get("weekday")).intValue()).isEqualTo(4);
			assertThat(row.get("period_id")).isEqualTo(t.p(4));
		});
		// the old slot is free again
		lesson(t, version, t.class1A(), t.english(), 1, t.p(1), t.room1(), t.t1());
		call(HttpMethod.DELETE, url, t.admin(), null, 204);
		assertThat(failure(HttpMethod.GET, url, t.admin(), null, 404)).isEqualTo("timetable.entry_not_found");
		assertThat(this.jdbc.queryForObject("select count(*) from timetable_entry_teachers where entry_id = ?", Integer.class, maths)).isZero();
	}

	@Test
	void everyReferenceOfALessonIsCheckedAgainstTheVersion() throws Exception {
		Tt t = tt("entries-invalid");
		UUID version = draft(t, "Term 1");
		String url = entries(t, version);
		// the break is not a lesson period, a class of another school and a subject the class does not teach are not offered
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.breakPeriod(), null), 400)).isEqualTo("timetable.period_invalid");
		UUID alienClass = this.personas.newClass(t.otherSchool(), "9Z");
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(alienClass, t.maths(), 1, t.p(1), null), 400)).isEqualTo("timetable.class_invalid");
		UUID art = UUID.randomUUID();
		this.jdbc.update("insert into subjects (id, school_id, name) values (?, ?, 'Art')", art, t.schoolId());
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), art, 1, t.p(1), null), 400)).isEqualTo("timetable.subject_invalid");
		// a class of an archived state or of another academic year
		UUID lastYear = UUID.randomUUID();
		this.jdbc.update("insert into academic_years (id, school_id, name, starts_on, ends_on, status) values (?, ?, 'Last', date '2025-09-01', date '2026-07-31', 'CLOSED')",
				lastYear, t.schoolId());
		UUID oldClass = UUID.randomUUID();
		this.jdbc.update("insert into classes (id, school_id, academic_year_id, name) values (?, ?, ?, '1A-old')", oldClass, t.schoolId(), lastYear);
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", oldClass, t.maths(), t.schoolId());
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(oldClass, t.maths(), 1, t.p(1), null), 400)).isEqualTo("timetable.class_invalid");
		// teachers: a student, a teacher of another school, a duplicate, five, two leads
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(1), null, t.a1()), 400)).isEqualTo("timetable.teacher_invalid");
		UUID alienTeacher = this.personas.newTeacher(t.otherSchool(), "alien-teacher");
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(1), null, alienTeacher), 400)).isEqualTo("timetable.teacher_invalid");
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(1), null, t.t1(), t.t1()), 400)).isEqualTo("timetable.teachers_invalid");
		assertThat(failure(HttpMethod.POST, url, t.admin(),
				with(lessonBody(t.class1A(), t.maths(), 1, t.p(1), null), "teachers", List.of(Map.of("teacherId", t.t1(), "role", "LEAD"), Map.of("teacherId", t.t2(), "role", "LEAD"))),
				400)).isEqualTo("timetable.teachers_invalid");
		// a weekday outside 1 to 7
		call(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), t.maths(), 8, t.p(1), null), 400);
		// a teacher who left the school cannot be placed
		this.jdbc.update("update school_staff set status = 'FORMER', ended_on = current_date where user_id = ? and school_id = ?", t.t3(), t.schoolId());
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(1), null, t.t3()), 400)).isEqualTo("timetable.teacher_invalid");
		// an explicit CO with nobody leading keeps the roles as given; with no role the first teacher leads
		UUID led = lesson(t, version, t.class1A(), t.maths(), 2, t.p(1), null, t.t1(), t.t2());
		assertThat(get(url + "/" + led, t.admin()).get("teachers").findValuesAsString("role")).containsExactly("LEAD", "CO");
		assertThat(statusOf(HttpMethod.POST, url, t.admin(), with(lessonBody(t.class1A(), t.maths(), 2, t.p(2), null),
				"teachers", List.of(Map.of("teacherId", t.t1(), "role", "CO"), Map.of("teacherId", t.t2()))))).isEqualTo(201);
	}

	@Test
	void aTeacherMarkedUnavailableIsRefusedUnlessTheSchoolAcknowledgesIt() throws Exception {
		Tt t = tt("entries-unavailable");
		UUID version = draft(t, "Term 1");
		String url = entries(t, version);
		// t1 cannot teach on Monday P2 and not at all on Tuesday; t2 is free
		call(HttpMethod.PUT, t.base() + "/teacher-availability/" + t.t1(), t.admin(),
				Map.of("unavailable", List.of(Map.of("weekday", 1, "periodNo", 2), Map.of("weekday", 2))), 200);
		// the check reports it as a warning: nothing clashes, ok stays true
		Map<String, Object> probe = lessonBody(t.class1A(), t.maths(), 1, t.p(2), t.room1(), t.t1());
		JsonNode checked = call(HttpMethod.POST, url + "/check", t.admin(), probe, 200);
		assertThat(checked.get("ok").asBoolean()).isTrue();
		assertThat(checked.get("clashes")).isEmpty();
		assertThat(checked.get("unavailable")).hasSize(1);
		assertThat(checked.get("unavailable").get(0).get("teacherId").asString()).isEqualTo(t.t1().toString());
		assertThat(checked.get("unavailable").get(0).get("weekday").asInt()).isEqualTo(1);
		assertThat(checked.get("unavailable").get(0).get("periodNo").asInt()).isEqualTo(2);
		// another period of the same day, another teacher, and a lesson without a teacher are fine
		assertThat(call(HttpMethod.POST, url + "/check", t.admin(), with(probe, "periodId", t.p(1)), 200).get("unavailable")).isEmpty();
		assertThat(call(HttpMethod.POST, url + "/check", t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(2), null, t.t2()), 200).get("unavailable")).isEmpty();
		assertThat(call(HttpMethod.POST, url + "/check", t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(2), null), 200).get("unavailable")).isEmpty();
		// placing it is refused with the slots listed, and nothing is written
		JsonNode refused = call(HttpMethod.POST, url, t.admin(), probe, 409);
		assertThat(refused.get("code").asString()).isEqualTo("timetable.teacher_unavailable");
		assertThat(refused.get("unavailable")).hasSize(1);
		assertThat(get(url, t.admin())).isEmpty();
		// a whole unavailable day has no period number
		JsonNode wholeDay = call(HttpMethod.POST, url + "/check", t.admin(), with(probe, "weekday", 2), 200);
		assertThat(wholeDay.get("unavailable")).hasSize(1);
		JsonNode dayPeriod = wholeDay.get("unavailable").get(0).get("periodNo");
		assertThat(dayPeriod == null || dayPeriod.isNull()).isTrue();
		// an explicit acknowledgement places it
		UUID placed = id(call(HttpMethod.POST, url, t.admin(), with(probe, "acknowledgeUnavailable", true), 201));
		assertThat(get(url, t.admin())).hasSize(1);
		// a false flag is the same as none
		assertThat(failure(HttpMethod.POST, url, t.admin(), with(lessonBody(t.class1B(), t.maths(), 2, t.p(1), null, t.t1()), "acknowledgeUnavailable", false), 409))
			.isEqualTo("timetable.teacher_unavailable");
		// changing the room of the lesson that was acknowledged stays quiet (the teacher is already there)
		call(HttpMethod.PUT, url + "/" + placed, t.admin(), with(probe, "roomId", t.room2()), 200);
		assertThat(call(HttpMethod.POST, url + "/check", t.admin(), with(with(probe, "roomId", t.room2()), "entryId", placed), 200).get("unavailable")).isEmpty();
		// moving a lesson onto an unavailable slot is refused, and moving it with the acknowledgement works
		UUID free = lesson(t, version, t.class1B(), t.english(), 3, t.p(1), null, t.t1());
		Map<String, Object> move = lessonBody(t.class1B(), t.english(), 2, t.p(3), null, t.t1());
		assertThat(failure(HttpMethod.PUT, url + "/" + free, t.admin(), move, 409)).isEqualTo("timetable.teacher_unavailable");
		assertThat(call(HttpMethod.PUT, url + "/" + free, t.admin(), with(move, "acknowledgeUnavailable", true), 200).get("weekday").asInt()).isEqualTo(2);
		// a clash still wins over the warning
		assertThat(failure(HttpMethod.POST, url, t.admin(), with(lessonBody(t.class1A(), t.maths(), 1, t.p(2), null, t.t2()), "acknowledgeUnavailable", true), 409))
			.isEqualTo("timetable.clash_class");
		// access: another school's administrator cannot see the version, a teacher cannot manage it
		assertThat(statusOf(HttpMethod.POST, url + "/check", t.otherAdmin(), probe)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, url, t.teacher1(), probe)).isEqualTo(403);
	}

	@Test
	void aPublishedVersionIsNotBuiltOnAndACopyStartsTheNextDraft() throws Exception {
		Tt t = tt("entries-copy");
		clockAt(MONDAY);
		UUID v1 = published(t, "2027-01-11");
		String url = entries(t, v1);
		assertThat(failure(HttpMethod.POST, url, t.admin(), lessonBody(t.class1B(), t.maths(), 2, t.p(1), null), 409)).isEqualTo("timetable.version_not_draft");
		UUID entry = UUID.fromString(get(url, t.admin()).get(0).get("id").asString());
		assertThat(failure(HttpMethod.PUT, url + "/" + entry, t.admin(), lessonBody(t.class1A(), t.maths(), 2, t.p(1), null), 409)).isEqualTo("timetable.version_not_draft");
		assertThat(failure(HttpMethod.DELETE, url + "/" + entry, t.admin(), null, 409)).isEqualTo("timetable.version_not_draft");
		assertThat(failure(HttpMethod.PATCH, t.base() + "/versions/" + v1, t.admin(), Map.of("name", "Renamed"), 409)).isEqualTo("timetable.version_not_draft");
		assertThat(failure(HttpMethod.DELETE, t.base() + "/versions/" + v1, t.admin(), null, 409)).isEqualTo("timetable.version_not_draft");
		// the copy: a DRAFT with the same lesson and its teacher, the next number of the year, the original untouched
		JsonNode copy = call(HttpMethod.POST, t.base() + "/versions/" + v1 + "/copy", t.admin(), Map.of("name", "Term 2"), 201);
		assertThat(copy.get("status").asString()).isEqualTo("DRAFT");
		assertThat(copy.get("versionNo").asInt()).isEqualTo(2);
		assertThat(copy.get("entryCount").asInt()).isEqualTo(1);
		assertThat(copy.hasNonNull("effectiveFrom")).isFalse();
		UUID v2 = id(copy);
		JsonNode copied = get(entries(t, v2), t.admin()).get(0);
		assertThat(copied.get("id").asString()).isNotEqualTo(entry.toString());
		assertThat(copied.get("teachers").get(0).get("teacherId").asString()).isEqualTo(t.t1().toString());
		// the copy is edited freely: the same slot is occupied there, free in the next
		assertThat(failure(HttpMethod.POST, entries(t, v2), t.admin(), lessonBody(t.class1A(), t.english(), 1, t.p(1), null), 409)).isEqualTo("timetable.clash_class");
		lesson(t, v2, t.class1B(), t.english(), 1, t.p(1), null);
		assertThat(get(url, t.admin())).hasSize(1);
		assertThat(get(t.base() + "/versions", t.admin()).findValuesAsString("name")).containsExactly("Term 2", "Term");
		// the unnamed copy
		assertThat(call(HttpMethod.POST, t.base() + "/versions/" + v1 + "/copy", t.admin(), null, 201).get("name").asString()).isEqualTo("Term (copy)");
		// a draft is renamed and deleted with its lessons
		assertThat(call(HttpMethod.PATCH, t.base() + "/versions/" + v2, t.admin(), Map.of("name", "Second term"), 200).get("name").asString()).isEqualTo("Second term");
		call(HttpMethod.DELETE, t.base() + "/versions/" + v2, t.admin(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from timetable_entries where timetable_version_id = ?", Integer.class, v2)).isZero();
	}

	@Test
	void theCoverageComparesPlacedPeriodsWithTheRequirements() throws Exception {
		Tt t = tt("entries-coverage");
		call(HttpMethod.PUT, t.base() + "/requirements", t.admin(), Map.of("classId", t.class1A(), "subjectId", t.maths(), "periodsPerWeek", 3, "maxPerDay", 1), 200);
		call(HttpMethod.PUT, t.base() + "/requirements", t.admin(),
				Map.of("classId", t.class1A(), "subjectId", t.english(), "periodsPerWeek", 2, "needsDouble", true), 200);
		call(HttpMethod.PUT, t.base() + "/requirements", t.admin(), Map.of("classId", t.class1A(), "subjectId", t.science(), "periodsPerWeek", 1), 200);
		UUID version = draft(t, "Term 1");
		// maths: two on Monday (one more than the day allows) of three; english: two on different days (no double); science: none
		lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), null, t.t1());
		lesson(t, version, t.class1A(), t.maths(), 1, t.p(2), null);
		lesson(t, version, t.class1A(), t.english(), 2, t.p(1), null, t.t1());
		lesson(t, version, t.class1A(), t.english(), 3, t.p(1), null, t.t1());
		JsonNode coverage = get(t.base() + "/versions/" + version + "/coverage?classId=" + t.class1A(), t.admin());
		assertThat(coverage).hasSize(1);
		JsonNode a = coverage.get(0);
		assertThat(a.get("className").asString()).isEqualTo("1A");
		assertThat(a.get("complete").asBoolean()).isFalse();
		assertThat(a.get("lessonsWithoutTeacher").asInt()).isEqualTo(1);
		JsonNode maths = row(a, t.maths());
		assertThat(maths.get("required").asInt()).isEqualTo(3);
		assertThat(maths.get("placed").asInt()).isEqualTo(2);
		assertThat(maths.get("status").asString()).isEqualTo("SHORT");
		assertThat(maths.get("overMaxPerDay").asBoolean()).isTrue();
		assertThat(maths.get("busiestDay").asInt()).isEqualTo(2);
		JsonNode english = row(a, t.english());
		assertThat(english.get("status").asString()).isEqualTo("COMPLETE");
		assertThat(english.get("doubleMissing").asBoolean()).isTrue();
		assertThat(row(a, t.science()).get("status").asString()).isEqualTo("SHORT");
		// fix everything: a third maths period on another day, the english in two consecutive periods, science, a teacher for each lesson
		lesson(t, version, t.class1A(), t.science(), 4, t.p(1), null, t.t2());
		lesson(t, version, t.class1A(), t.maths(), 2, t.p(3), null, t.t1());
		JsonNode before = lessons(version, t);
		for (JsonNode entry : before) {
			if (entry.get("teachers").isEmpty()) {
				call(HttpMethod.PUT, entries(t, version) + "/" + entry.get("id").asString(), t.admin(),
						lessonBody(t.class1A(), t.maths(), entry.get("weekday").asInt(), UUID.fromString(entry.get("periodId").asString()), null, t.t1()), 200);
			}
		}
		// english moves from Wednesday P1 to Tuesday P2 (next to its Tuesday P1)
		UUID wednesday = null;
		for (JsonNode entry : lessons(version, t)) {
			if (entry.get("weekday").asInt() == 3) {
				wednesday = UUID.fromString(entry.get("id").asString());
			}
		}
		call(HttpMethod.PUT, entries(t, version) + "/" + wednesday, t.admin(), lessonBody(t.class1A(), t.english(), 2, t.p(2), null, t.t1()), 200);
		// maths on Monday P2 moves to Wednesday: the daily limit of one holds
		JsonNode healed = get(t.base() + "/versions/" + version + "/coverage", t.admin()).get(0);
		JsonNode mathsRow = row(healed, t.maths());
		assertThat(mathsRow.get("placed").asInt()).isEqualTo(3);
		assertThat(mathsRow.get("overMaxPerDay").asBoolean()).isTrue();
		assertThat(row(healed, t.english()).get("doubleMissing").asBoolean()).isFalse();
		assertThat(healed.get("complete").asBoolean()).isFalse();
		// a subject without a requirement is EXTRA
		lesson(t, version, t.class1B(), t.maths(), 5, t.p(1), null, t.t2());
		JsonNode all = get(t.base() + "/versions/" + version + "/coverage", t.admin());
		assertThat(all).hasSize(2);
		JsonNode b = all.get(1);
		assertThat(b.get("className").asString()).isEqualTo("1B");
		assertThat(row(b, t.maths()).get("status").asString()).isEqualTo("EXTRA");
		assertThat(row(b, t.maths()).get("required").asInt()).isZero();
	}

	private JsonNode lessons(UUID version, Tt t) throws Exception {
		return get(entries(t, version), t.admin());
	}

	private static JsonNode row(JsonNode coverage, UUID subject) {
		for (JsonNode row : coverage.get("subjects")) {
			if (row.get("subjectId").asString().equals(subject.toString())) {
				return row;
			}
		}
		throw new AssertionError("no row for " + subject);
	}

	@Test
	void aVersionNumberIsPerAcademicYearAndTheBellScheduleMustBeUsable() throws Exception {
		Tt t = tt("entries-versions");
		UUID v1 = draft(t, "One");
		UUID v2 = draft(t, "Two");
		assertThat(get(t.base() + "/versions/" + v1, t.admin()).get("versionNo").asInt()).isEqualTo(1);
		assertThat(get(t.base() + "/versions/" + v2, t.admin()).get("versionNo").asInt()).isEqualTo(2);
		UUID nextYear = UUID.randomUUID();
		this.jdbc.update("insert into academic_years (id, school_id, name, starts_on, ends_on) values (?, ?, 'Next', date '2027-09-01', date '2028-07-31')",
				nextYear, t.schoolId());
		JsonNode other = call(HttpMethod.POST, t.base() + "/versions", t.admin(), Map.of("name", "Next", "academicYearId", nextYear, "bellScheduleId", t.schedule()), 201);
		assertThat(other.get("versionNo").asInt()).isEqualTo(1);
		// another school's bell schedule or academic year, an archived schedule
		assertThat(failure(HttpMethod.POST, t.base() + "/versions", t.admin(), Map.of("name", "x", "academicYearId", t.year(), "bellScheduleId", UUID.randomUUID()), 400))
			.isEqualTo("timetable.bell_schedule_invalid");
		assertThat(failure(HttpMethod.POST, t.base() + "/versions", t.admin(), Map.of("name", "x", "academicYearId", UUID.randomUUID(), "bellScheduleId", t.schedule()), 400))
			.isEqualTo("timetable.academic_year_invalid");
		call(HttpMethod.PATCH, t.base() + "/bell-schedules/" + t.schedule(), t.admin(), Map.of("status", "ARCHIVED"), 200);
		assertThat(failure(HttpMethod.POST, t.base() + "/versions", t.admin(), Map.of("name", "x", "academicYearId", t.year(), "bellScheduleId", t.schedule()), 400))
			.isEqualTo("timetable.bell_schedule_invalid");
		assertThat(get(t.base() + "/versions?status=DRAFT", t.admin())).hasSize(3);
		assertThat(get(t.base() + "/versions?academicYearId=" + nextYear, t.admin())).hasSize(1);
		assertThat(failure(HttpMethod.GET, t.base() + "/versions/" + UUID.randomUUID(), t.admin(), null, 404)).isEqualTo("timetable.version_not_found");
		// another school's version is not found in this one
		UUID alien = draftIn(t.otherSchool(), t.otherAdmin());
		assertThat(failure(HttpMethod.GET, t.base() + "/versions/" + alien, t.admin(), null, 404)).isEqualTo("timetable.version_not_found");
	}

	/** A draft in another school (its own timetable switched on). */
	private UUID draftIn(UUID school, com.nemaz.school.support.Persona admin) throws Exception {
		subscribe(school);
		this.configuration.setFeatureOverride("timetable", com.nemaz.school.tenancy.SettingScope.school(school), true, null,
				this.personas.platformAdmin().userId());
		String base = "/api/v1/schools/" + school + "/timetable";
		UUID schedule = id(call(HttpMethod.POST, base + "/bell-schedules", admin, Map.of("name", "S", "periods", List.of(period(1, "LESSON", "08:00", "09:00"))), 201));
		UUID year = this.personas.currentYear(school);
		return id(call(HttpMethod.POST, base + "/versions", admin, Map.of("name", "Alien", "academicYearId", year, "bellScheduleId", schedule), 201));
	}

}
