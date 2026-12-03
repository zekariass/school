package com.nemaz.school.lessonplans;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lesson text is plain text and stays in the module's own tables: writing, refusing, submitting, reviewing, revising, listing and
 * deleting a plan or a format copies no title, content, comment or format name into audit rows, stored events, notifications or
 * the application log. A class of its own, with its own marker.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class LessonPlanNoTextLeakTest extends LessonPlanTestSupport {

	private static final String MARK = "M39-LEAK";

	@Test
	void theTextOfAPlanIsNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		World w = world("m39-leak");
		this.settings.set("lesson_plans.notify_on_review", SettingScope.school(w.school()), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		Map<String, Object> content = complete("objectives", MARK + "-OBJECTIVES", "reflection", MARK + "-REFLECTION", "activities",
				List.of(body("description", MARK + "-ACTIVITY", "minutes", 10)));
		UUID plan = planId(createPlan(w, w.lead(), daily(w, MONDAY, "title", MARK + "-TITLE", "content", content)));
		String url = w.plans() + "/" + plan;
		// refused requests: too long, a wrong shape, an unknown section
		call(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body("objectives", MARK + "-LONG".repeat(800))), 400);
		call(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body("objectives", body("x", MARK + "-SHAPE"))), 400);
		call(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body(MARK + "-KEY", "x")), 400);
		perform(HttpMethod.PATCH, url, w.lead(), body("version", MARK + "-NOT-A-NUMBER", "title", MARK + "-BAD-BODY"));
		call(HttpMethod.POST, url + "/submit", w.lead(), null, 200);
		review(w, w.admin(), plan, 1, "CHANGES_REQUESTED", MARK + "-COMMENT", 200);
		int version = plan(w, w.lead(), plan).get("version").asInt();
		call(HttpMethod.PATCH, url, w.lead(), body("version", version, "title", MARK + "-RETITLED", "content", content), 200);
		call(HttpMethod.GET, url + "/revisions/1", w.admin(), null, 200);
		call(HttpMethod.GET, w.plans(), w.admin(), null, 200);
		UUID gone = planId(createPlan(w, w.lead(), daily(w, MONDAY, "title", MARK + "-GONE", "content", content)));
		call(HttpMethod.DELETE, w.plans() + "/" + gone, w.lead(), null, 204);
		call(HttpMethod.POST, w.base() + "/lesson-plan-templates", w.admin(), body("code", "LEAK_FORMAT", "planLevel", "DAILY", "name",
				body("en", MARK + "-FORMAT"), "fields", List.of(body("key", "a", "type", "TEXT", "label", body("en", MARK + "-LABEL")))), 201);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, w.school());
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'lesson_plan.%'", Integer.class,
				w.school())).isGreaterThanOrEqualTo(6);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(String.join("\n", events)).doesNotContain(MARK);
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, w.school());
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the text does exist where it belongs
		assertThat(this.jdbc.queryForObject("select title from lesson_plans where id = ?", String.class, plan)).startsWith(MARK);
		assertThat(this.jdbc.queryForObject("select comment from lesson_plan_reviews where lesson_plan_id = ?", String.class, plan)).startsWith(MARK);
	}

}
