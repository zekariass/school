package com.nemaz.school.lessonplans;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who reads and decides: plans are for staff only, a never-submitted draft is private to its author and reviewers, a reviewer is
 * never the author, and another school sees nothing.
 */
@IntegrationTest
class LessonPlanAccessTest extends LessonPlanTestSupport {

	@Test
	void studentsGuardiansStrangersAndOtherSchoolsGetNothingFound() throws Exception {
		World w = world("lp-404");
		UUID plan = submitted(w);
		for (Persona p : List.of(w.studentPersona(), w.guardian(), w.outsider(), w.otherAdmin(), w.otherTeacher())) {
			for (String url : List.of(w.plans() + "/capabilities", w.plans(), w.plans() + "/" + plan, w.plans() + "/" + plan + "/revisions/1",
					w.plans() + "/" + plan + "/objectives", w.base() + "/lesson-plan-templates", w.base() + "/lesson-plan-reviewers")) {
				assertThat(failure(HttpMethod.GET, url, p, null, 404)).as(p.name() + " " + url).isEqualTo("school.not_found");
			}
			assertThat(failure(HttpMethod.POST, w.plans(), p, daily(w, MONDAY), 404)).isEqualTo("school.not_found");
			assertThat(failure(HttpMethod.POST, w.plans() + "/week", p, body("weekStart", MONDAY), 404)).isEqualTo("school.not_found");
			assertThat(failure(HttpMethod.POST, w.plans() + "/" + plan + "/review", p, body("revision", 1, "decision", "APPROVED"), 404))
				.isEqualTo("school.not_found");
		}
		// the same plan id under the other school is unknown there
		String elsewhere = "/api/v1/schools/" + w.otherSchool() + "/lesson-plans/" + plan;
		assertThat(failure(HttpMethod.GET, elsewhere, w.otherAdmin(), null, 404)).isEqualTo("lesson_plan.not_found");
		assertThat(failure(HttpMethod.GET, elsewhere, w.otherTeacher(), null, 404)).isEqualTo("lesson_plan.not_found");
		assertThat(ids(call(HttpMethod.GET, "/api/v1/schools/" + w.otherSchool() + "/lesson-plans", w.otherAdmin(), null, 200))).isEmpty();
	}

	@Test
	void aDraftNeverSubmittedIsPrivateToItsAuthorAndReviewers() throws Exception {
		World w = world("lp-private");
		UUID plan = planId(createPlan(w, w.english(), daily(w, MONDAY, "subjectId", w.englishSubject(), "content", complete())));
		String url = w.plans() + "/" + plan;
		// the author, the lead teacher of the class, the administrator (a reviewer)
		for (Persona p : List.of(w.english(), w.lead(), w.admin())) {
			plan(w, p, plan);
			assertThat(ids(call(HttpMethod.GET, w.plans(), p, null, 200))).contains(plan);
		}
		for (Persona p : List.of(w.other(), w.assistant(), w.head(), w.reader())) {
			assertThat(failure(HttpMethod.GET, url, p, null, 404)).as(p.name()).isEqualTo("lesson_plan.not_found");
			assertThat(ids(call(HttpMethod.GET, w.plans(), p, null, 200))).as(p.name()).doesNotContain(plan);
		}
		assertThat(failure(HttpMethod.PATCH, url, w.lead(), body("version", 0, "title", "x"), 403)).isEqualTo("lesson_plan.not_owner");
		assertThat(failure(HttpMethod.POST, url + "/submit", w.admin(), null, 403)).isEqualTo("lesson_plan.not_owner");
		assertThat(failure(HttpMethod.POST, url + "/archive", w.lead(), null, 403)).isEqualTo("lesson_plan.not_owner");
		assertThat(failure(HttpMethod.DELETE, url, w.admin(), null, 403)).isEqualTo("lesson_plan.not_owner");

		call(HttpMethod.POST, url + "/submit", w.english(), null, 200);
		// after the first submission the holder of the read permission sees it, and cannot decide it
		plan(w, w.reader(), plan);
		assertThat(failure(HttpMethod.POST, url + "/review", w.reader(), body("revision", 1, "decision", "APPROVED"), 403))
			.isEqualTo("lesson_plan.review_denied");
		for (Persona p : List.of(w.other(), w.assistant(), w.head())) {
			assertThat(failure(HttpMethod.GET, url, p, null, 404)).isEqualTo("lesson_plan.not_found");
		}
		// the lead teacher of the class decides
		assertThat(plan(w, w.lead(), plan).get("actions").get("canReview").asBoolean()).isTrue();
		assertThat(ids(call(HttpMethod.GET, w.plans() + "?scope=TO_REVIEW", w.lead(), null, 200))).containsExactly(plan);
		assertThat(ids(call(HttpMethod.GET, w.plans() + "?scope=TO_REVIEW", w.english(), null, 200))).isEmpty();
		assertThat(ids(call(HttpMethod.GET, w.plans() + "?scope=TO_REVIEW", w.other(), null, 200))).isEmpty();
		review(w, w.lead(), plan, 1, "APPROVED", null, 200);
	}

	@Test
	void theAuthorNeverDecidesTheirOwnPlanEvenWithTheReviewPermissionOrAsLead() throws Exception {
		World w = world("lp-self");
		UUID plan = submitted(w);
		assertThat(plan(w, w.lead(), plan).get("actions").get("canReview").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.POST, w.plans() + "/" + plan + "/review", w.lead(), body("revision", 1, "decision", "APPROVED"), 403))
			.isEqualTo("lesson_plan.self_review");
		assertThat(ids(call(HttpMethod.GET, w.plans() + "?scope=TO_REVIEW", w.lead(), null, 200))).isEmpty();
		// an author who also holds the review permission
		Persona both = this.personas.schoolAdmin(w.school(), "lp-self-both");
		this.jdbc.update("insert into teacher_profiles (user_id) values (?)", both.userId());
		this.jdbc.update("insert into school_staff (id, school_id, user_id, staff_type, status, started_on) values (uuidv7(), ?, ?, 'TEACHER', 'ACTIVE', current_date)",
				w.school(), both.userId());
		this.personas.addTeacherToClass(w.school(), w.class1A(), both.userId(), "CO_TEACHER", null);
		UUID own = planId(createPlan(w, both, daily(w, MONDAY, "content", complete())));
		call(HttpMethod.POST, w.plans() + "/" + own + "/submit", both, null, 200);
		assertThat(failure(HttpMethod.POST, w.plans() + "/" + own + "/review", both, body("revision", 1, "decision", "APPROVED"), 403))
			.isEqualTo("lesson_plan.self_review");
	}

	@Test
	void anAppointedHeadOfDepartmentReviewsTheirSubjectWhileActiveStaff() throws Exception {
		World w = world("lp-head");
		UUID maths = submitted(w);
		UUID english = planId(createPlan(w, w.english(), daily(w, MONDAY, "subjectId", w.englishSubject(), "content", complete())));
		String reviewers = w.base() + "/lesson-plan-reviewers";
		assertThat(failure(HttpMethod.POST, reviewers, w.head(), body("userId", w.head().userId()), 403)).isEqualTo("lesson_plan.manage_denied");
		assertThat(failure(HttpMethod.POST, reviewers, w.admin(), body("userId", w.guardian().userId()), 400)).isEqualTo("lesson_plan.reviewer_invalid");
		assertThat(failure(HttpMethod.POST, reviewers, w.admin(), body("userId", w.otherTeacher().userId()), 400)).isEqualTo("lesson_plan.reviewer_invalid");
		assertThat(failure(HttpMethod.POST, reviewers, w.admin(), body("userId", w.head().userId(), "subjectId", UUID.randomUUID()), 400))
			.isEqualTo("lesson_plan.subject_invalid");
		JsonNode appointed = call(HttpMethod.POST, reviewers, w.admin(), body("userId", w.head().userId(), "subjectId", w.maths()), 201);
		assertThat(failure(HttpMethod.POST, reviewers, w.admin(), body("userId", w.head().userId(), "subjectId", w.maths()), 409))
			.isEqualTo("lesson_plan.reviewer_exists");
		assertThat(call(HttpMethod.GET, reviewers, w.admin(), null, 200)).hasSize(1);

		assertThat(call(HttpMethod.GET, w.plans() + "/capabilities", w.head(), null, 200).get("canReview").asBoolean()).isTrue();
		plan(w, w.head(), maths);
		assertThat(failure(HttpMethod.GET, w.plans() + "/" + english, w.head(), null, 404)).isEqualTo("lesson_plan.not_found");
		review(w, w.head(), maths, 1, "APPROVED", null, 200);

		// leaving the staff ends it at once, for the head and for the author
		UUID next = submitted(w);
		this.jdbc.update("update school_staff set status = 'FORMER', ended_on = current_date where user_id = ?", w.head().userId());
		assertThat(failure(HttpMethod.GET, w.plans() + "/" + next, w.head(), null, 404)).isEqualTo("school.not_found");
		this.jdbc.update("update school_staff set status = 'FORMER', ended_on = current_date where user_id = ?", w.lead().userId());
		assertThat(failure(HttpMethod.GET, w.plans() + "/" + next, w.lead(), null, 404)).isEqualTo("school.not_found");
		plan(w, w.admin(), next);

		this.jdbc.update("update school_staff set status = 'ACTIVE', ended_on = null where user_id = ?", w.head().userId());
		call(HttpMethod.DELETE, reviewers + "/" + appointed.get("id").asString(), w.admin(), null, 204);
		assertThat(failure(HttpMethod.GET, w.plans() + "/" + next, w.head(), null, 404)).isEqualTo("lesson_plan.not_found");
		assertThat(failure(HttpMethod.DELETE, reviewers + "/" + appointed.get("id").asString(), w.admin(), null, 404))
			.isEqualTo("lesson_plan.reviewer_not_found");
	}

	@Test
	void theFeatureShipsOffAndHidesEverything() throws Exception {
		World w = world("lp-off");
		UUID plan = submitted(w);
		feature(w.school(), "lesson_planning", false);
		JsonNode capabilities = call(HttpMethod.GET, w.plans() + "/capabilities", w.lead(), null, 200);
		assertThat(capabilities.get("enabled").asBoolean()).isFalse();
		assertThat(capabilities.get("canCreate").asBoolean()).isFalse();
		for (String url : List.of(w.plans(), w.plans() + "/" + plan, w.base() + "/lesson-plan-templates")) {
			assertThat(failure(HttpMethod.GET, url, w.lead(), null, 403)).isEqualTo("lesson_plan.feature_disabled");
		}
		assertThat(failure(HttpMethod.GET, w.plans(), w.guardian(), null, 404)).as("the flag is not shown to strangers").isEqualTo("school.not_found");

		// a school that never got it: the default is off even on an entitled plan
		UUID fresh = this.personas.newSchool("lp-never");
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", fresh);
		Persona freshTeacher = teacher(fresh, "lp-never-teacher");
		assertThat(failure(HttpMethod.GET, "/api/v1/schools/" + fresh + "/lesson-plans", freshTeacher, null, 403)).isEqualTo("lesson_plan.feature_disabled");
	}

	@Test
	void capabilitiesFollowTheRole() throws Exception {
		World w = world("lp-caps");
		JsonNode lead = call(HttpMethod.GET, w.plans() + "/capabilities", w.lead(), null, 200);
		assertThat(lead.get("canCreate").asBoolean()).isTrue();
		assertThat(lead.get("canReview").asBoolean()).isTrue();
		assertThat(lead.get("canReadAll").asBoolean()).isFalse();
		assertThat(lead.get("canManage").asBoolean()).isFalse();
		assertThat(lead.get("timetableAvailable").asBoolean()).isTrue();
		JsonNode assistant = call(HttpMethod.GET, w.plans() + "/capabilities", w.assistant(), null, 200);
		assertThat(assistant.get("canCreate").asBoolean()).isFalse();
		assertThat(assistant.get("canReview").asBoolean()).isFalse();
		JsonNode admin = call(HttpMethod.GET, w.plans() + "/capabilities", w.admin(), null, 200);
		assertThat(admin.get("canManage").asBoolean()).isTrue();
		assertThat(admin.get("canReadAll").asBoolean()).isTrue();
		assertThat(admin.get("canCreate").asBoolean()).isFalse();
	}

}
