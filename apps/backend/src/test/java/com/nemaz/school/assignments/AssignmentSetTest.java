package com.nemaz.school.assignments;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.assignments.application.AssignmentMaintenance;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Setting and managing assignments (plan M17 step 1): who may, the subject-teacher limits, the status moves, the feature switch. */
@IntegrationTest
class AssignmentSetTest extends AssignmentTestSupport {

	@Autowired
	AssignmentMaintenance maintenance;

	@Test
	void leadCoAndTheSubjectTeacherSetAssignmentsOthersDoNot() throws Exception {
		Pf p = fixture("set1");
		// LEAD and CO_TEACHER: any subject of the class, or none
		call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p), 201);
		call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "subjectId", p.artId()), 201);
		call(HttpMethod.POST, base(p), p.co(), assignmentBody(p, "subjectId", p.mathsId()), 201);
		// the subject teacher: their subject only
		JsonNode own = call(HttpMethod.POST, base(p), p.mathsTeacher(), assignmentBody(p, "subjectId", p.mathsId()), 201);
		assertThat(own.get("capabilities").get("canEdit").asBoolean()).isTrue();
		assertThat(code(call(HttpMethod.POST, base(p), p.mathsTeacher(), assignmentBody(p, "subjectId", p.artId()), 403))).isEqualTo("assignments.not_allowed");
		assertThat(code(call(HttpMethod.POST, base(p), p.mathsTeacher(), assignmentBody(p), 403))).isEqualTo("assignments.not_allowed");
		call(HttpMethod.POST, base(p), p.artTeacher(), assignmentBody(p, "subjectId", p.artId()), 201);
		// everybody else who can see the class: 403; who cannot: 404
		for (Persona refused : List.of(p.assistant(), p.student1(), p.guardian1(), p.admin())) {
			assertThat(statusOf(HttpMethod.POST, base(p), refused, assignmentBody(p))).as(refused.name()).isEqualTo(403);
		}
		assertThat(code(call(HttpMethod.POST, base(p), p.otherTeacher(), assignmentBody(p), 404))).isEqualTo("class.not_found");
		assertThat(code(call(HttpMethod.POST, base(p), p.adminB(), assignmentBody(p), 404))).isEqualTo("school.not_found");
		// a subject that the class does not teach
		UUID other = newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, 'Music', 'MU')", other, p.schoolId());
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "subjectId", other), 400))).isEqualTo("assignments.subject_invalid");
	}

	@Test
	void theFeatureShipsOff() throws Exception {
		Pf p = pf("set-off");
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p), 403))).isEqualTo("assignments.feature_disabled");
		assertThat(code(call(HttpMethod.GET, "/api/v1/schools/" + p.schoolId() + "/classes/" + p.classId() + "/assignments", p.student1(), null, 403)))
			.isEqualTo("assignments.feature_disabled");
		enable(p.schoolId());
		call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p), 201);
	}

	@Test
	void validation() throws Exception {
		Pf p = fixture("set-validate");
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "title", "  "), 400))).isEqualTo("assignments.title_invalid");
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "dueAt", in(Duration.ofDays(-1)).toString()), 400)))
			.isEqualTo("assignments.due_in_past");
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "lateUntil", in(Duration.ofDays(2)).toString()), 400)))
			.isEqualTo("assignments.late_policy_invalid"); // before the due date
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "allowLate", false, "lateUntil", in(Duration.ofDays(5)).toString()), 400)))
			.isEqualTo("assignments.late_policy_invalid");
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "maxAttempts", 0), 400))).isEqualTo("assignments.attempts_invalid");
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "targetStudentIds", List.of(p.o1())), 400)))
			.isEqualTo("assignments.target_invalid"); // a student of another class
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "publishAt", in(Duration.ofDays(4)).toString()), 400)))
			.isEqualTo("assignments.due_before_publish");
		// plain text only: control and invisible characters are removed
		JsonNode view = call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "title", "Frac‮tions\u0007", "instructions", "a​b"), 201);
		assertThat(view.get("title").asString()).isEqualTo("Fractions");
		assertThat(view.get("instructions").asString()).isEqualTo("ab");
		assertThat(view.get("submissionTypes")).hasSize(3);
		assertThat(view.get("maxAttempts").asInt()).isEqualTo(1);
		assertThat(view.get("allowLate").asBoolean()).isTrue();
	}

	@Test
	void aDraftIsPrivateToItsTeachersAndAPublishedOneReachesTheClass() throws Exception {
		Pf p = fixture("set-draft");
		UUID draft = assignment(p, "mode", "DRAFT", "subjectId", p.mathsId());
		assertThat(status(get(one(p, draft), p.lead()))).isEqualTo("DRAFT");
		assertThat(status(get(one(p, draft), p.mathsTeacher()))).isEqualTo("DRAFT");
		for (Persona blind : List.of(p.student1(), p.guardian1(), p.assistant(), p.artTeacher(), p.admin(), p.otherTeacher(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, one(p, draft), blind, null)).as(blind.name()).isEqualTo(404);
		}
		String list = "/api/v1/schools/" + p.schoolId() + "/classes/" + p.classId() + "/assignments";
		assertThat(ids(get(list, p.lead()))).contains(draft.toString());
		assertThat(ids(get(list, p.student1()))).isEmpty();

		// publish: now visible to students, guardians, the assistant and the manager, with what each may do
		JsonNode published = call(HttpMethod.POST, one(p, draft) + "/publish", p.mathsTeacher(), null, 200);
		assertThat(status(published)).isEqualTo("PUBLISHED");
		assertThat(published.has("publishedAt")).isTrue();
		JsonNode asStudent = get(one(p, draft), p.student1());
		assertThat(asStudent.get("capabilities").get("canSubmit").asBoolean()).isTrue();
		assertThat(asStudent.get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(asStudent.has("targetStudentIds")).isFalse();
		assertThat(get(one(p, draft), p.guardian1()).get("capabilities").get("canSubmit").asBoolean()).isTrue();
		assertThat(get(one(p, draft), p.assistant()).get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(get(one(p, draft), p.admin()).get("capabilities").get("canReview").asBoolean()).isFalse();
		assertThat(get(one(p, draft), p.mathsTeacher()).get("capabilities").get("canReview").asBoolean()).isTrue();
		// not the art teacher's subject: they see it, they do not manage it
		assertThat(get(one(p, draft), p.artTeacher()).get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.PATCH, one(p, draft), p.artTeacher(), body("title", "Mine now"), 403))).isEqualTo("assignments.not_allowed");
		// not a classmate's parent, a revoked, restricted or pending guardian, the other class, the other school
		for (Persona blind : List.of(p.guardian2(), p.restricted(), p.revoked(), p.pending(), p.otherTeacher(), p.otherStudent(), p.adminB(), p.studentB())) {
			int expected = p.guardian2().equals(blind) ? 200 : 404; // the class-wide assignment is addressed to every child of the class
			assertThat(statusOf(HttpMethod.GET, one(p, draft), blind, null)).as(blind.name()).isEqualTo(expected);
		}
		// a withdrawn student, and a former member of the class, see nothing
		assertThat(statusOf(HttpMethod.GET, one(p, draft), p.withdrawnStudent(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, one(p, draft), p.formerClassStudent(), null)).isEqualTo(404);
	}

	@Test
	void anAssignmentForSomeStudentsIsInvisibleToTheOthers() throws Exception {
		Pf p = fixture("set-targets");
		UUID id = assignment(p, "targetStudentIds", List.of(p.s1()));
		JsonNode asTeacher = get(one(p, id), p.lead());
		assertThat(asTeacher.get("assignedToAll").asBoolean()).isFalse();
		assertThat(asTeacher.get("targetStudentIds")).hasSize(1);
		assertThat(statusOf(HttpMethod.GET, one(p, id), p.student1(), null)).isEqualTo(200);
		assertThat(statusOf(HttpMethod.GET, one(p, id), p.guardian1(), null)).isEqualTo(200);
		for (Persona blind : List.of(p.student2(), p.student3(), p.guardian2())) {
			assertThat(statusOf(HttpMethod.GET, one(p, id), blind, null)).as(blind.name()).isEqualTo(404);
		}
		String list = "/api/v1/schools/" + p.schoolId() + "/classes/" + p.classId() + "/assignments";
		assertThat(ids(get(list, p.student2()))).isEmpty();
		assertThat(ids(get(list, p.student1()))).containsExactly(id.toString());
		// widening it to the class (a published assignment keeps its addressees: the targets change in a draft only)
		assertThat(code(call(HttpMethod.PATCH, one(p, id), p.lead(), body("assignToAll", true), 409))).isEqualTo("assignments.published_locked");
		UUID draft = assignment(p, "mode", "DRAFT", "targetStudentIds", List.of(p.s1()));
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("assignToAll", true), 200);
		assertThat(get(one(p, draft), p.lead()).get("assignedToAll").asBoolean()).isTrue();
	}

	@Test
	void aPublishedAssignmentChangesOnlyWhatMayChange() throws Exception {
		Pf p = fixture("set-edit");
		UUID id = assignment(p, "maxAttempts", 2);
		JsonNode edited = call(HttpMethod.PATCH, one(p, id), p.lead(), body("title", "Fractions 2", "maxAttempts", 3, "dueAt", in(Duration.ofDays(6)).toString()), 200);
		assertThat(edited.get("title").asString()).isEqualTo("Fractions 2");
		assertThat(edited.get("maxAttempts").asInt()).isEqualTo(3);
		assertThat(code(call(HttpMethod.PATCH, one(p, id), p.lead(), body("maxAttempts", 2), 409))).isEqualTo("assignments.attempts_lower");
		assertThat(code(call(HttpMethod.PATCH, one(p, id), p.lead(), body("assignmentType", "PROJECT"), 409))).isEqualTo("assignments.published_locked");
		assertThat(code(call(HttpMethod.PATCH, one(p, id), p.lead(), body("submissionTypes", List.of("TEXT")), 409))).isEqualTo("assignments.published_locked");
		assertThat(code(call(HttpMethod.PATCH, one(p, id), p.lead(), body("dueAt", in(Duration.ofDays(-1)).toString()), 400))).isEqualTo("assignments.due_in_past");
		JsonNode cleared = call(HttpMethod.PATCH, one(p, id), p.lead(), body("clearDueAt", true), 200);
		assertThat(cleared.has("dueAt")).isFalse();
		// close, reopen, archive; a published one is not deleted
		assertThat(status(call(HttpMethod.POST, one(p, id) + "/close", p.lead(), null, 200))).isEqualTo("CLOSED");
		assertThat(get(one(p, id), p.student1()).get("acceptingSubmissions").asBoolean()).isFalse();
		assertThat(status(call(HttpMethod.POST, one(p, id) + "/reopen", p.lead(), null, 200))).isEqualTo("PUBLISHED");
		assertThat(code(call(HttpMethod.DELETE, one(p, id), p.lead(), null, 409))).isEqualTo("assignments.invalid_state");
		assertThat(status(call(HttpMethod.POST, one(p, id) + "/archive", p.lead(), null, 200))).isEqualTo("ARCHIVED");
		assertThat(code(call(HttpMethod.POST, one(p, id) + "/close", p.lead(), null, 409))).isEqualTo("assignments.invalid_state");
		assertThat(code(call(HttpMethod.PATCH, one(p, id), p.lead(), body("title", "x"), 409))).isEqualTo("assignments.invalid_state");
		// an archived assignment is gone for the children, kept for its teachers
		assertThat(statusOf(HttpMethod.GET, one(p, id), p.student1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, one(p, id), p.lead(), null)).isEqualTo(200);
		// a draft is deleted with its files
		UUID draft = assignment(p, "mode", "DRAFT");
		call(HttpMethod.DELETE, one(p, draft), p.lead(), null, 204);
		assertThat(statusOf(HttpMethod.GET, one(p, draft), p.lead(), null)).isEqualTo(404);
	}

	@Test
	void aScheduledAssignmentIsPublishedByTheJobWhenItsTimeComes() throws Exception {
		Pf p = fixture("set-schedule");
		UUID id = assignment(p, "publishAt", in(Duration.ofHours(2)).toString());
		assertThat(status(get(one(p, id), p.lead()))).isEqualTo("SCHEDULED");
		assertThat(statusOf(HttpMethod.GET, one(p, id), p.student1(), null)).isEqualTo(404);
		assertThat(this.maintenance.publishScheduled()).isZero();
		this.clock.advance(Duration.ofHours(3));
		int published = this.maintenance.publishScheduled();
		assertThat(published).isGreaterThanOrEqualTo(1);
		assertThat(status(get(one(p, id), p.lead()))).isEqualTo("PUBLISHED");
		assertThat(statusOf(HttpMethod.GET, one(p, id), p.student1(), null)).isEqualTo(200);
		assertThat(this.maintenance.publishScheduled()).isZero(); // nothing left: idempotent
		// publishing a draft later by hand
		UUID draft = assignment(p, "mode", "DRAFT");
		JsonNode later = call(HttpMethod.POST, one(p, draft) + "/publish", p.lead(), body("publishAt", in(Duration.ofDays(1)).toString()), 200);
		assertThat(status(later)).isEqualTo("SCHEDULED");
		// a scheduled one keeps its time when published without one, and goes out at once when asked for a time that has passed
		assertThat(status(call(HttpMethod.POST, one(p, draft) + "/publish", p.lead(), null, 200))).isEqualTo("SCHEDULED");
		assertThat(status(call(HttpMethod.POST, one(p, draft) + "/publish", p.lead(), body("publishAt", in(Duration.ofMinutes(-1)).toString()), 200)))
			.isEqualTo("PUBLISHED");
		assertThat(code(call(HttpMethod.POST, one(p, draft) + "/publish", p.lead(), null, 409))).isEqualTo("assignments.invalid_state");
	}

	@Test
	void assignmentsOfOtherSchoolsAndClassesAreOutOfReach() throws Exception {
		Pf p = fixture("set-reach");
		UUID id = assignment(p);
		for (String verb : List.of("/publish", "/close", "/archive", "/reopen")) {
			assertThat(statusOf(HttpMethod.POST, one(p, id) + verb, p.adminB(), null)).as(verb).isEqualTo(404);
			assertThat(statusOf(HttpMethod.POST, one(p, id) + verb, p.otherTeacher(), null)).as(verb).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.DELETE, one(p, id), p.otherTeacher(), null)).isEqualTo(404);
		// the other school's id in the path of this school
		assertThat(statusOf(HttpMethod.GET, "/api/v1/schools/" + p.schoolB() + "/assignments/" + id, p.adminB(), null)).isEqualTo(403);
	}

}
