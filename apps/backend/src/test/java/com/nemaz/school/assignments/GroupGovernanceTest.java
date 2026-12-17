package com.nemaz.school.assignments;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ErasureResult.Outcome;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Export and erasure of a student's group membership, contributions and extension history (the M21a hook of assignments, M17c). */
@IntegrationTest
class GroupGovernanceTest extends GroupTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> "assignments".equals(h.module())).findFirst().orElseThrow();
	}

	private ErasureContext erasing(UUID user, UUID... heldSchools) {
		return new ErasureContext(Ids.newId(), user, user, Set.of(heldSchools));
	}

	private int count(String table, String where, Object... args) {
		return this.jdbc.queryForObject("select count(*) from " + table + " where " + where, Integer.class, args);
	}

	private record Setup(Pf p, UUID assignment, UUID group, UUID submission, UUID solo) {
	}

	private Setup setup(String label) throws Exception {
		Pf p = fixture(label);
		UUID a = groupAssignment(p);
		UUID g = group(p, a, "Team Blue", p.s1(), p.s2());
		extendGroup(p, a, p.lead(), g, in(Duration.ofDays(6)), null, "ILLNESS", 200);
		JsonNode draft = start(p, a, p.student1(), null, "our shared words", "DRAFT", 201);
		groupEdit(p, a, id(draft), p.student2(), "our shared words, more", 0, 200);
		call(HttpMethod.PUT, groupsUrl(p, a) + "/" + g + "/mark", p.lead(),
				body("score", new BigDecimal("7"), "adjustments", List.of(body("studentId", p.s1(), "score", new BigDecimal("8")))), 200);
		UUID solo = assignment(p);
		extendStudent(p, solo, p.lead(), p.s1(), in(Duration.ofDays(6)), null, "ABSENCE", 200);
		return new Setup(p, a, g, id(draft), solo);
	}

	@Test
	void anExportHoldsTheStudentsOwnMembershipAndDeadlinesNeverTheTeam() throws Exception {
		Setup s = setup("ggov-export");
		String json = this.json.writeValueAsString(hook().export(new DataSubject(s.p().s1())).data());
		assertThat(json).contains("Team Blue", "\"result\":\"8", "groupContributions", "CREATE", "extendedDeadlines", "ABSENCE");
		// not the shared work, not the teammate, and not the reason of the group's extension (it may be about a teammate)
		assertThat(json).doesNotContain("our shared words", "Bethlehem", s.p().s2().toString(), "ILLNESS");
		String teammate = this.json.writeValueAsString(hook().export(new DataSubject(s.p().s2())).data());
		assertThat(teammate).contains("Team Blue", "\"result\":\"7").doesNotContain("Abel", s.p().s1().toString(), "ABSENCE", "ILLNESS");
		assertThat(hook().export(new DataSubject(s.p().guardian1().userId())).isEmpty()).isTrue();
	}

	@Test
	void anErasureTakesTheStudentOutOfTheGroupAndAnEmptyGroupTakesItsWork() throws Exception {
		Setup s = setup("ggov-erase");
		UUID me = s.p().s1();
		ErasureResult result = hook().erase(erasing(me));
		assertThat(result.outcome()).isEqualTo(Outcome.ERASED);
		for (String table : List.of("assignment_group_members", "assignment_group_history", "submission_contributions", "assignment_extensions",
				"assignment_extension_history", "assignment_group_mark_adjustments")) {
			assertThat(count(table, "student_id = ?", me)).as(table).isZero();
		}
		// the team's shared work and the teammate stay
		assertThat(count("assignment_submissions", "id = ?", s.submission())).isEqualTo(1);
		assertThat(count("assignment_group_members", "group_id = ?", s.group())).isEqualTo(1);
		assertThat(count("assignment_extensions", "group_id = ?", s.group())).isEqualTo(1);
		assertThat(hook().erase(erasing(me)).outcome()).isEqualTo(Outcome.NOTHING_HELD);
		// the last member: the group and its work go too
		assertThat(hook().erase(erasing(s.p().s2())).outcome()).isEqualTo(Outcome.ERASED);
		assertThat(count("assignment_groups", "id = ?", s.group())).isZero();
		assertThat(count("assignment_submissions", "id = ?", s.submission())).isZero();
		assertThat(count("assignment_group_marks", "group_id = ?", s.group())).isZero();
		assertThat(count("assignments", "id = ?", s.assignment())).isEqualTo(1);
	}

	@Test
	void aHeldSchoolKeepsTheMembershipAndSaysSo() throws Exception {
		Setup s = setup("ggov-held");
		ErasureResult result = hook().erase(erasing(s.p().s1(), s.p().schoolId()));
		assertThat(result.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(count("assignment_group_members", "student_id = ?", s.p().s1())).isEqualTo(1);
		assertThat(count("assignment_extensions", "student_id = ?", s.p().s1())).isEqualTo(1);
		assertThat(count("submission_contributions", "student_id = ?", s.p().s1())).isEqualTo(1);
	}

	@Test
	void theDatabaseKeepsOneGroupPerStudentAndOneOwnerPerAttempt() throws Exception {
		Setup s = setup("ggov-db");
		Pf p = s.p();
		UUID other = group(p, s.assignment(), "Team Red");
		Persona extra = student(p, "Iyasu");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update(
				"insert into assignment_group_members (group_id, assignment_id, school_id, student_id) values (?, ?, ?, ?)", other, s.assignment(),
				p.schoolId(), p.s1()))
			.hasMessageContaining("assignment_group_members");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update(
				"insert into assignment_submissions (id, assignment_id, school_id, student_id, group_id, attempt_number) values (?, ?, ?, ?, ?, 9)", newId(),
				s.assignment(), p.schoolId(), extra.userId(), other))
			.hasMessageContaining("submission_owner_check");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update(
				"insert into assignment_group_members (group_id, assignment_id, school_id, student_id) values (?, ?, ?, ?)", other, s.solo(), p.schoolId(),
				extra.userId()))
			.hasMessageContaining("assignment_group_members");
		// the one effective deadline, asked directly: the group's for its members, the assignment's for others
		assertThat(this.jdbc.queryForObject("select assignment_effective_due(?, ?) > a.due_at from assignments a where a.id = ?", Boolean.class,
				s.assignment(), p.s2(), s.assignment())).isTrue();
		assertThat(this.jdbc.queryForObject("select assignment_effective_due(?, ?) = a.due_at from assignments a where a.id = ?", Boolean.class,
				s.assignment(), p.s3(), s.assignment())).isTrue();
	}

}
