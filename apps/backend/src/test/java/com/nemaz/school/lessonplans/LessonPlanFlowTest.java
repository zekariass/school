package com.nemaz.school.lessonplans;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writing, submitting, reviewing and revising a plan; the chain; the week made from the published timetable; objectives and
 * library links; the notice to the author.
 */
@IntegrationTest
class LessonPlanFlowTest extends LessonPlanTestSupport {

	@Test
	void aDraftIsValidatedAgainstItsTemplateAndMayBeSavedPartlyFilled() throws Exception {
		World w = world("lp-content");
		JsonNode created = createPlan(w, w.lead(), daily(w, MONDAY, "content", body("objectives", "  Compare fractions  ", "homework", "   ")));
		UUID plan = planId(created);
		assertThat(created.get("plan").get("status").asString()).isEqualTo("DRAFT");
		assertThat(created.get("template").get("code").asString()).isEqualTo("SAMPLE_DAILY");
		assertThat(created.get("template").get("sample").asBoolean()).isTrue();
		assertThat(created.get("content").get("objectives").asString()).isEqualTo("Compare fractions");
		assertThat(created.get("content").has("homework")).as("an empty section is not stored").isFalse();

		JsonNode missing = call(HttpMethod.POST, w.plans() + "/" + plan + "/submit", w.lead(), null, 422);
		assertThat(missing.get("code").asString()).isEqualTo("lesson_plan.required_fields_missing");
		assertThat(missing.get("fields").toString()).contains("lesson_content", "activities", "assessment").doesNotContain("objectives", "homework");

		String url = w.plans() + "/" + plan;
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body("nothing_like_it", "x")), 400))
			.isEqualTo("lesson_plan.content_unknown_field");
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body("objectives", List.of("x"))), 400))
			.isEqualTo("lesson_plan.content_invalid");
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body("objectives", "a".repeat(4001))), 400))
			.isEqualTo("lesson_plan.content_too_long");
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", body("activities", "not a list")), 400))
			.isEqualTo("lesson_plan.content_invalid");
		for (Object minutes : List.of(0, 601, "ten", 2.5)) {
			assertThat(failure(HttpMethod.PATCH, url, w.lead(),
					body("version", 0, "content", body("activities", List.of(body("description", "x", "minutes", minutes)))), 400))
				.isEqualTo("lesson_plan.content_invalid");
		}
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 7, "title", "x"), 409)).isEqualTo("lesson_plan.version_conflict");
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 0, "title", "  "), 400)).isEqualTo("lesson_plan.title_required");
		JsonNode same = call(HttpMethod.PATCH, url, w.lead(), body("version", 0, "title", "Fractions"), 200);
		assertThat(same.get("version").asInt()).as("nothing changed, nothing written").isZero();
		JsonNode changed = call(HttpMethod.PATCH, url, w.lead(), body("version", 0, "content", complete()), 200);
		assertThat(changed.get("version").asInt()).isEqualTo(1);
		assertThat(changed.get("plan").get("revision").asInt()).as("a draft that was never submitted stays revision 1").isEqualTo(1);
		assertThat(changed.get("content").get("activities").get(1).get("minutes").asInt()).isEqualTo(20);
	}

	@Test
	void theDatesAndTheChainFitTheLevel() throws Exception {
		World w = world("lp-chain");
		Map<String, Object> annual = body("planLevel", "ANNUAL", "classId", w.class1A(), "subjectId", w.maths(), "title", "Year");
		UUID year = planId(createPlan(w, w.lead(), annual));
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), body("planLevel", "TERM", "classId", w.class1A(), "subjectId", w.maths(), "title", "T"), 400))
			.isEqualTo("lesson_plan.dates_invalid");
		UUID term = planId(createPlan(w, w.lead(), body("planLevel", "TERM", "classId", w.class1A(), "subjectId", w.maths(), "title", "Term",
				"academicPeriodId", w.term(), "parentPlanId", year)));
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), body("planLevel", "WEEKLY", "classId", w.class1A(), "subjectId", w.maths(),
				"title", "W", "weekStart", "2027-01-05"), 400)).isEqualTo("lesson_plan.week_start_invalid");
		UUID week = planId(createPlan(w, w.lead(), body("planLevel", "WEEKLY", "classId", w.class1A(), "subjectId", w.maths(), "title", "Week",
				"weekStart", MONDAY, "parentPlanId", term)));
		JsonNode day = createPlan(w, w.lead(), daily(w, MONDAY, "parentPlanId", week));
		assertThat(day.get("plan").get("parentPlanId").asString()).isEqualTo(week.toString());

		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, MONDAY, "parentPlanId", term), 400))
			.as("two levels up").isEqualTo("lesson_plan.parent_invalid");
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, "2027-09-01"), 400)).isEqualTo("lesson_plan.outside_year");
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, MONDAY, "weekStart", MONDAY), 400)).isEqualTo("lesson_plan.dates_invalid");
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, MONDAY, "academicPeriodId", Ids.newId()), 400))
			.isEqualTo("lesson_plan.period_invalid");
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, MONDAY, "subjectId", Ids.newId()), 400)).isEqualTo("lesson_plan.subject_invalid");
		assertThat(failure(HttpMethod.POST, w.plans(), w.lead(), daily(w, MONDAY, "classId", Ids.newId()), 400)).isEqualTo("lesson_plan.class_invalid");
		// another teacher's plan is not a parent
		assertThat(failure(HttpMethod.POST, w.plans(), w.english(),
				body("planLevel", "DAILY", "classId", w.class1A(), "subjectId", w.englishSubject(), "title", "E", "planDate", MONDAY, "parentPlanId", week), 400))
			.isEqualTo("lesson_plan.parent_invalid");

		// a school may delete a term: the term plan stays, without it
		call(HttpMethod.DELETE, w.base() + "/academic-years/" + w.year() + "/periods/" + w.term(), w.admin(), null, 204);
		assertThat(this.jdbc.queryForObject("select academic_period_id from lesson_plans where id = ?", UUID.class, term)).isNull();
		// deleting a never-submitted parent leaves the child without one
		call(HttpMethod.DELETE, w.plans() + "/" + week, w.lead(), null, 204);
		assertThat(plan(w, w.lead(), planId(day)).get("plan").has("parentPlanId")
				&& !plan(w, w.lead(), planId(day)).get("plan").get("parentPlanId").isNull()).isFalse();
	}

	@Test
	void onlyTheTeacherOfTheClassAndSubjectWritesAPlan() throws Exception {
		World w = world("lp-teacher");
		assertThat(failure(HttpMethod.POST, w.plans(), w.assistant(), daily(w, MONDAY), 403)).isEqualTo("lesson_plan.not_teacher");
		assertThat(failure(HttpMethod.POST, w.plans(), w.head(), daily(w, MONDAY), 403)).isEqualTo("lesson_plan.not_teacher");
		assertThat(failure(HttpMethod.POST, w.plans(), w.admin(), daily(w, MONDAY), 403)).isEqualTo("lesson_plan.not_teacher");
		assertThat(failure(HttpMethod.POST, w.plans(), w.english(), daily(w, MONDAY), 403)).as("not their subject").isEqualTo("lesson_plan.not_teacher");
		assertThat(failure(HttpMethod.POST, w.plans(), w.other(), daily(w, MONDAY), 403)).as("not their class").isEqualTo("lesson_plan.not_teacher");
		createPlan(w, w.english(), daily(w, MONDAY, "subjectId", w.englishSubject()));
		createPlan(w, w.lead(), daily(w, MONDAY));
	}

	@Test
	void submitReviewAndReviseKeepEverySubmissionAsItWas() throws Exception {
		World w = world("lp-review");
		UUID plan = draft(w);
		String url = w.plans() + "/" + plan;
		assertThat(failure(HttpMethod.POST, url + "/review", w.admin(), body("revision", 1, "decision", "APPROVED"), 409))
			.isEqualTo("lesson_plan.not_submitted");
		JsonNode submitted = call(HttpMethod.POST, url + "/submit", w.lead(), null, 200);
		assertThat(submitted.get("plan").get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(submitted.get("revisions")).hasSize(1);
		assertThat(failure(HttpMethod.POST, url + "/submit", w.lead(), null, 409)).isEqualTo("lesson_plan.not_draft");
		assertThat(failure(HttpMethod.DELETE, url, w.lead(), null, 409)).isEqualTo("lesson_plan.has_history");

		assertThat(failure(HttpMethod.POST, url + "/review", w.admin(), body("revision", 2, "decision", "APPROVED"), 409))
			.isEqualTo("lesson_plan.revision_changed");
		assertThat(failure(HttpMethod.POST, url + "/review", w.admin(), body("revision", 1, "decision", "CHANGES_REQUESTED", "comment", " "), 400))
			.isEqualTo("lesson_plan.comment_required");
		JsonNode asked = review(w, w.admin(), plan, 1, "CHANGES_REQUESTED", "Add an example", 200);
		assertThat(asked.get("plan").get("status").asString()).isEqualTo("CHANGES_REQUESTED");
		assertThat(asked.get("reviews").get(0).get("comment").asString()).isEqualTo("Add an example");
		assertThat(failure(HttpMethod.POST, url + "/submit", w.lead(), null, 409)).as("unchanged").isEqualTo("lesson_plan.not_draft");

		int version = asked.get("version").asInt();
		JsonNode revised = call(HttpMethod.PATCH, url, w.lead(), body("version", version, "content", complete("objectives", "With an example")), 200);
		assertThat(revised.get("plan").get("status").asString()).isEqualTo("DRAFT");
		assertThat(revised.get("plan").get("revision").asInt()).isEqualTo(2);
		call(HttpMethod.POST, url + "/submit", w.lead(), null, 200);
		JsonNode approved = review(w, w.admin(), plan, 2, "APPROVED", null, 200);
		assertThat(approved.get("plan").get("status").asString()).isEqualTo("APPROVED");
		assertThat(approved.get("plan").get("approvedAt").isNull()).isFalse();

		// an edit after the approval starts revision 3; what was approved stays exactly as it was
		JsonNode reopened = call(HttpMethod.PATCH, url, w.lead(), body("version", approved.get("version").asInt(), "title", "Fractions again"), 200);
		assertThat(reopened.get("plan").get("revision").asInt()).isEqualTo(3);
		assertThat(reopened.get("plan").get("status").asString()).isEqualTo("DRAFT");
		JsonNode first = call(HttpMethod.GET, url + "/revisions/1", w.lead(), null, 200);
		assertThat(first.get("content").get("objectives").asString()).isEqualTo("Compare fractions");
		JsonNode second = call(HttpMethod.GET, url + "/revisions/2", w.admin(), null, 200);
		assertThat(second.get("title").asString()).isEqualTo("Fractions");
		assertThat(second.get("content").get("objectives").asString()).isEqualTo("With an example");
		assertThat(failure(HttpMethod.GET, url + "/revisions/3", w.lead(), null, 404)).isEqualTo("lesson_plan.revision_not_found");
		assertThat(plan(w, w.lead(), plan).get("reviews")).hasSize(2);

		JsonNode archived = call(HttpMethod.POST, url + "/archive", w.lead(), null, 200);
		assertThat(archived.get("plan").get("status").asString()).isEqualTo("ARCHIVED");
		assertThat(archived.get("actions").get("canEdit").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", archived.get("version").asInt(), "title", "x"), 409))
			.isEqualTo("lesson_plan.archived");
		assertThat(failure(HttpMethod.POST, url + "/submit", w.lead(), null, 409)).isEqualTo("lesson_plan.archived");

		List<String> actions = this.jdbc.queryForList("select action from audit_logs where target_id = ? order by occurred_at", String.class, plan);
		assertThat(actions).contains("lesson_plan.create", "lesson_plan.submit", "lesson_plan.review", "lesson_plan.update", "lesson_plan.archive");
	}

	@Test
	void theWeekIsMadeFromThePublishedTimetableOnce() throws Exception {
		World w = world("lp-week");
		assertThat(call(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", MONDAY), 200).get("lessons").asInt())
			.as("no published timetable yet").isZero();
		List<UUID> entries = publishedTimetable(w);
		UUID weekly = planId(createPlan(w, w.lead(), body("planLevel", "WEEKLY", "classId", w.class1A(), "subjectId", w.maths(), "title", "Week",
				"weekStart", MONDAY)));

		assertThat(failure(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", "2027-01-06"), 400))
			.isEqualTo("lesson_plan.week_start_invalid");
		JsonNode made = call(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", MONDAY), 200);
		assertThat(made.get("lessons").asInt()).isEqualTo(2);
		assertThat(made.get("alreadyPlanned").asInt()).isZero();
		List<String> rows = new ArrayList<>();
		made.get("created").forEach((p) -> {
			assertThat(p.get("planLevel").asString()).isEqualTo("DAILY");
			assertThat(p.get("status").asString()).isEqualTo("DRAFT");
			assertThat(p.get("title").asString()).isEqualTo("Maths · 1A");
			assertThat(p.get("parentPlanId").asString()).isEqualTo(weekly.toString());
			assertThat(p.get("academicPeriodId").asString()).isEqualTo(w.term().toString());
			rows.add(p.get("planDate").asString() + " " + p.get("timetableEntryId").asString());
		});
		assertThat(rows).containsExactlyInAnyOrder(MONDAY + " " + entries.get(0), "2027-01-06 " + entries.get(1));

		JsonNode again = call(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", MONDAY), 200);
		assertThat(again.get("created")).isEmpty();
		assertThat(again.get("alreadyPlanned").asInt()).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select count(*) from lesson_plans where school_id = ? and timetable_entry_id is not null", Integer.class,
				w.school())).isEqualTo(2);

		// the co-teacher of the Wednesday lesson leads nothing and gets nothing
		assertThat(call(HttpMethod.POST, w.plans() + "/week", w.english(), body("weekStart", MONDAY), 200).get("lessons").asInt()).isZero();
		// a cancelled lesson gets no draft; an archived plan frees its lesson
		call(HttpMethod.POST, w.base() + "/timetable/overrides", w.admin(), body("entryId", entries.get(0), "onDate", "2027-01-11", "type", "CANCELLED"), 201);
		JsonNode next = call(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", "2027-01-11"), 200);
		assertThat(next.get("lessons").asInt()).isEqualTo(1);
		assertThat(next.get("created").get(0).get("planDate").asString()).isEqualTo("2027-01-13");
		call(HttpMethod.POST, w.plans() + "/" + next.get("created").get(0).get("id").asString() + "/archive", w.lead(), null, 200);
		assertThat(call(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", "2027-01-11"), 200).get("created")).hasSize(1);

		feature(w.school(), "timetable", false);
		assertThat(failure(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", MONDAY), 409))
			.isEqualTo("lesson_plan.timetable_unavailable");
	}

	@Test
	void objectivesAreTaggedByTheAuthorThroughTheCurriculumAndKeptWithTheSubmission() throws Exception {
		World w = world("lp-objectives");
		feature(w.school(), "curriculum", true);
		UUID objective = objective(w.school());
		UUID plan = submitted(w);
		String url = w.plans() + "/" + plan + "/objectives";
		assertThat(failure(HttpMethod.PUT, url, w.admin(), body("objectiveIds", List.of(objective)), 403)).isEqualTo("lesson_plan.not_owner");
		JsonNode tags = call(HttpMethod.PUT, url, w.lead(), body("objectiveIds", List.of(objective)), 200);
		assertThat(tags.get(0).get("objective").get("id").asString()).isEqualTo(objective.toString());
		// tagging a submitted plan starts the next revision: the reviewer must see what they approve
		JsonNode detail = plan(w, w.lead(), plan);
		assertThat(detail.get("plan").get("revision").asInt()).isEqualTo(2);
		assertThat(detail.get("plan").get("status").asString()).isEqualTo("DRAFT");
		assertThat(call(HttpMethod.GET, w.plans() + "/" + plan + "/revisions/1", w.lead(), null, 200).get("objectiveIds")).isEmpty();
		call(HttpMethod.POST, w.plans() + "/" + plan + "/submit", w.lead(), null, 200);
		assertThat(call(HttpMethod.GET, w.plans() + "/" + plan + "/revisions/2", w.lead(), null, 200).get("objectiveIds").get(0).asString())
			.isEqualTo(objective.toString());
		assertThat(call(HttpMethod.GET, url, w.admin(), null, 200)).hasSize(1);
		assertThat(failure(HttpMethod.GET, url, w.other(), null, 404)).isEqualTo("lesson_plan.not_found");

		feature(w.school(), "curriculum", false);
		assertThat(call(HttpMethod.GET, url, w.lead(), null, 200)).isEmpty();
		assertThat(failure(HttpMethod.PUT, url, w.lead(), body("objectiveIds", List.of()), 403)).isEqualTo("curriculum.feature_disabled");

		// deleting a never-submitted plan takes its tags with it
		feature(w.school(), "curriculum", true);
		UUID other = draft(w);
		call(HttpMethod.PUT, w.plans() + "/" + other + "/objectives", w.lead(), body("objectiveIds", List.of(objective)), 200);
		call(HttpMethod.DELETE, w.plans() + "/" + other, w.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, other)).isZero();
	}

	@Test
	void libraryResourcesAreLinkedOnlyWhenReadableAndShownOnlyToThoseWhoMayReadThem() throws Exception {
		World w = world("lp-library");
		feature(w.school(), "library", true);
		UUID mine = resource(w.school(), w.lead().userId(), "Fraction cards");
		UUID someoneElses = resource(w.school(), w.other().userId(), "Not shared");
		UUID plan = draft(w);
		String url = w.plans() + "/" + plan + "/resources";
		assertThat(failure(HttpMethod.PUT, url, w.lead(), body("resourceIds", List.of(someoneElses)), 422)).isEqualTo("lesson_plan.resource_unavailable");
		assertThat(failure(HttpMethod.PUT, url, w.lead(), body("resourceIds", List.of(Ids.newId())), 422)).isEqualTo("lesson_plan.resource_unavailable");
		JsonNode linked = call(HttpMethod.PUT, url, w.lead(), body("resourceIds", List.of(mine, mine)), 200);
		assertThat(linked.get("resources")).hasSize(1);
		assertThat(linked.get("resources").get(0).get("title").asString()).isEqualTo("Fraction cards");
		call(HttpMethod.POST, w.plans() + "/" + plan + "/submit", w.lead(), null, 200);
		// the head of the school manages no library resource of this school's teacher draft? The administrator does: sees it
		assertThat(plan(w, w.admin(), plan).get("resources")).hasSize(1);
		// a reader of the plan who may not read the resource does not see it
		assertThat(plan(w, w.reader(), plan).get("resources")).isEmpty();
		assertThat(call(HttpMethod.GET, w.plans() + "/" + plan + "/revisions/1", w.reader(), null, 200).get("resourceIds")).isEmpty();
		feature(w.school(), "library", false);
		assertThat(plan(w, w.lead(), plan).get("resources")).isEmpty();
	}

	@Test
	void theAuthorIsToldOfAReviewOnlyWhenTheSchoolAskedForItAndNothingOfThePlanIsInTheNotice() throws Exception {
		World w = world("lp-notify");
		UUID quiet = submitted(w);
		review(w, w.admin(), quiet, 1, "APPROVED", "Well planned", 200);
		assertThat(notices(w.lead().userId())).as("the setting is off by default").isEmpty();

		this.settings.set("lesson_plans.notify_on_review", SettingScope.school(w.school()), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		UUID loud = submitted(w);
		review(w, w.admin(), loud, 1, "CHANGES_REQUESTED", "Add an example", 200);
		List<Map<String, Object>> notices = notices(w.lead().userId());
		assertThat(notices).hasSize(1);
		String text = notices.getFirst().values().toString();
		assertThat(text).contains("/lesson-plans/" + loud).doesNotContain("Fractions", "Add an example", "Maths", "CHANGES");
	}

	private List<Map<String, Object>> notices(UUID user) {
		return this.jdbc.queryForList("select title, body, data::text as data from notifications where user_id = ? and type_code = 'LESSON_PLAN_REVIEWED'", user);
	}

	/** An invented one-objective curriculum of the school's country, in force. */
	private UUID objective(UUID school) {
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) select ?, country_code, ?, 'Test system' from schools where id = ?",
				system, "LP_" + system.toString().replace("-", "").substring(14).toUpperCase(), school);
		UUID version = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status)
				values (?, ?, 'Test curriculum', 'v1', date '2020-01-01', 'ACTIVE')""", version, system);
		UUID level = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\":\"L1\"}', 1)", level,
				version);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S1', '{\"en\":\"S1\"}')", subject, version);
		UUID topic = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, title_i18n, sequence)
				values (?, ?, ?, ?, '{"en":"T"}', 1)""", topic, version, subject, level);
		UUID objective = Ids.newId();
		this.jdbc.update("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence)
				values (?, ?, ?, 'O1', '{"en":"O"}', 1)""", objective, version, topic);
		return objective;
	}

	/** A published link resource that no rule shares: its creator and the library managers read it. */
	private UUID resource(UUID school, UUID creator, String title) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into library_resources (id, school_id, owner_type, title, resource_type, external_url, license_type, status, created_by,
				                               rights_confirmed_by, rights_confirmed_at, published_at)
				values (?, ?, 'TEACHER', ?, 'LINK', 'https://example.org/a', 'OWNED', 'PUBLISHED', ?, ?, now(), now())""", id, school, title, creator, creator);
		return id;
	}

}
