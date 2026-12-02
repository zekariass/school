package com.nemaz.school.timetable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The annual academic plan (M37b): publishing makes one all-day calendar event per item through the calendar's own port (once, a
 * retry changes nothing), an edited item moves its event, unpublishing removes the events, the events are visible by the calendar's
 * own rules and cannot be changed through the calendar, dates are the school's (or campus's) own, the notification happens only
 * when the plan asked for it, and every rule of the plan is checked. The academic year of the school is 2026-09-01 to 2027-07-31,
 * its zone Africa/Addis_Ababa (UTC+3).
 */
@IntegrationTest
class AcademicPlanTest extends TimetableTestSupport {

	private static final String WINDOW = "/api/v1/calendar?from=2026-12-01T00:00:00Z&to=2027-03-01T00:00:00Z&sources=EVENT";

	private String plans(Tt t) {
		return t.base() + "/academic-plans";
	}

	private static Map<String, Object> item(String type, String title, String from, String to) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("itemType", type);
		body.put("title", title);
		body.put("startsOn", from);
		body.put("endsOn", to);
		return body;
	}

	private UUID newPlan(Tt t, String name, boolean notify) throws Exception {
		return id(call(HttpMethod.POST, plans(t), t.admin(), Map.of("name", name, "academicYearId", t.year(), "notifyOnPublish", notify), 201).get("plan"));
	}

	private UUID addItem(Tt t, UUID plan, Map<String, Object> body) throws Exception {
		return id(call(HttpMethod.POST, plans(t) + "/" + plan + "/items", t.admin(), body, 201));
	}

	private JsonNode plan(Tt t, UUID plan) throws Exception {
		return get(plans(t) + "/" + plan, t.admin());
	}

	private JsonNode publishPlan(Tt t, UUID plan) throws Exception {
		return call(HttpMethod.POST, plans(t) + "/" + plan + "/publish", t.admin(), null, 200);
	}

	private Map<String, UUID> eventIds(JsonNode detail) {
		Map<String, UUID> ids = new LinkedHashMap<>();
		detail.get("items").forEach((i) -> {
			if (i.hasNonNull("eventId")) {
				ids.put(i.get("title").asString(), UUID.fromString(i.get("eventId").asString()));
			}
		});
		return ids;
	}

	private int liveEvents(Tt t) {
		return this.jdbc.queryForObject("select count(*) from events where school_id = ? and managed_by = 'ACADEMIC_PLAN' and deleted_at is null", Integer.class,
				t.schoolId());
	}

	private List<String> titles(JsonNode page) {
		List<String> out = new ArrayList<>();
		page.get("items").forEach((i) -> out.add(i.get("title").asString()));
		return out;
	}

	/** A published plan with a term start, an exam window and a holiday. */
	private UUID threeItemPlan(Tt t, boolean notify) throws Exception {
		UUID plan = newPlan(t, "Year 2026/27", notify);
		addItem(t, plan, item("TERM_START", "Second term starts", "2027-01-11", "2027-01-11"));
		addItem(t, plan, item("EXAM_WINDOW", "Mid-term exams", "2027-02-01", "2027-02-05"));
		addItem(t, plan, item("HOLIDAY", "Winter break", "2026-12-24", "2027-01-02"));
		return plan;
	}

	@Test
	void publishingMakesOneAllDayEventPerItemInTheSchoolsZoneAndARetryChangesNothing() throws Exception {
		Tt t = tt("plan-publish");
		UUID plan = threeItemPlan(t, false);
		// a draft is not in the calendar
		assertThat(liveEvents(t)).isZero();
		assertThat(titles(get(WINDOW, t.gA1()))).isEmpty();
		JsonNode published = publishPlan(t, plan);
		assertThat(published.get("plan").get("status").asString()).isEqualTo("PUBLISHED");
		Map<String, UUID> events = eventIds(published);
		assertThat(events).hasSize(3);
		assertThat(liveEvents(t)).isEqualTo(3);
		// the exam window: an all-day EXAM event on dates in the school's zone, stored as the instants of the first and the day after the last
		Map<String, Object> exam = this.jdbc.queryForMap("""
				select scope_type, event_type, all_day, start_date::text as start_date, end_date::text as end_date, timezone, start_at, end_at,
				       status, created_by, managed_by from events where id = ?""", events.get("Mid-term exams"));
		assertThat(exam.get("scope_type")).isEqualTo("SCHOOL");
		assertThat(exam.get("event_type")).isEqualTo("EXAM");
		assertThat(exam.get("all_day")).isEqualTo(true);
		assertThat(exam.get("start_date")).isEqualTo("2027-02-01");
		assertThat(exam.get("end_date")).isEqualTo("2027-02-05");
		assertThat(exam.get("timezone")).isEqualTo("Africa/Addis_Ababa");
		assertThat(exam.get("created_by")).isEqualTo(t.admin().userId());
		assertThat(this.jdbc.queryForObject("select to_char(start_at at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI') from events where id = ?", String.class,
				events.get("Mid-term exams"))).isEqualTo("2027-01-31T21:00");
		assertThat(this.jdbc.queryForObject("select to_char(end_at at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI') from events where id = ?", String.class,
				events.get("Mid-term exams"))).isEqualTo("2027-02-05T21:00");
		assertThat(this.jdbc.queryForObject("select event_type from events where id = ?", String.class, events.get("Winter break"))).isEqualTo("OTHER");
		assertThat(this.jdbc.queryForObject("select event_type from events where id = ?", String.class, events.get("Second term starts"))).isEqualTo("SCHOOL_EVENT");
		// a retry (and a third call) reconciles and changes nothing: the same events, not rewritten, not duplicated
		Map<UUID, Integer> versions = new LinkedHashMap<>();
		events.values().forEach((id) -> versions.put(id, this.jdbc.queryForObject("select version from events where id = ?", Integer.class, id)));
		for (int i = 0; i < 2; i++) {
			JsonNode again = publishPlan(t, plan);
			assertThat(eventIds(again)).isEqualTo(events);
		}
		assertThat(liveEvents(t)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select count(*) from events where school_id = ?", Integer.class, t.schoolId())).isEqualTo(3);
		versions.forEach((id, v) -> assertThat(this.jdbc.queryForObject("select version from events where id = ?", Integer.class, id)).isEqualTo(v));
		// the calendar shows the plan's events as all-day items with the school's dates and zone
		JsonNode items = get(WINDOW, t.gA1()).get("items");
		JsonNode examItem = null;
		for (JsonNode i : items) {
			if (i.get("title").asString().equals("Mid-term exams")) {
				examItem = i;
			}
		}
		assertThat(examItem).isNotNull();
		assertThat(examItem.get("source").asString()).isEqualTo("EVENT");
		assertThat(examItem.get("kind").asString()).isEqualTo("EXAM");
		assertThat(examItem.get("allDay").asBoolean()).isTrue();
		assertThat(examItem.get("startDate").asString()).isEqualTo("2027-02-01");
		assertThat(examItem.get("endDate").asString()).isEqualTo("2027-02-05");
		assertThat(examItem.get("timeZone").asString()).isEqualTo("Africa/Addis_Ababa");
	}

	@Test
	void theCalendarShowsThePlanToTheSchoolsPeopleByItsOwnRulesAndToNobodyElse() throws Exception {
		Tt t = tt("plan-visible");
		publishPlan(t, threeItemPlan(t, false));
		List<String> all = List.of("Winter break", "Second term starts", "Mid-term exams");
		for (Persona seen : List.of(t.gA1(), t.gB1(), t.studentA1(), t.studentB1(), t.teacher1(), t.teacher3(), t.admin())) {
			assertThat(titles(get(WINDOW, seen))).as(seen.name()).containsExactlyInAnyOrderElementsOf(all);
		}
		// custody-restricted, revoked and pending links, strangers and another school's administrator see nothing of it
		for (Persona none : List.of(t.gRestricted(), t.gRevoked(), t.gPending(), t.outsider(), t.otherAdmin())) {
			assertThat(titles(get(WINDOW, none))).as(none.name()).isEmpty();
		}
		// narrowed to a child, a guardian still sees the school's events
		assertThat(titles(get(WINDOW + "&studentId=" + t.a1(), t.gA1()))).containsExactlyInAnyOrderElementsOf(all);
	}

	@Test
	void anEditedItemMovesItsEventAndAddingOrRemovingAnItemFollowsWhileThePlanIsPublished() throws Exception {
		Tt t = tt("plan-edit");
		UUID plan = threeItemPlan(t, false);
		JsonNode before = plan(t, plan);
		UUID examItem = null;
		for (JsonNode i : before.get("items")) {
			if (i.get("title").asString().equals("Mid-term exams")) {
				examItem = id(i);
			}
		}
		// edits of a draft touch no event
		call(HttpMethod.PUT, plans(t) + "/" + plan + "/items/" + examItem, t.admin(), item("EXAM_WINDOW", "Mid-term exams (draft)", "2027-02-01", "2027-02-05"), 200);
		assertThat(liveEvents(t)).isZero();
		publishPlan(t, plan);
		UUID event = eventIds(plan(t, plan)).get("Mid-term exams (draft)");
		int version = this.jdbc.queryForObject("select version from events where id = ?", Integer.class, event);
		// moving the item moves the same event
		Map<String, Object> moved = item("EXAM_WINDOW", "Mid-term exams", "2027-02-08", "2027-02-12");
		moved.put("description", "Bring a pencil");
		JsonNode replaced = call(HttpMethod.PUT, plans(t) + "/" + plan + "/items/" + examItem, t.admin(), moved, 200);
		assertThat(replaced.get("eventId").asString()).isEqualTo(event.toString());
		Map<String, Object> row = this.jdbc.queryForMap("select title, description, start_date::text as s, end_date::text as e, version from events where id = ?", event);
		assertThat(row.get("title")).isEqualTo("Mid-term exams");
		assertThat(row.get("description")).isEqualTo("Bring a pencil");
		assertThat(row.get("s")).isEqualTo("2027-02-08");
		assertThat(row.get("e")).isEqualTo("2027-02-12");
		assertThat((Integer) row.get("version")).isGreaterThan(version);
		assertThat(liveEvents(t)).isEqualTo(3);
		// the same item again writes nothing
		int after = (Integer) row.get("version");
		call(HttpMethod.PUT, plans(t) + "/" + plan + "/items/" + examItem, t.admin(), moved, 200);
		assertThat(this.jdbc.queryForObject("select version from events where id = ?", Integer.class, event)).isEqualTo(after);
		JsonNode seen = get(WINDOW, t.gA1());
		assertThat(titles(seen)).contains("Mid-term exams");
		for (JsonNode i : seen.get("items")) {
			if (i.get("title").asString().equals("Mid-term exams")) {
				assertThat(i.get("startDate").asString()).isEqualTo("2027-02-08");
			}
		}
		// adding an item to a published plan makes its event at once; removing one removes it
		UUID extra = addItem(t, plan, item("ACTIVITY", "Sports day", "2027-02-20", "2027-02-20"));
		assertThat(liveEvents(t)).isEqualTo(4);
		assertThat(titles(get(WINDOW, t.studentA1()))).contains("Sports day");
		call(HttpMethod.DELETE, plans(t) + "/" + plan + "/items/" + extra, t.admin(), null, 204);
		assertThat(liveEvents(t)).isEqualTo(3);
		assertThat(titles(get(WINDOW, t.studentA1()))).doesNotContain("Sports day");
		// the item moving from a school to a grade-level event keeps one event
		UUID grade = UUID.randomUUID();
		this.jdbc.update("insert into grade_levels (id, school_id, name, code, sequence) values (?, ?, 'Grade 1', '1', 1)", grade, t.schoolId());
		Map<String, Object> gradeItem = item("EXAM_WINDOW", "Mid-term exams", "2027-02-08", "2027-02-12");
		gradeItem.put("gradeLevelId", grade);
		call(HttpMethod.PUT, plans(t) + "/" + plan + "/items/" + examItem, t.admin(), gradeItem, 200);
		assertThat(this.jdbc.queryForObject("select scope_type from events where id = ?", String.class, event)).isEqualTo("GRADE_LEVEL");
		assertThat(liveEvents(t)).isEqualTo(3);
	}

	@Test
	void unpublishingRemovesTheEventsAndPublishingAgainMakesNewOnes() throws Exception {
		Tt t = tt("plan-unpublish");
		UUID plan = threeItemPlan(t, false);
		Map<String, UUID> first = eventIds(publishPlan(t, plan));
		JsonNode draft = call(HttpMethod.POST, plans(t) + "/" + plan + "/unpublish", t.admin(), null, 200);
		assertThat(draft.get("plan").get("status").asString()).isEqualTo("DRAFT");
		assertThat(!draft.get("plan").hasNonNull("publishedAt")).isTrue();
		assertThat(eventIds(draft)).isEmpty();
		assertThat(liveEvents(t)).isZero();
		assertThat(titles(get(WINDOW, t.gA1()))).isEmpty();
		first.values().forEach((id) -> assertThat(this.jdbc.queryForObject("select deleted_at is not null from events where id = ?", Boolean.class, id)).isTrue());
		// unpublishing a draft is a no-op; the removed events are not reachable through the calendar's API
		call(HttpMethod.POST, plans(t) + "/" + plan + "/unpublish", t.admin(), null, 200);
		assertThat(statusOf(HttpMethod.GET, "/api/v1/events/" + first.get("Winter break"), t.admin(), null)).isEqualTo(404);
		// a draft can be edited and deleted; published again, new events
		Map<String, UUID> second = eventIds(publishPlan(t, plan));
		assertThat(second).hasSize(3);
		assertThat(second.values()).doesNotContainAnyElementsOf(first.values());
		assertThat(liveEvents(t)).isEqualTo(3);
		assertThat(titles(get(WINDOW, t.gA1()))).hasSize(3);
	}

	@Test
	void anEventOfThePlanCannotBeChangedCancelledOrDeletedThroughTheCalendar() throws Exception {
		Tt t = tt("plan-managed");
		UUID plan = threeItemPlan(t, false);
		Map<String, UUID> events = eventIds(publishPlan(t, plan));
		UUID event = events.get("Mid-term exams");
		String url = "/api/v1/events/" + event;
		assertThat(failure(HttpMethod.PATCH, url, t.admin(), Map.of("title", "Changed"), 409)).isEqualTo("event.managed_elsewhere");
		assertThat(failure(HttpMethod.POST, url + "/cancel", t.admin(), Map.of(), 409)).isEqualTo("event.managed_elsewhere");
		assertThat(failure(HttpMethod.DELETE, url, t.admin(), null, 409)).isEqualTo("event.managed_elsewhere");
		// a person without rights over school events still gets the ordinary refusal
		assertThat(statusOf(HttpMethod.PATCH, url, t.teacher1(), Map.of("title", "Changed"))).isEqualTo(403);
		// the view tells clients not to offer the buttons
		JsonNode view = get(url, t.admin());
		assertThat(view.get("title").asString()).isEqualTo("Mid-term exams");
		assertThat(view.get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(view.get("capabilities").get("canCancel").asBoolean()).isFalse();
		assertThat(view.get("capabilities").get("canDelete").asBoolean()).isFalse();
		assertThat(this.jdbc.queryForObject("select title from events where id = ?", String.class, event)).isEqualTo("Mid-term exams");
	}

	@Test
	void aCampusPlanKeepsItsDatesInTheCampusZoneAcrossTheDaylightSavingChange() throws Exception {
		Tt t = tt("plan-campus");
		UUID campus = UUID.randomUUID();
		this.jdbc.update("insert into campuses (id, school_id, name, code, timezone) values (?, ?, 'Berlin', 'B', 'Europe/Berlin')", campus, t.schoolId());
		UUID plan = id(call(HttpMethod.POST, plans(t), t.admin(), Map.of("name", "Berlin 2026/27", "academicYearId", t.year(), "campusId", campus), 201).get("plan"));
		// 2027-03-28 is the day Europe/Berlin moves to summer time: a 23-hour day
		addItem(t, plan, item("ACTIVITY", "Spring fair", "2027-03-28", "2027-03-28"));
		UUID event = eventIds(publishPlan(t, plan)).get("Spring fair");
		Map<String, Object> row = this.jdbc.queryForMap("select scope_type, campus_id, timezone, start_date::text as s, end_date::text as e from events where id = ?", event);
		assertThat(row.get("scope_type")).isEqualTo("CAMPUS");
		assertThat(row.get("campus_id")).isEqualTo(campus);
		assertThat(row.get("timezone")).isEqualTo("Europe/Berlin");
		assertThat(row.get("s")).isEqualTo("2027-03-28");
		assertThat(row.get("e")).isEqualTo("2027-03-28");
		assertThat(this.jdbc.queryForObject("select to_char(start_at at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI') from events where id = ?", String.class, event))
			.isEqualTo("2027-03-27T23:00");
		assertThat(this.jdbc.queryForObject("select to_char(end_at at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI') from events where id = ?", String.class, event))
			.isEqualTo("2027-03-28T22:00");
		// a grade-level item belongs in the whole school's plan
		UUID grade = UUID.randomUUID();
		this.jdbc.update("insert into grade_levels (id, school_id, name, code, sequence) values (?, ?, 'Grade 1', '1', 1)", grade, t.schoolId());
		Map<String, Object> gradeItem = item("ACTIVITY", "Grade trip", "2027-03-29", "2027-03-29");
		gradeItem.put("gradeLevelId", grade);
		assertThat(failure(HttpMethod.POST, plans(t) + "/" + plan + "/items", t.admin(), gradeItem, 400)).isEqualTo("academic_plan.grade_level_campus_conflict");
		// a school-wide plan of the same year may be published beside the campus plan, but not a second one for the same campus
		UUID schoolPlan = newPlan(t, "School 2026/27", false);
		addItem(t, schoolPlan, item("TERM_START", "Term starts", "2026-09-07", "2026-09-07"));
		publishPlan(t, schoolPlan);
		UUID second = id(call(HttpMethod.POST, plans(t), t.admin(), Map.of("name", "Berlin again", "academicYearId", t.year(), "campusId", campus), 201).get("plan"));
		addItem(t, second, item("ACTIVITY", "Fair again", "2027-03-30", "2027-03-30"));
		assertThat(failure(HttpMethod.POST, plans(t) + "/" + second + "/publish", t.admin(), null, 409)).isEqualTo("academic_plan.already_published");
		assertThat(plan(t, second).get("plan").get("status").asString()).isEqualTo("DRAFT");
	}

	@Test
	void theFirstPublicationNotifiesTheSchoolOnlyWhenThePlanAskedForItAndCarriesTheSchoolsNameOnly() throws Exception {
		Tt t = tt("plan-notify");
		UUID plan = threeItemPlan(t, true);
		publishPlan(t, plan);
		awaitInbox(t.gA1().userId(), "ACADEMIC_PLAN_PUBLISHED", 1);
		awaitInbox(t.teacher1().userId(), "ACADEMIC_PLAN_PUBLISHED", 1);
		settle(t.schoolId(), plan);
		for (Persona told : List.of(t.gA1(), t.gB1(), t.teacher1(), t.teacher2(), t.teacher3())) {
			assertThat(inbox(told.userId(), "ACADEMIC_PLAN_PUBLISHED")).as(told.name()).hasSize(1);
		}
		String schoolName = this.jdbc.queryForObject("select name from schools where id = ?", String.class, t.schoolId());
		JsonNode note = inbox(t.gA1().userId(), "ACADEMIC_PLAN_PUBLISHED").getFirst();
		assertThat(note.get("body").asString()).contains(schoolName).doesNotContain("Mid-term").doesNotContain("Winter").doesNotContain("Second term");
		assertThat(note.get("title").asString()).doesNotContain("Mid-term");
		assertThat(note.get("data").asString()).doesNotContain("Mid-term").contains("/calendar");
		// not the publisher, not students, not links that do not count
		for (Persona quiet : List.of(t.admin(), t.studentA1(), t.studentB1(), t.gRestricted(), t.gRevoked(), t.gPending(), t.outsider(), t.otherAdmin())) {
			assertThat(inbox(quiet.userId(), "ACADEMIC_PLAN_PUBLISHED")).as(quiet.name()).isEmpty();
		}
		// a retry, and a publication after unpublishing, tell nobody again
		publishPlan(t, plan);
		call(HttpMethod.POST, plans(t) + "/" + plan + "/unpublish", t.admin(), null, 200);
		publishPlan(t, plan);
		settle(t.schoolId(), plan);
		assertThat(inbox(t.gA1().userId(), "ACADEMIC_PLAN_PUBLISHED")).hasSize(1);
		// a plan that did not ask tells nobody
		Tt quietSchool = tt("plan-quiet");
		UUID quiet = threeItemPlan(quietSchool, false);
		publishPlan(quietSchool, quiet);
		// no event was published at all for it
		assertThat(this.jdbc.queryForObject("""
				select count(*) from event_publication where event_type like '%AcademicPlanPublished'
				  and position(?::text in serialized_event::text) > 0""", Integer.class, quiet.toString())).isZero();
		NotificationFanoutSupport.awaitFanout(this.jdbc, quietSchool.schoolId(), "ACADEMIC_PLAN%");
		assertThat(inbox(quietSchool.gA1().userId(), "ACADEMIC_PLAN_PUBLISHED")).isEmpty();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and type_code = 'ACADEMIC_PLAN_PUBLISHED'", Integer.class,
				quietSchool.schoolId())).isZero();
		// the setting can be changed before the first publication
		UUID late = newPlan(quietSchool, "Late", false);
		addItem(quietSchool, late, item("ACTIVITY", "Open day", "2027-03-01", "2027-03-01"));
		JsonNode changed = call(HttpMethod.PATCH, plans(quietSchool) + "/" + late, quietSchool.admin(), Map.of("notifyOnPublish", true, "name", "Late plan"), 200);
		assertThat(changed.get("plan").get("notifyOnPublish").asBoolean()).isTrue();
		assertThat(changed.get("plan").get("name").asString()).isEqualTo("Late plan");
	}

	@Test
	void theRulesOfAPlanAndItsItemsAreChecked() throws Exception {
		Tt t = tt("plan-rules");
		String plans = plans(t);
		// create: the year and the campus must be the school's
		assertThat(failure(HttpMethod.POST, plans, t.admin(), Map.of("name", "X", "academicYearId", UUID.randomUUID()), 400)).isEqualTo("timetable.academic_year_invalid");
		assertThat(failure(HttpMethod.POST, plans, t.admin(), Map.of("name", "X", "academicYearId", t.year(), "campusId", UUID.randomUUID()), 400))
			.isEqualTo("timetable.campus_invalid");
		assertThat(statusOf(HttpMethod.POST, plans, t.admin(), Map.of("name", " ", "academicYearId", t.year()))).isEqualTo(400);
		UUID plan = newPlan(t, "Rules", false);
		String items = plans + "/" + plan + "/items";
		// an empty plan is not published
		assertThat(failure(HttpMethod.POST, plans + "/" + plan + "/publish", t.admin(), null, 409)).isEqualTo("academic_plan.empty");
		// dates: order, one-day types, inside the academic year, at most a year
		assertThat(failure(HttpMethod.POST, items, t.admin(), item("ACTIVITY", "Backwards", "2027-02-05", "2027-02-01"), 400)).isEqualTo("academic_plan.item_dates_invalid");
		assertThat(failure(HttpMethod.POST, items, t.admin(), item("TERM_START", "Long start", "2027-02-01", "2027-02-02"), 400)).isEqualTo("academic_plan.item_dates_invalid");
		assertThat(failure(HttpMethod.POST, items, t.admin(), item("DEADLINE", "Long deadline", "2027-02-01", "2027-02-02"), 400)).isEqualTo("academic_plan.item_dates_invalid");
		assertThat(failure(HttpMethod.POST, items, t.admin(), item("ACTIVITY", "Before", "2026-08-31", "2026-09-02"), 400)).isEqualTo("academic_plan.item_outside_year");
		assertThat(failure(HttpMethod.POST, items, t.admin(), item("ACTIVITY", "After", "2027-07-30", "2027-08-01"), 400)).isEqualTo("academic_plan.item_outside_year");
		Map<String, Object> blank = item("ACTIVITY", "Blank", "2027-02-01", "2027-02-01");
		blank.put("title", "\u0007 \u0008");
		assertThat(failure(HttpMethod.POST, items, t.admin(), blank, 400)).isEqualTo("academic_plan.title_required");
		assertThat(statusOf(HttpMethod.POST, items, t.admin(), item("NOT_A_TYPE", "Bad type", "2027-02-01", "2027-02-01"))).isEqualTo(400);
		// the whole year as one item is fine (365 days), and a period of another year or school, a grade of another school, are not
		call(HttpMethod.POST, items, t.admin(), item("ACTIVITY", "Whole year", "2026-09-01", "2027-07-31"), 201);
		Map<String, Object> foreignPeriod = item("ACTIVITY", "Foreign term", "2027-02-01", "2027-02-01");
		foreignPeriod.put("academicPeriodId", UUID.randomUUID());
		assertThat(failure(HttpMethod.POST, items, t.admin(), foreignPeriod, 400)).isEqualTo("academic_plan.academic_period_invalid");
		UUID period = UUID.randomUUID();
		this.jdbc.update("insert into academic_periods (id, academic_year_id, school_id, name, period_type, sequence, starts_on, ends_on) values (?, ?, ?, 'Term 2', 'TERM', 2, date '2027-01-11', date '2027-04-30')",
				period, t.year(), t.schoolId());
		Map<String, Object> inTerm = item("EXAM_WINDOW", "Term 2 exams", "2027-04-19", "2027-04-23");
		inTerm.put("academicPeriodId", period);
		JsonNode created = call(HttpMethod.POST, items, t.admin(), inTerm, 201);
		assertThat(created.get("academicPeriodId").asString()).isEqualTo(period.toString());
		assertThat(!created.hasNonNull("eventId")).isTrue();
		UUID otherGrade = UUID.randomUUID();
		this.jdbc.update("insert into grade_levels (id, school_id, name, code, sequence) values (?, ?, 'Grade 9', '9', 1)", otherGrade, t.otherSchool());
		Map<String, Object> foreignGrade = item("ACTIVITY", "Foreign grade", "2027-02-01", "2027-02-01");
		foreignGrade.put("gradeLevelId", otherGrade);
		assertThat(failure(HttpMethod.POST, items, t.admin(), foreignGrade, 400)).isEqualTo("academic_plan.grade_level_invalid");
		// unknown plan or item, and another school's plan under this school's address
		assertThat(failure(HttpMethod.GET, plans + "/" + UUID.randomUUID(), t.admin(), null, 404)).isEqualTo("academic_plan.not_found");
		assertThat(failure(HttpMethod.PUT, items + "/" + UUID.randomUUID(), t.admin(), item("ACTIVITY", "Nope", "2027-02-01", "2027-02-01"), 404))
			.isEqualTo("academic_plan.item_not_found");
		Tt other = tt("plan-rules-other");
		UUID otherPlan = newPlan(other, "Theirs", false);
		assertThat(failure(HttpMethod.GET, plans + "/" + otherPlan, t.admin(), null, 404)).isEqualTo("academic_plan.not_found");
		assertThat(failure(HttpMethod.POST, plans + "/" + otherPlan + "/publish", t.admin(), null, 404)).isEqualTo("academic_plan.not_found");
		assertThat(failure(HttpMethod.GET, plans(other) + "/" + plan, other.admin(), null, 404)).isEqualTo("academic_plan.not_found");
		// the year's other plans are listed, newest first, by status
		UUID second = newPlan(t, "Second", false);
		assertThat(get(plans, t.admin()).size()).isEqualTo(2);
		assertThat(get(plans + "?status=DRAFT&academicYearId=" + t.year(), t.admin()).size()).isEqualTo(2);
		assertThat(get(plans + "?status=PUBLISHED", t.admin()).size()).isZero();
		// only a draft is deleted
		call(HttpMethod.DELETE, plans + "/" + second, t.admin(), null, 204);
		assertThat(failure(HttpMethod.GET, plans + "/" + second, t.admin(), null, 404)).isEqualTo("academic_plan.not_found");
		publishPlan(t, plan);
		assertThat(failure(HttpMethod.DELETE, plans + "/" + plan, t.admin(), null, 409)).isEqualTo("academic_plan.not_draft");
	}

	@Test
	void anArchivedPlanIsFrozenAndKeepsItsEventsAndOnePublishedPlanPerYear() throws Exception {
		Tt t = tt("plan-archive");
		UUID plan = threeItemPlan(t, false);
		Map<String, UUID> events = eventIds(publishPlan(t, plan));
		// one published plan per school and year: a second school-wide plan waits
		UUID second = newPlan(t, "Second", false);
		addItem(t, second, item("ACTIVITY", "Open day", "2027-03-01", "2027-03-01"));
		assertThat(failure(HttpMethod.POST, plans(t) + "/" + second + "/publish", t.admin(), null, 409)).isEqualTo("academic_plan.already_published");
		JsonNode archived = call(HttpMethod.POST, plans(t) + "/" + plan + "/archive", t.admin(), null, 200);
		assertThat(archived.get("plan").get("status").asString()).isEqualTo("ARCHIVED");
		call(HttpMethod.POST, plans(t) + "/" + plan + "/archive", t.admin(), null, 200);
		// its events stay in the calendar, and it can no longer change
		assertThat(liveEvents(t)).isEqualTo(3);
		assertThat(eventIds(plan(t, plan))).isEqualTo(events);
		String items = plans(t) + "/" + plan + "/items";
		assertThat(failure(HttpMethod.POST, items, t.admin(), item("ACTIVITY", "Late", "2027-03-02", "2027-03-02"), 409)).isEqualTo("academic_plan.archived");
		UUID anItem = id(plan(t, plan).get("items").get(0));
		assertThat(failure(HttpMethod.PUT, items + "/" + anItem, t.admin(), item("ACTIVITY", "Late", "2027-03-02", "2027-03-02"), 409)).isEqualTo("academic_plan.archived");
		assertThat(failure(HttpMethod.DELETE, items + "/" + anItem, t.admin(), null, 409)).isEqualTo("academic_plan.archived");
		assertThat(failure(HttpMethod.PATCH, plans(t) + "/" + plan, t.admin(), Map.of("name", "Renamed"), 409)).isEqualTo("academic_plan.archived");
		assertThat(failure(HttpMethod.POST, plans(t) + "/" + plan + "/unpublish", t.admin(), null, 409)).isEqualTo("academic_plan.archived");
		assertThat(failure(HttpMethod.POST, plans(t) + "/" + plan + "/publish", t.admin(), null, 409)).isEqualTo("academic_plan.archived");
		assertThat(failure(HttpMethod.DELETE, plans(t) + "/" + plan, t.admin(), null, 409)).isEqualTo("academic_plan.not_draft");
		// the year's published slot is free again: the second plan publishes
		publishPlan(t, second);
		assertThat(liveEvents(t)).isEqualTo(4);
	}

	@Test
	void publishingNeedsTheSchoolsCalendarAndLeavesTheDraftAloneWhenItIsOff() throws Exception {
		Tt t = tt("plan-calendar-off");
		UUID plan = threeItemPlan(t, false);
		this.configuration.setFeatureOverride("calendar", SettingScope.school(t.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.POST, plans(t) + "/" + plan + "/publish", t.admin(), null, 403)).isEqualTo("calendar.feature_disabled");
		JsonNode draft = plan(t, plan);
		assertThat(draft.get("plan").get("status").asString()).isEqualTo("DRAFT");
		assertThat(eventIds(draft)).isEmpty();
		assertThat(liveEvents(t)).isZero();
		this.configuration.setFeatureOverride("calendar", SettingScope.school(t.schoolId()), true, null, this.personas.platformAdmin().userId());
		publishPlan(t, plan);
		assertThat(liveEvents(t)).isEqualTo(3);
	}

	@Test
	void onlyManagersOfAnEnabledTimetableUseThePlan() throws Exception {
		Tt t = tt("plan-access");
		UUID plan = threeItemPlan(t, false);
		String url = plans(t) + "/" + plan;
		for (Persona denied : List.of(t.teacher1(), t.studentA1())) {
			assertThat(statusOf(HttpMethod.GET, url, denied, null)).as(denied.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.POST, url + "/publish", denied, null)).as(denied.name()).isEqualTo(403);
		}
		for (Persona hidden : List.of(t.gA1(), t.outsider(), t.otherAdmin())) {
			assertThat(statusOf(HttpMethod.GET, url, hidden, null)).as(hidden.name()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.POST, url + "/publish", hidden, null)).as(hidden.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.GET, url, null, null)).isEqualTo(401);
		// a school without the timetable: the flag answers after the permission
		this.configuration.setFeatureOverride("timetable", SettingScope.school(t.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.GET, url, t.admin(), null, 403)).isEqualTo("timetable.feature_disabled");
		assertThat(failure(HttpMethod.POST, url + "/publish", t.admin(), null, 403)).isEqualTo("timetable.feature_disabled");
		assertThat(liveEvents(t)).isZero();
	}

}
