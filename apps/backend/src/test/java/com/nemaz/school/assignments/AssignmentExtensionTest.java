package com.nemaz.school.assignments;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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

/**
 * Individual deadlines (plan M17c): the one effective deadline in every place that reads one (the late rule, the student's and
 * guardian's view, the calendar, the reminders), only for the student or group named; the teachers alone read the extension and its
 * reason, and classmates never learn of it.
 */
@IntegrationTest
class AssignmentExtensionTest extends GroupTestSupport {

	@Autowired
	AssignmentMaintenance maintenance;

	private static Instant at(JsonNode node, String field) {
		return Instant.parse(node.get(field).asString()).truncatedTo(ChronoUnit.MILLIS);
	}

	private static Instant ms(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MILLIS);
	}

	private JsonNode deadlineOf(Pf p, UUID assignment, Persona who, UUID student) throws Exception {
		return get(one(p, assignment), who).get("myDeadlines")
			.valueStream()
			.filter((d) -> d.get("studentId").asString().equals(student.toString()))
			.findFirst()
			.orElseThrow();
	}

	@Test
	void oneStudentsDeadlineMovesForThemOnlyAndEveryReaderAgrees() throws Exception {
		Pf p = fixture("ext-view");
		Instant due = in(Duration.ofDays(3));
		Instant extended = in(Duration.ofDays(5));
		UUID a = assignment(p, "dueAt", due.toString(), "allowLate", false, "title", "Report");
		JsonNode set = extendStudent(p, a, p.lead(), p.s1(), extended, null, "ILLNESS", 200);
		assertThat(set.get("reasonCode").asString()).isEqualTo("ILLNESS");

		// the student and their guardian see their own date, the classmate and their guardian the assignment's
		for (Persona who : List.of(p.student1(), p.guardian1())) {
			JsonNode mine = deadlineOf(p, a, who, p.s1());
			assertThat(at(mine, "dueAt")).isEqualTo(ms(extended));
			assertThat(mine.get("extended").asBoolean()).isTrue();
			assertThat(mine.get("accepting").asBoolean()).isTrue();
		}
		for (Persona who : List.of(p.student2(), p.guardian2())) {
			JsonNode theirs = deadlineOf(p, a, who, p.s2());
			assertThat(at(theirs, "dueAt")).isEqualTo(ms(due));
			assertThat(theirs.get("extended").asBoolean()).isFalse();
			// a classmate learns nothing: not the date, not the reason, not that there is one
			assertNoName(get(one(p, a), who), "ILLNESS", ms(extended).toString().substring(0, 19), p.s1().toString());
			assertNoName(get(base(p).replace("/assignments", "/classes/" + p.classId() + "/assignments"), who), "ILLNESS", p.s1().toString());
		}
		JsonNode teacherView = get(one(p, a), p.lead());
		assertThat(absent(teacherView, "myDeadlines")).isTrue();
		assertThat(at(teacherView, "dueAt")).isEqualTo(ms(due));

		// the calendar: each their own date
		assertThat(dueInCalendar(p.student1(), a, "")).isEqualTo(ms(extended));
		assertThat(dueInCalendar(p.guardian1(), a, "")).isEqualTo(ms(extended));
		assertThat(dueInCalendar(p.guardian1(), a, "&studentId=" + p.s1())).isEqualTo(ms(extended));
		assertThat(dueInCalendar(p.student2(), a, "")).isEqualTo(ms(due));
		assertThat(dueInCalendar(p.guardian2(), a, "")).isEqualTo(ms(due));
		assertThat(dueInCalendar(p.lead(), a, "")).isEqualTo(ms(due));

		// past the original deadline: only the extended student can still hand in, and is not late
		this.clock.advance(Duration.ofDays(4));
		assertThat(get(one(p, a), p.student1()).get("acceptingSubmissions").asBoolean()).isTrue();
		assertThat(get(one(p, a), p.student2()).get("acceptingSubmissions").asBoolean()).isFalse();
		assertThat(studentEntry(p, a, p.student1(), p.s1()).get("canStartAttempt").asBoolean()).isTrue();
		assertThat(studentEntry(p, a, p.student2(), p.s2()).get("canStartAttempt").asBoolean()).isFalse();
		assertThat(studentEntry(p, a, p.guardian1(), p.s1()).get("canStartAttempt").asBoolean()).isTrue();
		assertThat(code(start(p, a, p.student2(), null, "late", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		assertThat(submitText(p, a, p.student1(), "in my time").get("late").asBoolean()).isFalse();
	}

	private Instant dueInCalendar(Persona who, UUID assignment, String query) throws Exception {
		String from = this.clock.instant().minus(Duration.ofDays(1)).toString();
		String to = this.clock.instant().plus(Duration.ofDays(20)).toString();
		JsonNode page = get("/api/v1/calendar?from=" + from + "&to=" + to + "&sources=ASSIGNMENT" + query, who);
		List<JsonNode> mine = new ArrayList<>();
		page.get("items").forEach((i) -> {
			if (i.get("id").asString().equals("ASSIGNMENT:" + assignment)) {
				mine.add(i);
			}
		});
		assertThat(mine).as(who.name()).hasSize(1);
		return at(mine.getFirst(), "startAt");
	}

	private JsonNode studentEntry(Pf p, UUID assignment, Persona who, UUID student) throws Exception {
		return get(p.api() + "/students/" + student + "/assignments", who).get("items")
			.valueStream()
			.filter((e) -> e.get("assignment").get("id").asString().equals(assignment.toString()))
			.findFirst()
			.orElseThrow();
	}

	@Test
	void theLateRuleUsesTheExtendedDates() throws Exception {
		Pf p = fixture("ext-late");
		UUID a = assignment(p, "dueAt", in(Duration.ofDays(3)).toString(), "lateUntil", in(Duration.ofDays(4)).toString());
		UUID b = assignment(p, "dueAt", in(Duration.ofDays(3)).toString(), "lateUntil", in(Duration.ofDays(4)).toString());
		extendStudent(p, a, p.co(), p.s1(), in(Duration.ofDays(5)), in(Duration.ofDays(6)), "TECHNICAL_PROBLEM", 200);
		extendStudent(p, b, p.co(), p.s1(), in(Duration.ofDays(5)), null, "ABSENCE", 200);
		this.clock.advance(Duration.ofHours(24 * 5 + 12)); // after the extended due date, inside the extended late window
		assertThat(submitText(p, a, p.student1(), "mine").get("late").asBoolean()).isTrue();
		assertThat(code(start(p, a, p.student2(), null, "x", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		// without a new last day for late work the assignment's applies, which has passed
		assertThat(code(start(p, b, p.student1(), null, "x", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		// open-ended late work stays open-ended
		this.clock.reset();
		UUID open = assignment(p);
		extendStudent(p, open, p.lead(), p.s1(), in(Duration.ofDays(5)), null, "OTHER", 200);
		this.clock.advance(Duration.ofDays(30));
		assertThat(submitText(p, open, p.student1(), "much later").get("late").asBoolean()).isTrue();
	}

	@Test
	void anExtensionMayReopenAMissedDeadlineAndTakingItBackClosesItAgain() throws Exception {
		Pf p = fixture("ext-reopen");
		UUID a = assignment(p, "allowLate", false);
		this.clock.advance(Duration.ofDays(4)); // missed
		assertThat(code(start(p, a, p.student1(), null, "x", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		JsonNode ext = extendStudent(p, a, p.lead(), p.s1(), in(Duration.ofDays(2)), null, "SUPPORT_NEEDS", 200);
		UUID draft = id(start(p, a, p.student1(), null, "now", "DRAFT", 201));
		assertThat(code(start(p, a, p.student2(), null, "x", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		call(HttpMethod.DELETE, extensionsUrl(p, a) + "/" + ext.get("id").asString(), p.lead(), null, 204);
		assertThat(code(call(HttpMethod.POST, submissions(p, a) + "/" + draft + "/submit", p.student1(), null, 409))).isEqualTo("assignments.past_due");
		extendStudent(p, a, p.lead(), p.s1(), in(Duration.ofDays(2)), null, "SUPPORT_NEEDS", 200);
		call(HttpMethod.POST, submissions(p, a) + "/" + draft + "/submit", p.student1(), null, 200);
	}

	@Test
	void whatAnExtensionMayBeAndWhoMaySetAndReadIt() throws Exception {
		Pf p = fixture("ext-rules");
		UUID a = assignment(p, "dueAt", in(Duration.ofDays(3)).toString());
		UUID strict = assignment(p, "allowLate", false);
		Instant later = in(Duration.ofDays(5));
		assertThat(code(extendStudent(p, a, p.lead(), p.s1(), in(Duration.ofHours(-1)), null, "OTHER", 400))).isEqualTo("assignments.extension_in_past");
		assertThat(code(extendStudent(p, a, p.lead(), p.s1(), in(Duration.ofDays(2)), null, "OTHER", 400))).isEqualTo("assignments.extension_not_later");
		assertThat(code(extendStudent(p, a, p.lead(), p.s1(), later, in(Duration.ofDays(4)), "OTHER", 400))).isEqualTo("assignments.extension_late_invalid");
		assertThat(code(extendStudent(p, strict, p.lead(), p.s1(), later, in(Duration.ofDays(6)), "OTHER", 400))).isEqualTo("assignments.extension_late_invalid");
		assertThat(code(call(HttpMethod.PUT, extensionsUrl(p, a), p.lead(), body("dueAt", later.toString(), "reasonCode", "OTHER"), 400)))
			.isEqualTo("assignments.extension_target_invalid");
		assertThat(code(extendGroup(p, a, p.lead(), newId(), later, null, "OTHER", 400))).isEqualTo("assignments.extension_target_invalid");
		assertThat(statusOf(HttpMethod.PUT, extensionsUrl(p, a), p.lead(), body("studentId", p.s1(), "dueAt", later.toString(), "reasonCode", "BECAUSE")))
			.isEqualTo(400);
		assertThat(code(extendStudent(p, a, p.lead(), p.o1(), later, null, "OTHER", 404))).isEqualTo("assignments.student_not_found");
		UUID targeted = assignment(p, "targetStudentIds", List.of(p.s2()));
		assertThat(code(extendStudent(p, targeted, p.lead(), p.s1(), later, null, "OTHER", 404))).isEqualTo("assignments.student_not_found");
		UUID none = assignment(p, "dueAt", null);
		assertThat(code(extendStudent(p, none, p.lead(), p.s1(), later, null, "OTHER", 409))).isEqualTo("assignments.no_deadline");
		// before publishing it can be set already
		UUID draft = assignment(p, "mode", "DRAFT");
		extendStudent(p, draft, p.lead(), p.s1(), later, null, "OTHER", 200);

		JsonNode set = extendStudent(p, a, p.lead(), p.s1(), later, null, "ILLNESS", 200);
		for (Persona who : List.of(p.mathsTeacher(), p.assistant(), p.admin(), p.student1(), p.student2(), p.guardian1())) {
			assertThat(code(extendStudent(p, a, who, p.s1(), later, null, "OTHER", 403))).as(who.name()).isEqualTo("assignments.not_allowed");
			assertThat(statusOf(HttpMethod.GET, extensionsUrl(p, a), who, null)).as(who.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, extensionsUrl(p, a) + "/history", who, null)).as(who.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.DELETE, extensionsUrl(p, a) + "/" + set.get("id").asString(), who, null)).as(who.name()).isEqualTo(403);
		}
		for (Persona who : List.of(p.otherTeacher(), p.adminB(), p.restricted(), p.otherStudent())) {
			assertThat(statusOf(HttpMethod.GET, extensionsUrl(p, a), who, null)).as(who.name()).isEqualTo(404);
		}
		JsonNode list = get(extensionsUrl(p, a), p.co());
		assertThat(list.get("items")).hasSize(1);
		assertThat(list.get("items").get(0).get("studentId").asString()).isEqualTo(p.s1().toString());
		assertThat(statusOf(HttpMethod.DELETE, extensionsUrl(p, a) + "/" + newId(), p.lead(), null)).isEqualTo(404);
		call(HttpMethod.POST, one(p, a) + "/archive", p.lead(), null, 200);
		assertThat(code(extendStudent(p, a, p.lead(), p.s1(), later, null, "OTHER", 409))).isEqualTo("assignments.invalid_state");
	}

	@Test
	void everyChangeIsRecordedAndOnlyTheStudentAndTheirGuardiansAreTold() throws Exception {
		Pf p = fixture("ext-told");
		UUID a = assignment(p, "title", "SECRET-TITLE");
		Instant five = in(Duration.ofDays(5));
		extendStudent(p, a, p.lead(), p.s1(), five, null, "ILLNESS", 200);
		extendStudent(p, a, p.lead(), p.s1(), five, null, "ILLNESS", 200); // the same again is not a change
		JsonNode changed = extendStudent(p, a, p.co(), p.s1(), in(Duration.ofDays(7)), null, "ABSENCE", 200);
		call(HttpMethod.DELETE, extensionsUrl(p, a) + "/" + changed.get("id").asString(), p.lead(), null, 204);
		settle(p, a);
		JsonNode history = get(extensionsUrl(p, a) + "/history", p.lead()).get("items");
		assertThat(history.findValuesAsString("action")).containsExactly("REMOVED", "CHANGED", "SET");
		JsonNode change = history.get(1);
		assertThat(change.get("actorId").asString()).isEqualTo(p.co().userId().toString());
		assertThat(change.get("reasonCode").asString()).isEqualTo("ABSENCE");
		assertThat(at(change, "newDueAt")).isAfter(at(change, "oldDueAt"));
		for (Persona told : List.of(p.student1(), p.guardian1())) {
			List<String> mail = inbox(told.userId(), "ASSIGNMENT_DEADLINE_CHANGED");
			assertThat(mail).as(told.name()).hasSize(3);
			mail.forEach((m) -> assertThat(m).doesNotContain("SECRET", "ILLNESS", "ABSENCE", "Abel").contains("/assignments/" + a));
		}
		for (Persona silent : List.of(p.student2(), p.student3(), p.guardian2(), p.restricted(), p.revoked(), p.pending(), p.lead(), p.co())) {
			assertThat(inbox(silent.userId(), "ASSIGNMENT_DEADLINE_CHANGED")).as(silent.name()).isEmpty();
		}
		// nothing to tell before the assignment is published
		UUID draft = assignment(p, "mode", "DRAFT");
		extendStudent(p, draft, p.lead(), p.s2(), in(Duration.ofDays(5)), null, "OTHER", 200);
		settle(p, draft);
		assertThat(inbox(p.student2().userId(), "ASSIGNMENT_DEADLINE_CHANGED")).isEmpty();
	}

	@Test
	void remindersFollowEachStudentsOwnDeadline() throws Exception {
		Pf p = fixture("ext-due");
		UUID a = assignment(p, "dueAt", in(Duration.ofDays(3)).toString());
		extendStudent(p, a, p.lead(), p.s1(), in(Duration.ofDays(6)), null, "OTHER", 200);
		settle(p, a);
		this.clock.advance(Duration.ofHours(55)); // seventeen hours before the assignment's deadline
		this.maintenance.dueSoon();
		settle(p, a);
		for (Persona told : List.of(p.student2(), p.guardian2(), p.student3())) {
			assertThat(inbox(told.userId(), "ASSIGNMENT_DUE_SOON")).as(told.name()).hasSize(1);
		}
		for (Persona notYet : List.of(p.student1(), p.guardian1())) {
			assertThat(inbox(notYet.userId(), "ASSIGNMENT_DUE_SOON")).as(notYet.name()).isEmpty();
		}
		this.clock.advance(Duration.ofHours(72)); // seventeen hours before the extended deadline
		this.maintenance.dueSoon();
		this.maintenance.dueSoon(); // once, whatever the number of runs
		settle(p, a);
		for (Persona told : List.of(p.student1(), p.guardian1())) {
			assertThat(inbox(told.userId(), "ASSIGNMENT_DUE_SOON")).as(told.name()).hasSize(1);
		}
		for (Persona once : List.of(p.student2(), p.guardian2())) {
			assertThat(inbox(once.userId(), "ASSIGNMENT_DUE_SOON")).as(once.name()).hasSize(1);
		}
	}

	@Test
	void aGroupsExtensionIsForItsMembersAndAGroupAssignmentHasNoStudentExtensions() throws Exception {
		Pf p = fixture("ext-group");
		Instant due = in(Duration.ofDays(3));
		Instant extended = in(Duration.ofDays(6));
		UUID a = groupAssignment(p, "dueAt", due.toString(), "allowLate", false);
		UUID g1 = group(p, a, "Team 1", p.s1(), p.s2());
		group(p, a, "Team 2", p.s3());
		assertThat(code(extendStudent(p, a, p.lead(), p.s1(), extended, null, "OTHER", 400))).isEqualTo("assignments.extension_target_invalid");
		assertThat(code(extendGroup(p, a, p.lead(), newId(), extended, null, "OTHER", 404))).isEqualTo("assignments.group_not_found");
		extendGroup(p, a, p.lead(), g1, extended, null, "SUPPORT_NEEDS", 200);
		settle(p, a);
		for (Persona told : List.of(p.student1(), p.student2(), p.guardian1(), p.guardian2())) {
			assertThat(inbox(told.userId(), "ASSIGNMENT_DEADLINE_CHANGED")).as(told.name()).hasSize(1);
		}
		assertThat(inbox(p.student3().userId(), "ASSIGNMENT_DEADLINE_CHANGED")).isEmpty();
		assertThat(deadlineOf(p, a, p.student2(), p.s2()).get("extended").asBoolean()).isTrue();
		assertThat(deadlineOf(p, a, p.guardian1(), p.s1()).get("extended").asBoolean()).isTrue();
		assertThat(deadlineOf(p, a, p.student3(), p.s3()).get("extended").asBoolean()).isFalse();
		assertThat(dueInCalendar(p.student2(), a, "")).isEqualTo(ms(extended));
		assertThat(dueInCalendar(p.student3(), a, "")).isEqualTo(ms(due));
		assertThat(groupBy(p.lead(), p, a, g1).get("extension").get("reasonCode").asString()).isEqualTo("SUPPORT_NEEDS");
		assertNoName(get(groupsUrl(p, a), p.student2()), "SUPPORT_NEEDS");

		this.clock.advance(Duration.ofDays(4));
		assertThat(code(start(p, a, p.student3(), null, "x", "SUBMIT", 409))).isEqualTo("assignments.past_due");
		UUID draft = id(start(p, a, p.student2(), null, "ours", "DRAFT", 201));
		assertThat(call(HttpMethod.POST, submissions(p, a) + "/" + draft + "/submit", p.student1(), null, 200).get("late").asBoolean()).isFalse();
		// the group's deadline is the group's: a member who leaves the group leaves it behind
		call(HttpMethod.PATCH, groupsUrl(p, a) + "/" + g1, p.lead(), body("memberIds", List.of(p.s1())), 200);
		assertThat(deadlineOf(p, a, p.student2(), p.s2()).get("extended").asBoolean()).isFalse();
		assertThat(deadlineOf(p, a, p.student1(), p.s1()).get("extended").asBoolean()).isTrue();
	}

}
