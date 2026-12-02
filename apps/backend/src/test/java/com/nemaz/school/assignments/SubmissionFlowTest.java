package com.nemaz.school.assignments;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Handing in work (plan M17 steps 2, 3 and 6): drafts, submitting, the late policy, a guardian helping, attempts, review, marks. */
@IntegrationTest
class SubmissionFlowTest extends AssignmentTestSupport {

	private JsonNode draft(Pf p, UUID assignment, Persona who, UUID student, String text) throws Exception {
		return start(p, assignment, who, student, text, "DRAFT", 201);
	}

	@Test
	void aStudentWritesADraftEditsItAndHandsItIn() throws Exception {
		Pf p = fixture("sub1");
		UUID a = assignment(p);
		JsonNode d = draft(p, a, p.student1(), null, "first thoughts");
		assertThat(status(d)).isEqualTo("DRAFT");
		assertThat(d.get("attemptNumber").asInt()).isEqualTo(1);
		assertThat(d.get("capabilities").get("canSubmit").asBoolean()).isTrue();
		UUID id = id(d);
		// a draft is private to the student and their guardians
		assertThat(statusOf(HttpMethod.GET, submissions(p, a) + "/" + id, p.guardian1(), null)).isEqualTo(200);
		for (Persona blind : List.of(p.lead(), p.co(), p.mathsTeacher(), p.admin(), p.student2(), p.guardian2(), p.restricted(), p.revoked(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, submissions(p, a) + "/" + id, blind, null)).as(blind.name()).isEqualTo(404);
		}
		assertThat(get(submissions(p, a), p.lead()).get("items").get(0).get("state").asString()).isIn("NOT_STARTED");
		// edit, then submit
		JsonNode edited = call(HttpMethod.PATCH, submissions(p, a) + "/" + id, p.student1(), body("textContent", "my answer"), 200);
		assertThat(edited.get("textContent").asString()).isEqualTo("my answer");
		assertThat(code(call(HttpMethod.POST, submissions(p, a) + "/" + id + "/submit", p.student2(), null, 404))).isEqualTo("assignments.submission_not_found");
		JsonNode handedIn = call(HttpMethod.POST, submissions(p, a) + "/" + id + "/submit", p.student1(), null, 200);
		assertThat(status(handedIn)).isEqualTo("SUBMITTED");
		assertThat(handedIn.get("late").asBoolean()).isFalse();
		assertThat(handedIn.get("submittedByRole").asString()).isEqualTo("STUDENT");
		// a retry of the submit is the same answer; a handed-in attempt is no longer editable
		assertThat(status(call(HttpMethod.POST, submissions(p, a) + "/" + id + "/submit", p.student1(), null, 200))).isEqualTo("SUBMITTED");
		assertThat(code(call(HttpMethod.PATCH, submissions(p, a) + "/" + id, p.student1(), body("textContent", "again"), 409))).isEqualTo("assignments.not_draft");
		assertThat(code(start(p, a, p.student1(), null, "second", "DRAFT", 409))).isEqualTo("assignments.already_submitted");
		// now the reviewing teachers see it (the lead, the co-teacher), not the others
		for (Persona reviewer : List.of(p.lead(), p.co())) {
			assertThat(statusOf(HttpMethod.GET, submissions(p, a) + "/" + id, reviewer, null)).as(reviewer.name()).isEqualTo(200);
		}
		for (Persona blind : List.of(p.assistant(), p.admin(), p.artTeacher(), p.mathsTeacher(), p.student2(), p.guardian2(), p.otherTeacher(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, submissions(p, a) + "/" + id, blind, null)).as(blind.name()).isEqualTo(404);
		}
		// the roster of the teacher
		JsonNode roster = get(submissions(p, a), p.lead());
		assertThat(roster.get("items")).hasSize(3);
		assertThat(roster.get("items").findValuesAsString("state")).containsExactlyInAnyOrder("SUBMITTED", "NOT_STARTED", "NOT_STARTED");
		assertThat(statusOf(HttpMethod.GET, submissions(p, a), p.assistant(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, submissions(p, a), p.student1(), null)).isEqualTo(403);
	}

	@Test
	void aSubmissionIsEmptyOrNotAllowed() throws Exception {
		Pf p = fixture("sub-empty");
		UUID a = assignment(p, "submissionTypes", List.of("PHOTO"));
		assertThat(code(start(p, a, p.student1(), null, "text", "DRAFT", 400))).isEqualTo("assignments.type_not_allowed");
		assertThat(code(start(p, a, p.student1(), null, null, "SUBMIT", 400))).isEqualTo("assignments.submission_empty");
		UUID text = assignment(p);
		assertThat(code(start(p, text, p.student1(), null, "  ", "SUBMIT", 400))).isEqualTo("assignments.submission_empty");
	}

	@Test
	void theLatePolicyIsAppliedByTheServersClock() throws Exception {
		Pf p = fixture("sub-late");
		UUID late = assignment(p); // late work allowed without end
		UUID strict = assignment(p, "allowLate", false);
		UUID until = assignment(p, "lateUntil", in(Duration.ofDays(5)).toString());
		this.clock.advance(Duration.ofDays(4)); // past the due date, inside the late window of `until`
		assertThat(submitText(p, late, p.student1(), "mine").get("late").asBoolean()).isTrue();
		assertThat(code(start(p, strict, p.student1(), null, "mine", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		assertThat(code(start(p, strict, p.student1(), null, "mine", "DRAFT", 409))).isEqualTo("assignments.past_due");
		assertThat(submitText(p, until, p.student1(), "mine").get("late").asBoolean()).isTrue();
		this.clock.advance(Duration.ofDays(2)); // past the late window
		assertThat(code(start(p, until, p.student2(), null, "mine", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		assertThat(get(one(p, until), p.student2()).get("acceptingSubmissions").asBoolean()).isFalse();
		assertThat(submitText(p, late, p.student2(), "mine").get("late").asBoolean()).isTrue();
		// a draft started in time and handed in late is late
		this.clock.reset();
		UUID soon = assignment(p, "dueAt", in(Duration.ofHours(1)).toString());
		UUID draft = id(draft(p, soon, p.student3(), null, "almost"));
		this.clock.advance(Duration.ofHours(2));
		assertThat(call(HttpMethod.POST, submissions(p, soon) + "/" + draft + "/submit", p.student3(), null, 200).get("late").asBoolean()).isTrue();
		// a closed assignment accepts nothing, a draft that was never published is not there
		call(HttpMethod.POST, one(p, late) + "/close", p.lead(), null, 200);
		this.clock.reset();
		UUID open = assignment(p);
		call(HttpMethod.POST, one(p, open) + "/close", p.lead(), null, 200);
		assertThat(code(start(p, open, p.student1(), null, "mine", "SUBMIT", 409))).isEqualTo("assignments.closed");
		call(HttpMethod.POST, one(p, open) + "/reopen", p.lead(), null, 200);
		submitText(p, open, p.student1(), "mine");
	}

	@Test
	void aGuardianHandsInForTheChildAndOthersCannot() throws Exception {
		Pf p = fixture("sub-guardian");
		UUID a = assignment(p);
		JsonNode view = start(p, a, p.guardian1(), p.s1(), "helped by mum", "SUBMIT", 201);
		assertThat(view.get("studentId").asString()).isEqualTo(p.s1().toString());
		assertThat(view.get("submittedByRole").asString()).isEqualTo("GUARDIAN");
		assertThat(view.get("submittedBy").asString()).isEqualTo(p.guardian1().userId().toString());
		// the student sees what was handed in for them
		assertThat(get(submissions(p, a) + "/" + id(view), p.student1()).get("textContent").asString()).isEqualTo("helped by mum");
		// the guardian of another child: the class-wide assignment is theirs, the child is not
		assertThat(code(start(p, a, p.guardian2(), p.s1(), "x", "SUBMIT", 403))).isEqualTo("assignments.not_allowed");
		// a restricted, revoked or pending link, an adult without a link: the assignment is not even theirs to see
		for (Persona none : List.of(p.restricted(), p.revoked(), p.pending())) {
			assertThat(code(start(p, a, none, p.s1(), "x", "SUBMIT", 404))).as(none.name()).isEqualTo("school.not_found"); // not even the school is theirs
		}
		assertThat(code(start(p, a, p.otherGuardian(), p.s1(), "x", "SUBMIT", 404))).isEqualTo("assignments.not_found"); // a guardian in the school, of another class
		// a student cannot hand in for a classmate, a teacher cannot hand in for a student
		assertThat(code(start(p, a, p.student2(), p.s1(), "x", "SUBMIT", 403))).isEqualTo("assignments.not_allowed");
		assertThat(code(start(p, a, p.lead(), p.s1(), "x", "SUBMIT", 403))).isEqualTo("assignments.not_allowed");
		assertThat(code(start(p, a, p.guardian1(), p.s2(), "x", "SUBMIT", 403))).isEqualTo("assignments.not_allowed");
		// a guardian whose link no longer allows academics sees nothing
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ? and student_id = ?", p.guardian1().userId(), p.s1());
		assertThat(code(start(p, a, p.guardian1(), p.s1(), "x", "SUBMIT", 404))).isEqualTo("school.not_found");
	}

	@Test
	void creatingAnAttemptIsIdempotentByTheClientOperationId() throws Exception {
		Pf p = fixture("sub-idem");
		UUID a = assignment(p);
		UUID op = newId();
		JsonNode first = call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", op, "textContent", "offline text", "mode", "SUBMIT"), 201);
		// the same operation again, even with other content or a different mode: the attempt that already exists
		JsonNode again = call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", op, "textContent", "changed", "mode", "DRAFT"), 201);
		assertThat(id(again)).isEqualTo(id(first));
		assertThat(again.get("textContent").asString()).isEqualTo("offline text");
		assertThat(status(again)).isEqualTo("SUBMITTED");
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where assignment_id = ?", Integer.class, a)).isEqualTo(1);
		// a replay still answers after the assignment closed (an offline device that comes back late)
		call(HttpMethod.POST, one(p, a) + "/close", p.lead(), null, 200);
		assertThat(id(call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", op, "textContent", "x", "mode", "SUBMIT"), 201))).isEqualTo(id(first));
		// another student with the same operation id is another attempt (the id is per assignment and student)
		UUID open = assignment(p);
		UUID shared = newId();
		call(HttpMethod.POST, submissions(p, open), p.student1(), body("clientOpId", shared, "textContent", "a", "mode", "SUBMIT"), 201);
		call(HttpMethod.POST, submissions(p, open), p.student2(), body("clientOpId", shared, "textContent", "b", "mode", "SUBMIT"), 201);
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where assignment_id = ?", Integer.class, open)).isEqualTo(2);
	}

	@Test
	void parallelRetriesOfOneOperationCreateOneAttempt() throws Exception {
		Pf p = fixture("sub-parallel");
		UUID a = assignment(p);
		UUID op = newId();
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
		try {
			List<java.util.concurrent.Future<String>> answers = new java.util.ArrayList<>();
			for (int i = 0; i < 6; i++) {
				answers.add(pool.submit(() -> id(call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", op, "textContent", "offline text",
						"mode", "SUBMIT"), 201)).toString()));
			}
			java.util.Set<String> ids = new java.util.HashSet<>();
			for (java.util.concurrent.Future<String> answer : answers) {
				ids.add(answer.get());
			}
			assertThat(ids).hasSize(1);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where assignment_id = ?", Integer.class, a)).isEqualTo(1);
	}

	@Test
	void reviewReturnsWithFeedbackOrAsksForAResubmission() throws Exception {
		Pf p = fixture("sub-review");
		UUID a = assignment(p, "maxAttempts", 2);
		UUID first = id(submitText(p, a, p.student1(), "attempt one"));
		// only the reviewing teachers, and only handed-in work
		assertThat(code(review(p, a, first, p.assistant(), "RETURN", "no", 403))).isEqualTo("assignments.not_allowed");
		assertThat(code(review(p, a, first, p.artTeacher(), "RETURN", "no", 403))).isEqualTo("assignments.not_allowed");
		assertThat(statusOf(HttpMethod.POST, submissions(p, a) + "/" + first + "/review", p.student1(), body("action", "RETURN"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, submissions(p, a) + "/" + first + "/review", p.adminB(), body("action", "RETURN"))).isEqualTo(404);
		JsonNode asked = review(p, a, first, p.lead(), "REQUEST_RESUBMISSION", "show your working", 200);
		assertThat(status(asked)).isEqualTo("RESUBMIT_REQUESTED");
		assertThat(asked.get("feedback").asString()).isEqualTo("show your working");
		assertThat(code(review(p, a, first, p.lead(), "RETURN", "again", 409))).isEqualTo("assignments.not_submitted");
		// student and guardian read the feedback; the classmate does not
		assertThat(get(submissions(p, a) + "/" + first, p.student1()).get("feedback").asString()).isEqualTo("show your working");
		assertThat(get(submissions(p, a) + "/" + first, p.guardian1()).get("feedback").asString()).isEqualTo("show your working");
		assertThat(statusOf(HttpMethod.GET, submissions(p, a) + "/" + first, p.student2(), null)).isEqualTo(404);
		// the student starts the second attempt (and no third)
		JsonNode entry = get("/api/v1/schools/" + p.schoolId() + "/students/" + p.s1() + "/assignments", p.student1()).get("items").get(0);
		assertThat(entry.get("canStartAttempt").asBoolean()).isTrue();
		JsonNode second = submitText(p, a, p.student1(), "attempt two");
		assertThat(second.get("attemptNumber").asInt()).isEqualTo(2);
		JsonNode returned = review(p, a, id(second), p.co(), "RETURN", "well done", 200);
		assertThat(status(returned)).isEqualTo("RETURNED");
		assertThat(returned.has("returnedAt")).isTrue();
		assertThat(code(start(p, a, p.student1(), null, "attempt three", "SUBMIT", 409))).isEqualTo("assignments.attempt_closed");
		assertThat(get(one(p, a) + "/students/" + p.s1() + "/submissions", p.student1())).hasSize(2);
		assertThat(get(one(p, a) + "/students/" + p.s1() + "/submissions", p.lead())).hasSize(2);
		assertThat(get(one(p, a) + "/students/" + p.s1() + "/submissions", p.student2())).isEmpty();
		// no attempts left to ask for: the teacher raises the number first
		UUID single = assignment(p);
		UUID only = id(submitText(p, single, p.student1(), "one"));
		assertThat(code(review(p, single, only, p.lead(), "REQUEST_RESUBMISSION", null, 409))).isEqualTo("assignments.no_attempts_left");
		call(HttpMethod.PATCH, one(p, single), p.lead(), body("maxAttempts", 2), 200);
		review(p, single, only, p.lead(), "REQUEST_RESUBMISSION", null, 200);
	}

	@Test
	void aTeacherMarksStudentsMissingOrExcused() throws Exception {
		Pf p = fixture("sub-mark");
		UUID a = assignment(p);
		String mark = one(p, a) + "/students/" + p.s2() + "/mark";
		JsonNode missing = call(HttpMethod.PUT, mark, p.lead(), body("status", "MISSING"), 200);
		assertThat(status(missing)).isEqualTo("MISSING");
		assertThat(call(HttpMethod.PUT, mark, p.lead(), body("status", "EXCUSED"), 200).get("status").asString()).isEqualTo("EXCUSED");
		assertThat(statusOf(HttpMethod.PUT, mark, p.assistant(), body("status", "MISSING"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.PUT, mark, p.student2(), body("status", "MISSING"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.PUT, mark, p.adminB(), body("status", "MISSING"))).isEqualTo(404);
		// the student sees the mark, cannot hand in over it, and can be freed by taking it back
		assertThat(status(get(one(p, a) + "/students/" + p.s2() + "/submissions", p.student2()).get(0))).isEqualTo("EXCUSED");
		assertThat(code(start(p, a, p.student2(), null, "late", "SUBMIT", 409))).isEqualTo("assignments.marked_by_teacher");
		call(HttpMethod.DELETE, mark, p.lead(), null, 204);
		assertThat(statusOf(HttpMethod.DELETE, mark, p.lead(), null)).isEqualTo(404);
		submitText(p, a, p.student2(), "now");
		assertThat(code(call(HttpMethod.PUT, mark, p.lead(), body("status", "MISSING"), 409))).isEqualTo("assignments.mark_not_allowed");
		// a student who is not addressed is not markable
		UUID some = assignment(p, "targetStudentIds", List.of(p.s1()));
		assertThat(code(call(HttpMethod.PUT, one(p, some) + "/students/" + p.s3() + "/mark", p.lead(), body("status", "MISSING"), 404))).isEqualTo("assignments.student_not_found");
		// an unsubmitted draft is discarded by the mark
		UUID b = assignment(p);
		draft(p, b, p.student3(), null, "half written");
		JsonNode marked = call(HttpMethod.PUT, one(p, b) + "/students/" + p.s3() + "/mark", p.lead(), body("status", "MISSING"), 200);
		assertThat(marked.has("textContent")).isFalse();
	}

	@Test
	void theStudentListAndTheTeachersListShowWhatEachMaySee() throws Exception {
		Pf p = fixture("sub-lists");
		UUID a = assignment(p);
		UUID targeted = assignment(p, "targetStudentIds", List.of(p.s2()));
		String own = "/api/v1/schools/" + p.schoolId() + "/students/" + p.s1() + "/assignments";
		JsonNode mine = get(own, p.student1());
		assertThat(mine.get("items")).hasSize(1);
		assertThat(mine.get("items").get(0).get("assignment").get("id").asString()).isEqualTo(a.toString());
		assertThat(mine.get("items").get(0).has("latest")).isFalse();
		assertThat(mine.get("items").get(0).get("canStartAttempt").asBoolean()).isTrue();
		assertThat(get(own, p.guardian1()).get("items")).hasSize(1);
		// nobody else reads a child's list: not a classmate, not their guardian, not a teacher, not a restricted guardian
		for (Persona blind : List.of(p.student2(), p.guardian2(), p.lead(), p.restricted(), p.revoked(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, own, blind, null)).as(blind.name()).isEqualTo(404);
		}
		JsonNode second = get("/api/v1/schools/" + p.schoolId() + "/students/" + p.s2() + "/assignments", p.student2());
		assertThat(second.get("items")).hasSize(2);
		submitText(p, a, p.student1(), "done");
		JsonNode after = get(own, p.student1()).get("items").get(0);
		assertThat(status(after.get("latest"))).isEqualTo("SUBMITTED");
		assertThat(after.get("canStartAttempt").asBoolean()).isFalse();
		assertThat(targeted).isNotNull();
	}

}
