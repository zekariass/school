package com.nemaz.school.assignments;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Forming the groups of a group assignment (plan M17c): only the assignment's reviewing teachers, members of the class, one group per
 * student, the school's size cap, a history of every change, and what each person reads of the groups.
 */
@IntegrationTest
class AssignmentGroupTest extends GroupTestSupport {

	@Test
	void onlyTheReviewingTeachersFormGroupsAndTheRulesAreEnforced() throws Exception {
		Pf p = fixture("grp-form");
		UUID a = groupAssignment(p);
		JsonNode g1 = call(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "Team 1", "memberIds", List.of(p.s1(), p.s2())), 201);
		assertThat(g1.get("name").asString()).isEqualTo("Team 1");
		assertThat(g1.get("memberCount").asInt()).isEqualTo(2);
		assertThat(g1.get("handInStatus").asString()).isEqualTo("NOT_STARTED");
		assertThat(g1.get("members").findValuesAsString("displayName")).containsExactlyInAnyOrder("Abel", "Bethlehem");
		// the co-teacher forms groups too
		call(HttpMethod.POST, groupsUrl(p, a), p.co(), body("name", "Team 2", "memberIds", List.of(p.s3())), 201);
		// everybody else who sees the assignment is told it is not theirs; others do not see it
		Object forbidden = body("name", "Nope", "memberIds", List.of());
		for (Persona who : List.of(p.mathsTeacher(), p.assistant(), p.admin(), p.student1(), p.guardian1())) {
			assertThat(code(call(HttpMethod.POST, groupsUrl(p, a), who, forbidden, 403))).as(who.name()).isEqualTo("assignments.not_allowed");
		}
		assertThat(statusOf(HttpMethod.POST, groupsUrl(p, a), p.restricted(), forbidden)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, groupsUrl(p, a), p.otherTeacher(), forbidden)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, groupsUrl(p, a), p.adminB(), forbidden)).isEqualTo(404);
		// the label, the members, the size, one group per student
		assertThat(code(call(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "  ", "memberIds", List.of()), 400))).isEqualTo("assignments.group_name_invalid");
		assertThat(statusOf(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "x".repeat(41), "memberIds", List.of()))).isEqualTo(400);
		assertThat(code(call(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "TEAM 1", "memberIds", List.of()), 409))).isEqualTo("assignments.group_name_taken");
		assertThat(code(call(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "Team 3", "memberIds", List.of(p.s1())), 409)))
			.isEqualTo("assignments.student_in_other_group");
		for (UUID outsider : List.of(p.o1(), p.formerClassStudent().userId(), p.withdrawnStudent().userId(), UUID.randomUUID())) {
			assertThat(code(call(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "Team 4", "memberIds", List.of(outsider)), 400)))
				.as(outsider.toString())
				.isEqualTo("assignments.group_member_invalid");
		}
		setting(p.schoolId(), "assignments.group.max_size", 2);
		Persona extra = student(p, "Gelila");
		assertThat(code(call(HttpMethod.POST, groupsUrl(p, a), p.lead(), body("name", "Team 5", "memberIds", List.of(extra.userId(), UUID.randomUUID(), p.s3())), 400)))
			.isEqualTo("assignments.group_too_large");
		JsonNode view = get(one(p, a), p.lead());
		assertThat(view.get("groupMaxSize").asInt()).isEqualTo(2);
		assertThat(view.get("groupWork").asBoolean()).isTrue();
		// an assignment that is not group work has no groups
		UUID plain = assignment(p);
		assertThat(code(call(HttpMethod.POST, groupsUrl(p, plain), p.lead(), body("name", "Team 1", "memberIds", List.of()), 409))).isEqualTo("assignments.not_group_work");
		assertThat(get(groupsUrl(p, plain), p.lead())).isEmpty();
		// the default size is six
		Pf q = fixture("grp-size");
		UUID b = groupAssignment(q);
		assertThat(get(one(q, b), q.lead()).get("groupMaxSize").asInt()).isEqualTo(6);
	}

	@Test
	void membersChangeWithAHistoryAndAGroupWithWorkIsNeverDeleted() throws Exception {
		Pf p = fixture("grp-change");
		UUID a = groupAssignment(p);
		UUID g = group(p, a, "Team 1", p.s1());
		UUID other = group(p, a, "Team 2", p.s3());
		// rename and add Bethlehem; Chala cannot join while she is in Team 2
		JsonNode changed = call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.lead(), body("name", "Red", "memberIds", List.of(p.s1(), p.s2())), 200);
		assertThat(changed.get("name").asString()).isEqualTo("Red");
		assertThat(changed.get("memberCount").asInt()).isEqualTo(2);
		assertThat(code(call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.lead(), body("memberIds", List.of(p.s1(), p.s3())), 409)))
			.isEqualTo("assignments.student_in_other_group");
		assertThat(code(call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.lead(), body("name", "team 2"), 409))).isEqualTo("assignments.group_name_taken");
		assertThat(statusOf(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.student1(), body("name", "Mine"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.PATCH, groupsUrl(p, a) + "/" + UUID.randomUUID(), p.lead(), body("name", "Mine"))).isEqualTo(404);
		// the first hand-in: afterwards a change is still the teacher's, and says so in the history
		submitText(p, a, p.student1(), "our work");
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.co(), body("memberIds", List.of(p.s1())), 200);
		assertThat(code(call(HttpMethod.DELETE, groupsUrl(p, a) + "/" + g, p.lead(), null, 409))).isEqualTo("assignments.group_has_work");
		JsonNode history = get(groupsUrl(p, a) + "/history", p.lead());
		List<String> actions = history.get("items").findValuesAsString("action");
		assertThat(actions).contains("GROUP_CREATED", "GROUP_RENAMED", "MEMBER_ADDED", "MEMBER_REMOVED");
		long afterHandIn = history.get("items").valueStream().filter((h) -> h.get("afterHandIn").asBoolean()).count();
		assertThat(afterHandIn).isEqualTo(1); // only the removal came after the hand-in
		// the history carries ids and actions, never a label or a name
		assertNoName(history, "Red", "Team", "Abel", "Bethlehem");
		for (Persona blind : List.of(p.student1(), p.guardian1(), p.assistant(), p.admin(), p.mathsTeacher())) {
			assertThat(statusOf(HttpMethod.GET, groupsUrl(p, a) + "/history", blind, null)).as(blind.name()).isEqualTo(403);
		}
		// a group without work can be deleted
		call(HttpMethod.DELETE, groupsUrl(p, a) + "/" + other, p.lead(), null, 204);
		assertThat(groupBy(p.lead(), p, a, other)).isNull();
		assertThat(get(groupsUrl(p, a) + "/history", p.lead()).get("items").findValuesAsString("action")).contains("GROUP_DELETED");
		// one group per student is also the database's rule: a deleted group frees its members
		group(p, a, "Team 9", p.s3());
	}

	@Test
	void everybodyReadsOnlyTheirPartOfTheGroups() throws Exception {
		Pf p = fixture("grp-read");
		UUID a = groupAssignment(p);
		UUID g1 = group(p, a, "Team 1", p.s1(), p.s2());
		group(p, a, "Team 2", p.s3());
		call(HttpMethod.PUT, groupsUrl(p, a) + "/" + g1 + "/mark", p.lead(), body("score", 8.5), 200);
		// the reviewing teachers: everything
		for (Persona teacher : List.of(p.lead(), p.co())) {
			JsonNode all = get(groupsUrl(p, a), teacher);
			assertThat(all).hasSize(2);
			JsonNode first = groupBy(teacher, p, a, g1);
			assertThat(first.get("members")).hasSize(2);
			assertThat(first.get("mark").get("score").decimalValue().doubleValue()).isEqualTo(8.5);
		}
		// a student: their own group with its members' names, no mark
		JsonNode mine = get(groupsUrl(p, a), p.student1());
		assertThat(mine).hasSize(1);
		assertThat(mine.get(0).get("members").findValuesAsString("displayName")).containsExactlyInAnyOrder("Abel", "Bethlehem");
		assertThat(absent(mine.get(0), "mark")).isTrue();
		assertThat(absent(mine.get(0), "extension")).isTrue();
		assertNoName(mine, "Chala", "Team 2");
		JsonNode chala = get(groupsUrl(p, a), p.student3());
		assertThat(chala).hasSize(1);
		assertThat(chala.get(0).get("name").asString()).isEqualTo("Team 2");
		assertNoName(chala, "Abel", "Bethlehem", "Team 1");
		// a guardian: the group of their own child with that child only
		JsonNode guardian = get(groupsUrl(p, a), p.guardian1());
		assertThat(guardian).hasSize(1);
		assertThat(guardian.get(0).get("name").asString()).isEqualTo("Team 1");
		assertThat(guardian.get(0).get("memberCount").asInt()).isEqualTo(1);
		assertThat(guardian.get(0).get("members").findValuesAsString("displayName")).containsExactly("Abel");
		assertNoName(guardian, "Bethlehem", p.s2().toString(), "Chala");
		assertThat(absent(guardian.get(0), "mark")).isTrue();
		assertNoName(get(groupsUrl(p, a), p.guardian2()), "Abel");
		// people who see the assignment but not the children's groups read nothing; the others do not see the assignment at all
		for (Persona blank : List.of(p.assistant(), p.admin(), p.mathsTeacher())) {
			assertThat(get(groupsUrl(p, a), blank)).as(blank.name()).isEmpty();
		}
		for (Persona blind : List.of(p.restricted(), p.revoked(), p.pending(), p.otherTeacher(), p.otherStudent(), p.otherGuardian(), p.formerClassStudent())) {
			assertThat(statusOf(HttpMethod.GET, groupsUrl(p, a), blind, null)).as(blind.name()).isEqualTo(404);
		}
		assertThat(statusOf(HttpMethod.GET, groupsUrl(p, a), p.adminB(), null)).isEqualTo(404);
		// a classmate who is in no group reads an empty list
		Persona loner = student(p, "Hanna");
		assertThat(get(groupsUrl(p, a), loner)).isEmpty();
		// a student taken out of their group no longer reads it
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g1, p.lead(), body("memberIds", List.of(p.s1())), 200);
		assertThat(get(groupsUrl(p, a), p.student2())).isEmpty();
		assertThat(get(groupsUrl(p, a), p.guardian2())).isEmpty();
	}

	@Test
	void groupWorkIsSetBeforePublishingAndFixedAfterwards() throws Exception {
		Pf p = fixture("grp-switch");
		UUID draft = assignment(p, "mode", "DRAFT");
		assertThat(get(one(p, draft), p.lead()).get("groupWork").asBoolean()).isFalse();
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("groupWork", true), 200);
		UUID g = group(p, draft, "Team 1", p.s1(), p.s2());
		// a student the assignment no longer addresses leaves their group
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("targetStudentIds", List.of(p.s1())), 200);
		assertThat(groupBy(p.lead(), p, draft, g).get("memberCount").asInt()).isEqualTo(1);
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("assignToAll", true), 200);
		assertThat(code(call(HttpMethod.PATCH, one(p, draft), p.lead(), body("groupWork", false), 409))).isEqualTo("assignments.groups_exist");
		call(HttpMethod.DELETE, groupsUrl(p, draft) + "/" + g, p.lead(), null, 204);
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("groupWork", false), 200);
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("groupWork", true), 200);
		call(HttpMethod.POST, one(p, draft) + "/publish", p.lead(), null, 200);
		assertThat(code(call(HttpMethod.PATCH, one(p, draft), p.lead(), body("groupWork", false), 409))).isEqualTo("assignments.published_locked");
		// the same value is not a change
		call(HttpMethod.PATCH, one(p, draft), p.lead(), body("groupWork", true, "title", "Same"), 200);
		// groups of a published assignment can still be formed (and of an archived one not)
		group(p, draft, "Team 2", p.s2());
		call(HttpMethod.POST, one(p, draft) + "/archive", p.lead(), null, 200);
		assertThat(code(call(HttpMethod.POST, groupsUrl(p, draft), p.lead(), body("name", "Late", "memberIds", List.of()), 409))).isEqualTo("assignments.invalid_state");
	}

}
