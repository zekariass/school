package com.nemaz.school.grading;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.RandomIds;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

/**
 * Amendments of a published marklist: a reason and a second person, applied only on approval, recomputed, recorded in an append-only
 * ledger, told to the family without marks, and never visible in an audit row or notification as text.
 */
@IntegrationTest
class AmendmentTest extends MarklistTestSupport {

	private Published setup(G g) throws Exception {
		return publishedMaths(g, g.lead(), Map.of(g.a1(), 70, g.a2(), 90));
	}

	private String amendments(G g, UUID marklist) {
		return marklists(g, g.class1A()) + "/" + marklist + "/amendments";
	}

	private JsonNode propose(G g, Published p, Persona by, UUID student, Object score, int status) throws Exception {
		return call(HttpMethod.POST, amendments(g, p.marklist()), by,
				map("studentId", student, "target", "RESULT", "assessmentId", p.assessment(), "newScore", score, "reasonCode", "MARKING_ERROR", "note", "recounted the pages"), status);
	}

	private List<JsonNode> amended(UUID user) {
		List<JsonNode> out = new java.util.ArrayList<>();
		for (Map<String, Object> row : this.jdbc.queryForList("select title, body, data::text as data from notifications where user_id = ? and type_code = 'RESULT_AMENDED'", user)) {
			out.add(this.json.valueToTree(row));
		}
		return out;
	}

	private void settleAmended(G g) {
		await().atMost(java.time.Duration.ofSeconds(30)).pollInterval(java.time.Duration.ofMillis(50)).until(() -> this.jdbc.queryForObject("""
				select count(*) from event_publication where completion_date is null and event_type like '%.grading.%'
				  and position(?::text in serialized_event::text) > 0""", Integer.class, g.schoolId().toString()) == 0);
		com.nemaz.school.support.NotificationFanoutSupport.awaitFanout(this.jdbc, g.schoolId(), "RESULT_AMENDED");
	}

	@Test
	void aMarkChangesOnlyWhenAnotherPersonApprovesAndEverythingFollows() throws Exception {
		G g = g("am-result");
		setting(g.schoolId(), "grading.rank.visibility", "OWN");
		Published p = setup(g);
		computeResults(g, g.class1A(), g.period1(), g.lead());
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/publish", g.lead(), map("academicPeriodId", g.period1()), 200);
		assertThat(get(g.grading() + "/period-results", g.studentA1()).get(0).get("classRank").asInt()).isEqualTo(2);
		JsonNode proposal = propose(g, p, g.lead(), g.a1(), 95, 201);
		UUID id = id(proposal);
		assertThat(proposal.get("status").asString()).isEqualTo("PENDING");
		// nothing changed yet
		assertThat(dec(get(g.grading() + "/results", g.studentA1()).get("items").get(0).get("score"))).isEqualByComparingTo("70");
		// the requester and the other teachers cannot decide
		for (Persona p2 : List.of(g.lead(), g.mathsTeacher(), g.co())) {
			assertThat(statusOf(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", p2, null)).isEqualTo(403);
			assertThat(statusOf(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/reject", p2, null)).isEqualTo(403);
		}
		JsonNode done = call(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", g.admin(), null, 200);
		assertThat(done.get("status").asString()).isEqualTo("APPROVED");
		assertThat(done.get("decidedBy").asString()).isEqualTo(g.admin().userId().toString());
		assertThat(dec(done.get("oldScore"))).isEqualByComparingTo("70");
		assertThat(dec(done.get("newScore"))).isEqualByComparingTo("95");
		assertThat(done.get("newLabel").asString()).isNotBlank();
		// the mark, the period line, the period result and the rank all follow
		assertThat(dec(get(g.grading() + "/results", g.studentA1()).get("items").get(0).get("score"))).isEqualByComparingTo("95");
		assertThat(dec(get(g.grading() + "/period-grades", g.studentA1()).get(0).get("score"))).isEqualByComparingTo("95");
		JsonNode result = get(g.grading() + "/period-results", g.studentA1()).get(0);
		assertThat(dec(result.get("averageScore"))).isEqualByComparingTo("95");
		assertThat(result.get("classRank").asInt()).isEqualTo(1);
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", g.admin(), null, 409)).isEqualTo("grading.amendment_decided");
		// the ledger has one row with both people, the values and a reason code
		Map<String, Object> ledger = this.jdbc.queryForMap("select amended_by, approved_by, old_score, new_score, reason_code from result_amendments where request_id = ?", id);
		assertThat(ledger.get("amended_by")).isEqualTo(g.leadId());
		assertThat(ledger.get("approved_by")).isEqualTo(g.admin().userId());
		assertThat(ledger.get("reason_code")).isEqualTo("MARKING_ERROR");
		// the list shows the request with its values
		assertThat(get(amendments(g, p.marklist()), g.mathsTeacher())).hasSize(1);
		assertThat(statusOf(HttpMethod.GET, amendments(g, p.marklist()), g.englishTeacher(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, amendments(g, p.marklist()), g.studentA1(), null)).isEqualTo(403);
	}

	@Test
	void theFamilyIsToldThatAResultChangedAndNeverTheMarks() throws Exception {
		G g = g("am-notify");
		Published p = setup(g);
		UUID id = id(propose(g, p, g.lead(), g.a1(), 95, 201));
		call(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", g.admin(), null, 200);
		settleAmended(g);
		for (UUID user : List.of(g.a1(), g.gA1().userId(), g.gA1Second().userId())) {
			List<JsonNode> inbox = amended(user);
			assertThat(inbox).hasSize(1);
			String text = inbox.get(0).get("title").asString() + " " + inbox.get(0).get("body").asString();
			assertThat(text).contains("Maths");
			assertThat(RandomIds.removed(text)).doesNotContain("95").doesNotContain("70").doesNotContain("recounted").doesNotContain("MARKING_ERROR");
		}
		// not to the other child's family, a restricted link or a guardian without academics
		for (UUID user : List.of(g.a2(), g.gA2().userId(), g.gRestricted().userId(), g.gNoAcademics().userId(), g.gRevoked().userId(), g.gPending().userId())) {
			assertThat(amended(user)).isEmpty();
		}
		// a rejected proposal tells nobody
		UUID second = id(propose(g, p, g.lead(), g.a2(), 50, 201));
		call(HttpMethod.POST, amendments(g, p.marklist()) + "/" + second + "/reject", g.admin(), null, 200);
		settleAmended(g);
		assertThat(amended(g.a2())).isEmpty();
	}

	@Test
	void thePeriodScoreCanBeAmendedToo() throws Exception {
		G g = g("am-period");
		Published p = setup(g);
		JsonNode line = get(g.grading() + "/period-grades", g.studentA1()).get(0);
		assertThat(dec(line.get("score"))).isEqualByComparingTo("70");
		UUID id = id(call(HttpMethod.POST, amendments(g, p.marklist()), g.mathsTeacher(),
				map("studentId", g.a1(), "target", "PERIOD_GRADE", "newScore", 82.5, "reasonCode", "RECHECK"), 201));
		call(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", g.admin(), null, 200);
		assertThat(dec(get(g.grading() + "/period-grades", g.studentA1()).get(0).get("score"))).isEqualByComparingTo("82.5");
		// the marks of the assessment stay as they were; the override survives a recomputation
		assertThat(dec(get(g.grading() + "/results", g.studentA1()).get("items").get(0).get("score"))).isEqualByComparingTo("70");
		assertThat(this.jdbc.queryForObject("select count(*) from result_amendments where student_id = ? and target_type = 'PERIOD_GRADE'", Integer.class, g.a1())).isEqualTo(1);
	}

	@Test
	void theSamePersonCannotProposeAndDecide() throws Exception {
		G g = g("am-same");
		Published p = setup(g);
		UUID id = id(propose(g, p, g.admin(), g.a1(), 95, 201));
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", g.admin(), null, 409)).isEqualTo("grading.approver_same_person");
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/reject", g.admin(), null, 409)).isEqualTo("grading.approver_same_person");
		assertThat(dec(get(g.grading() + "/results", g.studentA1()).get("items").get(0).get("score"))).isEqualByComparingTo("70");
		// the database refuses it too
		assertThat(catchThrowable(() -> this.databaseAdmin.jdbc().update("update result_amendment_requests set status = 'APPROVED', decided_by = requested_by, decided_at = now() where id = ?", id))).isNotNull();
		Persona second = this.personas.schoolAdmin(g.schoolId(), "am-same-admin2");
		call(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", second, null, 200);
	}

	@Test
	void aProposalIsCheckedWhenMadeAndWhenDecided() throws Exception {
		G g = g("am-checks");
		Published p = setup(g);
		// the marklist of English is open, not published: nothing to amend
		UUID plan = activePlan(g, g.class1A(), g.english(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		UUID draft = openMarklist(g, g.class1A(), g.english(), g.period1(), g.lead());
		assertThat(plan).isNotNull();
		assertThat(failure(HttpMethod.POST, amendments(g, draft), g.lead(), map("studentId", g.a1(), "target", "PERIOD_GRADE", "newScore", 50, "reasonCode", "OTHER"), 409))
			.isEqualTo("grading.marklist_not_published");
		// a score above the maximum, no change, a result that does not exist, a malformed target
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()), g.lead(), map("studentId", g.a1(), "target", "RESULT", "assessmentId", p.assessment(), "newScore", 101,
				"reasonCode", "OTHER"), 400)).isEqualTo("grading.score_out_of_range");
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()), g.lead(), map("studentId", g.a1(), "target", "RESULT", "assessmentId", p.assessment(), "newScore", 70,
				"reasonCode", "OTHER"), 400)).isEqualTo("grading.amendment_no_change");
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()), g.lead(), map("studentId", g.a1(), "target", "RESULT", "newScore", 60, "reasonCode", "OTHER"), 400))
			.isEqualTo("grading.amendment_invalid");
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()), g.lead(), map("studentId", g.a1(), "target", "PERIOD_GRADE", "assessmentId", p.assessment(), "newScore", 60,
				"reasonCode", "OTHER"), 400)).isEqualTo("grading.amendment_invalid");
		UUID student = this.personas.newStudent(g.schoolId(), "Late");
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()), g.lead(), map("studentId", student, "target", "RESULT", "assessmentId", p.assessment(), "newScore", 60,
				"reasonCode", "OTHER"), 404)).isEqualTo("grading.result_not_found");
		assertThat(statusOf(HttpMethod.POST, amendments(g, p.marklist()), g.lead(), map("studentId", g.a1(), "target", "RESULT", "assessmentId", p.assessment(), "newScore", 60))).isEqualTo(400);
		// one open proposal per result
		propose(g, p, g.lead(), g.a1(), 80, 201);
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()), g.mathsTeacher(), map("studentId", g.a1(), "target", "RESULT", "assessmentId", p.assessment(),
				"newScore", 85, "reasonCode", "OTHER"), 409)).isEqualTo("grading.amendment_pending");
		// who may propose: the people who write the subject; not the English teacher, an assistant, a student, a guardian, another school
		for (int status : List.of(404)) {
			assertThat(statusOf(HttpMethod.POST, amendments(g, p.marklist()), g.englishTeacher(), map("studentId", g.a1(), "target", "PERIOD_GRADE", "newScore", 60, "reasonCode", "OTHER")))
				.isEqualTo(status);
		}
		for (Persona denied : List.of(g.assistant(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.POST, amendments(g, p.marklist()), denied, map("studentId", g.a1(), "target", "PERIOD_GRADE", "newScore", 60, "reasonCode", "OTHER")))
				.isEqualTo(403);
		}
		for (Persona denied : List.of(g.gA1(), g.outsider(), g.otherAdmin())) {
			assertThat(statusOf(HttpMethod.POST, amendments(g, p.marklist()), denied, map("studentId", g.a1(), "target", "PERIOD_GRADE", "newScore", 60, "reasonCode", "OTHER")))
				.isIn(403, 404);
		}
		// a proposal made before the marklist was taken back cannot be approved while it is a draft again
		UUID open = id(propose(g, p, g.mathsTeacher(), g.a2(), 60, 201));
		call(HttpMethod.POST, marklists(g, g.class1A()) + "/" + p.marklist() + "/unpublish", g.admin(), map("reasonCode", "OTHER"), 200);
		assertThat(failure(HttpMethod.POST, amendments(g, p.marklist()) + "/" + open + "/approve", g.admin(), null, 409)).isEqualTo("grading.marklist_not_published");
		// a proposal of another marklist's id is not found
		assertThat(statusOf(HttpMethod.POST, amendments(g, draft) + "/" + open + "/reject", g.admin(), null)).isEqualTo(404);
	}

	@Test
	void theLedgerIsAppendOnlyAndTheAuditCarriesNoText() throws Exception {
		G g = g("am-ledger");
		Published p = setup(g);
		UUID id = id(propose(g, p, g.lead(), g.a1(), 95, 201));
		call(HttpMethod.POST, amendments(g, p.marklist()) + "/" + id + "/approve", g.admin(), null, 200);
		UUID row = this.jdbc.queryForObject("select id from result_amendments where request_id = ?", UUID.class, id);
		assertThat(catchThrowable(() -> this.databaseAdmin.jdbc().update("update result_amendments set new_score = 1 where id = ?", row))).hasMessageContaining("result_amendments is append-only");
		assertThat(catchThrowable(() -> this.databaseAdmin.jdbc().update("delete from result_amendments where id = ?", row))).hasMessageContaining("result_amendments is append-only");
		// the audit trail has ids and codes: no note, no mark
		List<String> audit = this.jdbc.queryForList("select action || ' ' || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ? and action like 'grading.amendment.%'",
				String.class, g.schoolId());
		assertThat(audit).hasSize(2);
		for (String line : audit) {
			assertThat(line).doesNotContain("recounted").doesNotContain("Abel");
		}
		// the proposal's note is read by the graders of the subject only
		assertThat(get(amendments(g, p.marklist()), g.mathsTeacher()).get(0).get("note").asString()).isEqualTo("recounted the pages");
	}

}
