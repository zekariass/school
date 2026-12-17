package com.nemaz.school.assignments;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** One mark for the group, adjustable per member, and one result per student for the gradebook link (plan M17c). */
@IntegrationTest
class GroupMarkTest extends GroupTestSupport {

	@Autowired
	AssignmentMarks marks;

	private static String markUrl(Pf p, UUID assignment, UUID group) {
		return groupsUrl(p, assignment) + "/" + group + "/mark";
	}

	private Map<UUID, String> perStudent(UUID assignment) {
		return this.marks.studentMarks(assignment)
			.stream()
			.collect(Collectors.toMap(AssignmentStudentMark::studentId,
					(m) -> m.score().stripTrailingZeros().toPlainString() + (m.adjusted() ? "*" : "")));
	}

	private static Map<String, Object> adjustment(UUID student, Object score) {
		return body("studentId", student, "score", score);
	}

	@Test
	void aGroupHasOneMarkWithPerMemberAdjustmentsAndTheLinkGetsOnePerStudent() throws Exception {
		Pf p = fixture("mark-one");
		UUID a = groupAssignment(p);
		UUID g = group(p, a, "Team 1", p.s1(), p.s2(), p.s3());
		assertThat(this.marks.studentMarks(a)).isEmpty();
		JsonNode marked = call(HttpMethod.PUT, markUrl(p, a, g), p.lead(),
				body("score", new BigDecimal("7"), "adjustments", List.of(adjustment(p.s2(), new BigDecimal("9.25")))), 200);
		assertThat(marked.get("mark").get("score").decimalValue()).isEqualByComparingTo("7");
		assertThat(marked.get("mark").get("studentMarks")).hasSize(3);
		assertThat(perStudent(a)).containsExactlyInAnyOrderEntriesOf(Map.of(p.s1(), "7", p.s2(), "9.25*", p.s3(), "7"));
		// replaced as a whole
		call(HttpMethod.PUT, markUrl(p, a, g), p.co(), body("score", new BigDecimal("6.5")), 200);
		assertThat(perStudent(a)).containsExactlyInAnyOrderEntriesOf(Map.of(p.s1(), "6.5", p.s2(), "6.5", p.s3(), "6.5"));
		// a member who leaves loses their adjustment and their result
		call(HttpMethod.PUT, markUrl(p, a, g), p.lead(), body("score", new BigDecimal("5"), "adjustments", List.of(adjustment(p.s3(), 4))), 200);
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g, p.lead(), body("memberIds", List.of(p.s1(), p.s2())), 200);
		assertThat(perStudent(a)).containsExactlyInAnyOrderEntriesOf(Map.of(p.s1(), "5", p.s2(), "5"));
		assertThat(groupBy(p.lead(), p, a, g).get("mark").get("adjustments")).isEmpty();
		// a student who is no longer in the class has no result
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now(), left_reason = 'TRANSFERRED_CLASS' where class_id = ? and student_id = ?",
				p.classId(), p.s2());
		assertThat(perStudent(a)).containsOnlyKeys(p.s1());
		// taken back
		call(HttpMethod.DELETE, markUrl(p, a, g), p.lead(), null, 204);
		assertThat(this.marks.studentMarks(a)).isEmpty();
		assertThat(code(call(HttpMethod.DELETE, markUrl(p, a, g), p.lead(), null, 404))).isEqualTo("assignments.mark_not_found");
		// the children never read marks from here
		assertThat(absent(get(one(p, a), p.student1()), "mark")).isTrue();
		assertThat(absent(get(groupsUrl(p, a), p.student1()).get(0), "mark")).isTrue();
	}

	@Test
	void marksAreValidatedAndOnlyTheReviewingTeachersGiveThem() throws Exception {
		Pf p = fixture("mark-rules");
		UUID a = groupAssignment(p);
		UUID g = group(p, a, "Team 1", p.s1(), p.s2());
		for (String bad : List.of("-1", "7.125", "100000")) {
			assertThat(code(call(HttpMethod.PUT, markUrl(p, a, g), p.lead(), body("score", new BigDecimal(bad)), 400))).as(bad)
				.isEqualTo("assignments.mark_invalid");
		}
		assertThat(statusOf(HttpMethod.PUT, markUrl(p, a, g), p.lead(), body())).isEqualTo(400);
		assertThat(code(call(HttpMethod.PUT, markUrl(p, a, g), p.lead(), body("score", 5, "adjustments", List.of(adjustment(p.s3(), 1))), 400)))
			.isEqualTo("assignments.mark_member_invalid");
		assertThat(code(call(HttpMethod.PUT, markUrl(p, a, g), p.lead(),
				body("score", 5, "adjustments", List.of(adjustment(p.s1(), 1), adjustment(p.s1(), 2))), 400))).isEqualTo("assignments.mark_member_invalid");
		for (Persona who : List.of(p.mathsTeacher(), p.assistant(), p.admin(), p.student1(), p.guardian1())) {
			assertThat(code(call(HttpMethod.PUT, markUrl(p, a, g), who, body("score", 5), 403))).as(who.name()).isEqualTo("assignments.not_allowed");
			assertThat(statusOf(HttpMethod.DELETE, markUrl(p, a, g), who, null)).as(who.name()).isEqualTo(403);
		}
		assertThat(statusOf(HttpMethod.PUT, markUrl(p, a, g), p.otherTeacher(), body("score", 5))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PUT, markUrl(p, a, g), p.adminB(), body("score", 5))).isEqualTo(404);
		assertThat(code(call(HttpMethod.PUT, markUrl(p, a, newId()), p.lead(), body("score", 5), 404))).isEqualTo("assignments.group_not_found");
		// a draft assignment has no marks yet; one that is not group work has none at all
		UUID draft = groupAssignment(p, "mode", "DRAFT");
		UUID dg = group(p, draft, "Team 1", p.s1());
		assertThat(code(call(HttpMethod.PUT, markUrl(p, draft, dg), p.lead(), body("score", 5), 409))).isEqualTo("assignments.invalid_state");
		// a draft with a group and an extension is deleted with both
		extendGroup(p, draft, p.lead(), dg, in(java.time.Duration.ofDays(9)), null, "OTHER", 200);
		call(HttpMethod.DELETE, one(p, draft), p.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_groups where assignment_id = ?", Integer.class, draft)).isZero();
		UUID plain = assignment(p);
		assertThat(code(call(HttpMethod.PUT, markUrl(p, plain, g), p.lead(), body("score", 5), 409))).isEqualTo("assignments.not_group_work");
	}

}
