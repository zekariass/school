package com.nemaz.school.assignments;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The one shared hand-in of a group (plan M17c): any member (or a member's guardian) writes it, who contributed what is recorded, a
 * classmate outside the group and the guardian of such a classmate never see it, and the teacher returns it once for the group.
 */
@IntegrationTest
class GroupSubmissionTest extends GroupTestSupport {

	private static String sub(Pf p, UUID assignment, UUID submission) {
		return submissions(p, assignment) + "/" + submission;
	}

	private static List<String> contributions(JsonNode view) {
		return view.get("contributions")
			.valueStream()
			.map((c) -> c.get("action").asString() + ":" + c.get("studentId").asString() + ":" + c.get("onBehalf").asBoolean())
			.toList();
	}

	@Test
	void aGroupWritesOneHandInTogether() throws Exception {
		Pf p = fixture("gs-flow");
		UUID a = groupAssignment(p);
		UUID g = group(p, a, "Team 1", p.s1(), p.s2());
		Persona loner = student(p, "Hanna");
		Persona lonerGuardian = this.personas.newUser("gs-flow-hanna-guardian");
		this.personas.linkGuardian(loner.userId(), lonerGuardian.userId(), "ACTIVE", false);
		assertThat(code(start(p, a, p.student3(), null, "alone", "DRAFT", 409))).isEqualTo("assignments.no_group");

		JsonNode draft = start(p, a, p.student1(), null, "first ideas", "DRAFT", 201);
		UUID id = id(draft);
		assertThat(absent(draft, "studentId")).isTrue();
		assertThat(draft.get("groupId").asString()).isEqualTo(g.toString());
		assertThat(draft.get("groupName").asString()).isEqualTo("Team 1");
		assertThat(draft.get("version").asInt()).isZero();
		assertThat(contributions(draft)).containsExactly("CREATE:" + p.s1() + ":false");

		// a draft: the group and its members' guardians, nobody else, the teachers neither
		for (Persona reader : List.of(p.student1(), p.student2(), p.guardian1(), p.guardian2())) {
			assertThat(statusOf(HttpMethod.GET, sub(p, a, id), reader, null)).as(reader.name()).isEqualTo(200);
		}
		for (Persona blind : List.of(p.lead(), p.co(), p.assistant(), p.admin(), p.student3(), loner, lonerGuardian, p.restricted(), p.revoked(),
				p.pending(), p.otherStudent(), p.adminB())) {
			assertThat(statusOf(HttpMethod.GET, sub(p, a, id), blind, null)).as(blind.name()).isEqualTo(404);
		}

		// a teammate edits against the version they saw; without one, or against an old one, nothing is overwritten
		assertThat(code(call(HttpMethod.PATCH, sub(p, a, id), p.student2(), body("textContent", "x"), 400))).isEqualTo("assignments.expected_version_required");
		assertThat(groupEdit(p, a, id, p.student2(), "ideas and a drawing", 0, 200).get("version").asInt()).isEqualTo(1);
		assertThat(code(groupEdit(p, a, id, p.student1(), "stale", 0, 409))).isEqualTo("assignments.submission_changed");
		assertThat(code(start(p, a, p.student2(), null, "second", "DRAFT", 409))).isEqualTo("assignments.attempt_in_progress");
		// a member's guardian does not write the shared work (they do not read it)
		groupEdit(p, a, id, p.guardian2(), "from a parent", 1, 403);
		JsonNode mine = get(sub(p, a, id), p.student1());
		assertThat(mine.get("textContent").asString()).isEqualTo("ideas and a drawing");
		assertThat(contributions(mine)).containsExactly("CREATE:" + p.s1() + ":false", "EDIT:" + p.s2() + ":false");
		assertThat(statusOf(HttpMethod.PATCH, sub(p, a, id), lonerGuardian, body("textContent", "x", "expectedVersion", 2))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PATCH, sub(p, a, id), p.student3(), body("textContent", "x", "expectedVersion", 2))).isEqualTo(404);

		// handed in by any member; the teachers see it with the contributors
		JsonNode handedIn = call(HttpMethod.POST, sub(p, a, id) + "/submit", p.student2(), null, 200);
		assertThat(status(handedIn)).isEqualTo("SUBMITTED");
		assertThat(handedIn.get("submittedByRole").asString()).isEqualTo("STUDENT");
		assertThat(status(call(HttpMethod.POST, sub(p, a, id) + "/submit", p.student1(), null, 200))).isEqualTo("SUBMITTED");
		JsonNode seen = get(sub(p, a, id), p.lead());
		assertThat(contributions(seen)).hasSize(3).last().isEqualTo("SUBMIT:" + p.s2() + ":false");
		assertThat(seen.get("contributions").findValuesAsString("displayName")).contains("Abel", "Bethlehem");
		for (Persona blind : List.of(p.assistant(), p.admin(), p.mathsTeacher(), p.student3(), loner, lonerGuardian)) {
			assertThat(statusOf(HttpMethod.GET, sub(p, a, id), blind, null)).as(blind.name()).isEqualTo(404);
		}
		// the guardian of one member is not told who the teammate is, not even by id
		JsonNode forGuardian = get(sub(p, a, id), p.guardian1());
		assertNoName(forGuardian, p.s2().toString(), "Bethlehem");
		assertThat(get(sub(p, a, id), p.guardian2()).get("submittedBy").asString()).isEqualTo(p.s2().toString());

		// the roster: every student with their group's state
		JsonNode roster = get(submissions(p, a), p.lead());
		Map<String, JsonNode> byStudent = new java.util.HashMap<>();
		roster.get("items").forEach((e) -> byStudent.put(e.get("studentId").asString(), e));
		for (UUID member : List.of(p.s1(), p.s2())) {
			assertThat(byStudent.get(member.toString()).get("state").asString()).isEqualTo("SUBMITTED");
			assertThat(byStudent.get(member.toString()).get("groupId").asString()).isEqualTo(g.toString());
			assertThat(byStudent.get(member.toString()).get("latest").get("id").asString()).isEqualTo(id.toString());
		}
		assertThat(byStudent.get(p.s3().toString()).get("state").asString()).isEqualTo("NOT_STARTED");
		assertThat(absent(byStudent.get(p.s3().toString()), "groupId")).isTrue();
		// a student's attempts: theirs and their group's; the guardian of one member learns nothing by asking about the other
		assertThat(get(one(p, a) + "/students/" + p.s2() + "/submissions", p.lead())).hasSize(1);
		assertThat(get(one(p, a) + "/students/" + p.s2() + "/submissions", p.student2())).hasSize(1);
		assertThat(get(one(p, a) + "/students/" + p.s2() + "/submissions", p.guardian1())).isEmpty();
		assertThat(get(one(p, a) + "/students/" + p.s1() + "/submissions", p.student3())).isEmpty();

		// one return for the group: everybody of the group and their guardians are told, nobody else
		review(p, a, id, p.lead(), "RETURN", "good teamwork", 200);
		settle(p, a);
		for (Persona told : List.of(p.student1(), p.student2(), p.guardian1(), p.guardian2())) {
			assertThat(inbox(told.userId(), "ASSIGNMENT_RETURNED")).as(told.name()).hasSize(1);
		}
		for (Persona silent : List.of(p.student3(), loner, lonerGuardian, p.restricted())) {
			assertThat(inbox(silent.userId(), "ASSIGNMENT_RETURNED")).as(silent.name()).isEmpty();
		}
		assertThat(get(sub(p, a, id), p.student1()).get("feedback").asString()).isEqualTo("good teamwork");
		// a member is not marked missing on their own
		assertThat(code(call(HttpMethod.PUT, one(p, a) + "/students/" + p.s3() + "/mark", p.lead(), body("status", "MISSING"), 409)))
			.isEqualTo("assignments.group_assignment");
	}

	/** The state of a group's hand-in without any of its work. */
	private void assertStateOnly(JsonNode view, String status) {
		assertThat(status(view)).isEqualTo(status);
		assertThat(view.get("groupName").asString()).isEqualTo("Team 1");
		assertThat(absent(view, "textContent")).as("text").isTrue();
		assertThat(absent(view, "feedback")).as("feedback").isTrue();
		assertThat(absent(view, "contributions")).as("contributions").isTrue();
		assertThat(view.get("files")).as("files").isEmpty();
		assertThat(view.get("capabilities").get("canEdit").asBoolean()).isFalse();
		assertThat(view.get("capabilities").get("canSubmit").asBoolean()).isFalse();
		assertNoName(view, "SHARED-WORDS", "SHARED-FEEDBACK", "Bethlehem");
	}

	private JsonNode entry(Pf p, UUID assignment, Persona who, UUID student) throws Exception {
		return get(p.api() + "/students/" + student + "/assignments", who).get("items")
			.valueStream()
			.filter((e) -> e.get("assignment").get("id").asString().equals(assignment.toString()))
			.findFirst()
			.orElseThrow();
	}

	@Test
	void aMembersGuardianSeesWhereTheSharedWorkStandsAndNothingInIt() throws Exception {
		Pf p = fixture("gs-guardian");
		UUID a = groupAssignment(p, "maxAttempts", 2);
		group(p, a, "Team 1", p.s1(), p.s2());
		// before anything is started the guardian can neither start nor is offered to
		assertThat(code(start(p, a, p.guardian1(), p.s1(), "by a parent", "DRAFT", 403))).isEqualTo("assignments.not_allowed");
		assertThat(get(one(p, a), p.guardian1()).get("capabilities").get("canSubmit").asBoolean()).isFalse();
		assertThat(get(one(p, a), p.student1()).get("capabilities").get("canSubmit").asBoolean()).isTrue();
		assertThat(entry(p, a, p.guardian1(), p.s1()).get("canStartAttempt").asBoolean()).isFalse();
		assertThat(entry(p, a, p.student1(), p.s1()).get("canStartAttempt").asBoolean()).isTrue();

		UUID photo = submissionPhoto(p.student2(), p.schoolId());
		UUID id = id(call(HttpMethod.POST, submissions(p, a), p.student2(),
				body("clientOpId", newId(), "textContent", "SHARED-WORDS of the team", "mediaIds", List.of(photo), "mode", "DRAFT"), 201));
		assertStateOnly(get(sub(p, a, id), p.guardian1()), "DRAFT");
		assertThat(code(call(HttpMethod.POST, sub(p, a, id) + "/submit", p.guardian1(), null, 403))).isEqualTo("assignments.not_allowed");
		call(HttpMethod.POST, sub(p, a, id) + "/submit", p.student1(), null, 200);
		review(p, a, id, p.lead(), "RETURN", "SHARED-FEEDBACK for the team", 200);

		// every way to the hand-in gives the guardian the state, the dates and the late flag only
		JsonNode one = get(sub(p, a, id), p.guardian1());
		assertStateOnly(one, "RETURNED");
		assertThat(one.get("late").asBoolean()).isFalse();
		assertThat(one.get("submittedAt").asString()).isNotBlank();
		assertThat(one.get("returnedAt").asString()).isNotBlank();
		assertStateOnly(get(one(p, a) + "/students/" + p.s1() + "/submissions", p.guardian1()).get(0), "RETURNED");
		assertStateOnly(entry(p, a, p.guardian1(), p.s1()).get("latest"), "RETURNED");
		JsonNode groups = get(groupsUrl(p, a), p.guardian1());
		assertThat(groups.get(0).get("handInStatus").asString()).isEqualTo("RETURNED");
		assertNoName(groups, "Bethlehem", p.s2().toString());
		assertThat(get(one(p, a), p.guardian1()).get("myDeadlines")).hasSize(1);
		assertThat(mediaUrlStatus(p.guardian1(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.guardian2(), photo)).isEqualTo(404);

		// the member and the teacher read everything, as before
		for (Persona full : List.of(p.student1(), p.student2(), p.lead())) {
			JsonNode view = get(sub(p, a, id), full);
			assertThat(view.get("textContent").asString()).as(full.name()).isEqualTo("SHARED-WORDS of the team");
			assertThat(view.get("feedback").asString()).isEqualTo("SHARED-FEEDBACK for the team");
			assertThat(view.get("files")).hasSize(1);
			assertThat(mediaUrlStatus(full, photo)).isEqualTo(200);
		}
		// an assignment for individuals is as it was: the guardian reads and hands in their child's work
		UUID solo = assignment(p);
		JsonNode own = start(p, solo, p.guardian1(), p.s1(), "helped by a parent", "SUBMIT", 201);
		assertThat(get(sub(p, solo, id(own)), p.guardian1()).get("textContent").asString()).isEqualTo("helped by a parent");
	}

	@Test
	void anOfflineHandInIsRepeatedSafelyAndNamesItsGroupById() throws Exception {
		Pf p = fixture("gs-op");
		UUID a = groupAssignment(p);
		UUID g = group(p, a, "Team 1", p.s1(), p.s2());
		UUID op = newId();
		Map<String, Object> request = body("clientOpId", op, "textContent", "offline work", "mode", "SUBMIT", "groupId", g);
		UUID id = id(call(HttpMethod.POST, submissions(p, a), p.student1(), request, 201));
		assertThat(id(call(HttpMethod.POST, submissions(p, a), p.student1(), request, 201))).isEqualTo(id);
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where assignment_id = ?", Integer.class, a)).isEqualTo(1);
		assertThat(code(call(HttpMethod.POST, submissions(p, a), p.student1(),
				body("clientOpId", newId(), "textContent", "x", "groupId", newId()), 409))).isEqualTo("assignments.group_mismatch");
		UUID plain = assignment(p);
		assertThat(code(call(HttpMethod.POST, submissions(p, plain), p.student1(), body("clientOpId", newId(), "textContent", "x", "groupId", g), 409)))
			.isEqualTo("assignments.group_mismatch");
		// a student taken out of the group is no longer answered, not even by repeating the operation
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.lead(), body("memberIds", List.of(p.s2())), 200);
		assertThat(code(call(HttpMethod.POST, submissions(p, a), p.student1(), request, 409))).isEqualTo("assignments.no_group");
		assertThat(statusOf(HttpMethod.GET, sub(p, a, id), p.student1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, sub(p, a, id), p.guardian1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, sub(p, a, id), p.student2(), null)).isEqualTo(200);
	}

	@Test
	void aResubmissionIsTheGroupsAndFilesFollowTheGroup() throws Exception {
		Pf p = fixture("gs-files");
		UUID a = groupAssignment(p, "maxAttempts", 2);
		group(p, a, "Team 1", p.s1(), p.s2());
		UUID loner = group(p, a, "Team 2", p.s3());
		UUID photo = submissionPhoto(p.student1(), p.schoolId());
		UUID first = id(call(HttpMethod.POST, submissions(p, a), p.student1(),
				body("clientOpId", newId(), "mediaIds", List.of(photo), "mode", "DRAFT"), 201));
		assertThat(mediaUrlStatus(p.student2(), photo)).isEqualTo(200);
		// no guardian of a member opens the group's files, not even of the member who uploaded them
		assertThat(mediaUrlStatus(p.guardian1(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.guardian2(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.lead(), photo)).isEqualTo(404); // a draft is the group's
		assertThat(mediaUrlStatus(p.student3(), photo)).isEqualTo(404);
		call(HttpMethod.POST, sub(p, a, first) + "/submit", p.student2(), null, 200);
		assertThat(mediaUrlStatus(p.lead(), photo)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.student1(), photo)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.guardian1(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.guardian2(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.student3(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.assistant(), photo)).isEqualTo(404);

		review(p, a, first, p.lead(), "REQUEST_RESUBMISSION", "add a title", 200);
		JsonNode second = start(p, a, p.student2(), null, "with a title", "SUBMIT", 201);
		assertThat(second.get("attemptNumber").asInt()).isEqualTo(2);
		assertThat(code(start(p, a, p.student1(), null, "again", "DRAFT", 409))).isEqualTo("assignments.already_submitted");
		// the other group starts its own, apart
		assertThat(start(p, a, p.student3(), null, "ours", "SUBMIT", 201).get("groupId").asString()).isEqualTo(loner.toString());
		// a member who is taken out loses the files too
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + second.get("groupId").asString(), p.lead(), body("memberIds", List.of(p.s1())), 200);
		assertThat(mediaUrlStatus(p.student2(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.guardian2(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.student1(), photo)).isEqualTo(200);
	}

}
