package com.nemaz.school.timetable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Publishing: effective dates, superseding, school-local time, and the notification to the teachers. */
@IntegrationTest
class TimetablePublishTest extends TimetableTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	TransactionTemplate transactions;

	private String publish(Tt t, UUID version) {
		return t.base() + "/versions/" + version + "/publish";
	}

	private String week(Tt t, String date) {
		return "/api/v1/schools/" + t.schoolId() + "/classes/" + t.class1A() + "/timetable?date=" + date;
	}

	@Test
	void publishingNeedsLessonsAndADateInTheSchoolsToday() throws Exception {
		Tt t = tt("publish-rules");
		clockAt(MONDAY);
		UUID version = draft(t, "Term 1");
		assertThat(failure(HttpMethod.POST, publish(t, version), t.admin(), Map.of("effectiveFrom", "2027-01-11"), 409)).isEqualTo("timetable.version_empty");
		lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), null, t.t1());
		assertThat(failure(HttpMethod.POST, publish(t, version), t.admin(), Map.of("effectiveFrom", "2027-01-03"), 409)).isEqualTo("timetable.effective_in_past");
		assertThat(failure(HttpMethod.POST, publish(t, version), t.admin(), Map.of("effectiveFrom", "2027-08-01"), 409)).isEqualTo("timetable.effective_outside_year");
		call(HttpMethod.POST, publish(t, version), t.admin(), Map.of(), 400);
		// near the end of the school's day the school is already in the next day: 21:30 UTC is 00:30 the day after in Addis Ababa
		clockAt(Instant.parse("2027-01-04T21:30:00Z"));
		assertThat(failure(HttpMethod.POST, publish(t, version), t.admin(), Map.of("effectiveFrom", "2027-01-04"), 409)).isEqualTo("timetable.effective_in_past");
		JsonNode published = call(HttpMethod.POST, publish(t, version), t.admin(), Map.of("effectiveFrom", "2027-01-05"), 200);
		assertThat(published.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(published.get("effectiveFrom").asString()).isEqualTo("2027-01-05");
		// it applies until the end of the academic year
		assertThat(published.get("effectiveTo").asString()).isEqualTo("2027-07-31");
		assertThat(published.get("publishedAt").asString()).startsWith("2027-01-04T21:3");
		assertThat(this.jdbc.queryForObject("select published_by from timetable_versions where id = ?", UUID.class, version)).isEqualTo(t.admin().userId());
		// and it cannot be published twice
		assertThat(failure(HttpMethod.POST, publish(t, version), t.admin(), Map.of("effectiveFrom", "2027-01-06"), 409)).isEqualTo("timetable.version_not_draft");
	}

	@Test
	void aNewVersionSupersedesTheOldOneFromItsEffectiveDateAndTheDayBeforeBelongsToTheOld() throws Exception {
		Tt t = tt("publish-supersede");
		clockAt(MONDAY);
		// v1: maths on Tuesday and Wednesday P1; effective Monday 11 January
		UUID v1 = draft(t, "Term 1");
		lesson(t, v1, t.class1A(), t.maths(), 2, t.p(1), null, t.t1());
		lesson(t, v1, t.class1A(), t.maths(), 3, t.p(1), null, t.t1());
		publish(t, v1, "2027-01-11");
		// v2 is a copy whose Wednesday lesson is English; effective Wednesday 3 February
		UUID v2 = id(call(HttpMethod.POST, t.base() + "/versions/" + v1 + "/copy", t.admin(), Map.of("name", "Term 1b"), 201));
		UUID wednesday = null;
		for (JsonNode entry : get(t.base() + "/versions/" + v2 + "/entries?weekday=3", t.admin())) {
			wednesday = UUID.fromString(entry.get("id").asString());
		}
		call(HttpMethod.PUT, t.base() + "/versions/" + v2 + "/entries/" + wednesday, t.admin(),
				lessonBody(t.class1A(), t.english(), 3, t.p(1), null, t.t2()), 200);
		// not earlier than, nor on the day of, the version it replaces
		assertThat(failure(HttpMethod.POST, publish(t, v2), t.admin(), Map.of("effectiveFrom", "2027-01-11"), 409)).isEqualTo("timetable.effective_date_conflict");
		assertThat(failure(HttpMethod.POST, publish(t, v2), t.admin(), Map.of("effectiveFrom", "2027-01-05"), 409)).isEqualTo("timetable.effective_date_conflict");
		JsonNode second = publish(t, v2, "2027-02-03");
		assertThat(second.get("status").asString()).isEqualTo("PUBLISHED");
		JsonNode first = get(t.base() + "/versions/" + v1, t.admin());
		assertThat(first.get("status").asString()).isEqualTo("SUPERSEDED");
		assertThat(first.get("effectiveFrom").asString()).isEqualTo("2027-01-11");
		assertThat(first.get("effectiveTo").asString()).isEqualTo("2027-02-02");
		assertThat(this.jdbc.queryForObject("select count(*) from timetable_versions where status = 'PUBLISHED' and school_id = ?", Integer.class, t.schoolId()))
			.isEqualTo(1);
		// before v1 starts: nothing (Tuesday 5 and Wednesday 6 January)
		assertThat(summary(get(week(t, "2027-01-05"), t.teacher1()))).isEmpty();
		// the week of 11 January: v1
		assertThat(summary(get(week(t, "2027-01-11"), t.teacher1()))).containsExactly("2027-01-12 Maths SCHEDULED", "2027-01-13 Maths SCHEDULED");
		// the week of the change: Tuesday 2 February is still v1, Wednesday 3 February is v2 (on its first day)
		JsonNode changeover = get(week(t, "2027-02-03"), t.teacher1());
		assertThat(summary(changeover)).containsExactly("2027-02-02 Maths SCHEDULED", "2027-02-03 English SCHEDULED");
		assertThat(lessons(changeover).get(0).get("versionId").asString()).isEqualTo(v1.toString());
		assertThat(lessons(changeover).get(1).get("versionId").asString()).isEqualTo(v2.toString());
		// afterwards: v2 for every later week
		assertThat(summary(get(week(t, "2027-02-10"), t.teacher1()))).containsExactly("2027-02-09 Maths SCHEDULED", "2027-02-10 English SCHEDULED");
		// the last day of the academic year is the end of it
		assertThat(summary(get(week(t, "2027-07-28"), t.teacher1()))).containsExactly("2027-07-27 Maths SCHEDULED", "2027-07-28 English SCHEDULED");
		assertThat(summary(get(week(t, "2027-08-02"), t.teacher1()))).isEmpty();
		// the lesson ids are stable per date
		assertThat(lessons(changeover).get(1).get("id").asString()).isEqualTo(lessons(changeover).get(1).get("entryId").asString() + "@2027-02-03");
	}

	@Test
	void aDraftIsNeverReadByAnyoneButItsBuilders() throws Exception {
		Tt t = tt("publish-draft");
		clockAt(MONDAY);
		UUID version = draft(t, "Term 1");
		lesson(t, version, t.class1A(), t.maths(), 2, t.p(1), null, t.t1());
		for (var reader : List.of(t.admin(), t.teacher1(), t.studentA1(), t.gA1())) {
			assertThat(lessons(get(week(t, "2027-01-05"), reader))).as(reader.name()).isEmpty();
		}
		assertThat(lessons(get("/api/v1/schools/" + t.schoolId() + "/timetable/my?from=2027-01-04&to=2027-02-14", t.teacher1()))).isEmpty();
		assertThat(statusOf(HttpMethod.GET, t.base() + "/versions/" + version, t.teacher1(), null)).isEqualTo(403);
	}

	@Test
	void lessonsAreInTheSchoolsLocalTimeWholeYear() throws Exception {
		Tt t = tt("publish-zone-school");
		clockAt(MONDAY);
		// the school is in Addis Ababa (UTC+3, no daylight saving): 08:00 is 05:00 UTC all year
		UUID v1 = draft(t, "Term 1");
		lesson(t, v1, t.class1A(), t.maths(), 1, t.p(1), null, t.t1());
		publish(t, v1, "2027-01-11");
		for (String[] day : new String[][] { { "2027-01-11", "2027-01-11T05:00:00Z" }, { "2027-03-29", "2027-03-29T05:00:00Z" },
				{ "2027-06-14", "2027-06-14T05:00:00Z" } }) {
			JsonNode lesson = lessons(get(week(t, day[0]), t.teacher1())).get(0);
			assertThat(lesson.get("date").asString()).isEqualTo(day[0]);
			assertThat(lesson.get("timeZone").asString()).isEqualTo("Africa/Addis_Ababa");
			assertThat(lesson.get("startsAt").asString()).isEqualTo("08:00:00");
			assertThat(lesson.get("startAt").asString()).isEqualTo(day[1]);
			assertThat(lesson.get("endAt").asString()).isEqualTo(day[1].replace("05:00", "05:45"));
		}
	}

	@Test
	void aCampusWithItsOwnZoneKeepsTheWallClockAcrossADaylightSavingChange() throws Exception {
		Tt t = tt("publish-zone-campus");
		clockAt(MONDAY);
		// Berlin: UTC+1, and UTC+2 from Sunday 28 March 2027; the lesson stays at 08:00 on the wall, the instant moves
		UUID campus = UUID.randomUUID();
		this.jdbc.update("insert into campuses (id, school_id, name, code, timezone) values (?, ?, 'Berlin', 'B', 'Europe/Berlin')", campus, t.schoolId());
		this.jdbc.update("update classes set campus_id = ? where id = ?", campus, t.class1B());
		UUID berlin = id(call(HttpMethod.POST, t.base() + "/versions", t.admin(),
				Map.of("name", "Berlin", "academicYearId", t.year(), "bellScheduleId", t.schedule(), "campusId", campus), 201));
		// class 1A is not on the campus, 1B is
		assertThat(failure(HttpMethod.POST, t.base() + "/versions/" + berlin + "/entries", t.admin(), lessonBody(t.class1A(), t.maths(), 1, t.p(1), null), 400))
			.isEqualTo("timetable.class_invalid");
		lesson(t, berlin, t.class1B(), t.maths(), 1, t.p(1), null, t.t2());
		// today is the campus's today: 23:30 UTC is already the next day in Berlin
		clockAt(Instant.parse("2027-01-04T23:30:00Z"));
		assertThat(failure(HttpMethod.POST, publish(t, berlin), t.admin(), Map.of("effectiveFrom", "2027-01-04"), 409)).isEqualTo("timetable.effective_in_past");
		clockAt(MONDAY);
		publish(t, berlin, "2027-01-11");
		String b = "/api/v1/schools/" + t.schoolId() + "/classes/" + t.class1B() + "/timetable?date=";
		JsonNode winter = lessons(get(b + "2027-03-22", t.teacher2())).get(0);
		assertThat(winter.get("timeZone").asString()).isEqualTo("Europe/Berlin");
		assertThat(winter.get("startsAt").asString()).isEqualTo("08:00:00");
		assertThat(winter.get("startAt").asString()).isEqualTo("2027-03-22T07:00:00Z");
		JsonNode summer = lessons(get(b + "2027-03-29", t.teacher2())).get(0);
		assertThat(summer.get("startsAt").asString()).isEqualTo("08:00:00");
		assertThat(summer.get("startAt").asString()).isEqualTo("2027-03-29T06:00:00Z");
		assertThat(summer.get("endAt").asString()).isEqualTo("2027-03-29T06:45:00Z");
	}

	@Test
	void aSchoolWideTimetableAndCampusTimetablesOfOneYearDoNotMix() throws Exception {
		Tt t = tt("publish-scope");
		clockAt(MONDAY);
		published(t, "2027-01-11");
		UUID campus = UUID.randomUUID();
		this.jdbc.update("insert into campuses (id, school_id, name, code) values (?, ?, 'North', 'N')", campus, t.schoolId());
		this.jdbc.update("update classes set campus_id = ? where id = ?", campus, t.class1B());
		UUID north = id(call(HttpMethod.POST, t.base() + "/versions", t.admin(),
				Map.of("name", "North", "academicYearId", t.year(), "bellScheduleId", t.schedule(), "campusId", campus), 201));
		lesson(t, north, t.class1B(), t.maths(), 2, t.p(1), null, t.t2());
		assertThat(failure(HttpMethod.POST, publish(t, north), t.admin(), Map.of("effectiveFrom", "2027-02-01"), 409)).isEqualTo("timetable.campus_scope_conflict");
	}

	@Test
	void publishingTellsTheTeachersOfTheVersionGenericallyAndOnce() throws Exception {
		Tt t = tt("publish-notify");
		clockAt(MONDAY);
		UUID version = draft(t, "SECRET-NAME Term");
		lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), null, t.t1());
		lesson(t, version, t.class1B(), t.english(), 1, t.p(1), null, t.t2(), t.t3());
		// a teacher who has left is not told, a lesson without a teacher tells nobody
		lesson(t, version, t.class1B(), t.science(), 2, t.p(1), null);
		this.jdbc.update("update school_staff set status = 'FORMER', ended_on = current_date where user_id = ? and school_id = ?", t.t3(), t.schoolId());
		publish(t, version, "2027-01-11");
		settle(t.schoolId(), version);
		awaitInbox(t.t1(), "TIMETABLE_PUBLISHED", 1);
		awaitInbox(t.t2(), "TIMETABLE_PUBLISHED", 1);
		for (UUID nobody : List.of(t.t3(), t.a1(), t.b1(), t.gA1().userId(), t.gB1().userId(), t.admin().userId())) {
			assertThat(inbox(nobody, "TIMETABLE_PUBLISHED")).as(nobody.toString()).isEmpty();
		}
		JsonNode note = inbox(t.t1(), "TIMETABLE_PUBLISHED").get(0);
		assertThat(note.get("title").asString()).isEqualTo("A new timetable was published");
		String text = note.get("title").asString() + note.get("body").asString() + note.get("data").asString();
		assertThat(text).contains("/timetable").doesNotContain("SECRET-NAME", "Maths", "1A", "English", "Abel");
		assertThat(note.get("body").asString()).contains(this.jdbc.queryForObject("select name from schools where id = ?", String.class, t.schoolId()));
		// the same event delivered again tells nobody again
		this.transactions.executeWithoutResult((status) -> this.publisher.publishEvent(new TimetablePublished(version, t.schoolId())));
		settle(t.schoolId(), version);
		assertThat(inbox(t.t1(), "TIMETABLE_PUBLISHED")).hasSize(1);
		// the audit entry holds ids, the date and a count: no names
		Map<String, Object> audit = this.jdbc.queryForMap("select metadata::text as metadata, school_id from audit_logs where action = 'timetable.publish' and target_id = ?", version);
		assertThat(audit.get("school_id")).isEqualTo(t.schoolId());
		assertThat(audit.get("metadata").toString()).contains("2027-01-11").contains("\"lessons\": 3").doesNotContain("SECRET-NAME");
	}

}
