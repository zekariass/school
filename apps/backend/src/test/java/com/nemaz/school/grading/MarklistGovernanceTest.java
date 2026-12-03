package com.nemaz.school.grading;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a for the M40 records: the export holds the student's own published period results (a rank only where the school lets the
 * student see it) and the changes made to their published results (never the note); the erasure removes period results and proposals
 * with the marks and keeps the append-only ledger of amendments; retention removes the ledger too, in its own transaction.
 */
@IntegrationTest
class MarklistGovernanceTest extends MarklistTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	List<RetentionPurge> purges;

	@Autowired
	CacheManager caches;

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("grading")).findFirst().orElseThrow();
	}

	private RetentionPurge purge() {
		return this.purges.stream().filter((p) -> p.module().equals("grading")).findFirst().orElseThrow();
	}

	/** Maths published (a1 70, a2 90), the class's period results published, and an approved amendment of a1's mark to 95. */
	private Published amended(G g) throws Exception {
		Published p = publishedMaths(g, g.lead(), Map.of(g.a1(), 70, g.a2(), 90));
		computeResults(g, g.class1A(), g.period1(), g.lead());
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/publish", g.lead(), map("academicPeriodId", g.period1()), 200);
		String url = marklists(g, g.class1A()) + "/" + p.marklist() + "/amendments";
		UUID id = id(call(HttpMethod.POST, url, g.lead(), map("studentId", g.a1(), "target", "RESULT", "assessmentId", p.assessment(), "newScore", 95, "reasonCode",
				"MARKING_ERROR", "note", "recounted the pages"), 201));
		call(HttpMethod.POST, url + "/" + id + "/approve", g.admin(), null, 200);
		return p;
	}

	private int rows(String table, UUID student) {
		return this.jdbc.queryForObject("select count(*) from " + table + " where student_id = ?", Integer.class, student);
	}

	@Test
	void theExportHoldsOwnPublishedPeriodResultsAndAmendmentsButAnOwnRankOnlyUnderOwn() throws Exception {
		G g = g("mgov1");
		setting(g.schoolId(), "grading.rank.visibility", "OWN");
		amended(g);
		JsonNode export = this.json.valueToTree(hook().export(new DataSubject(g.a1())).data());
		assertThat(export.get("publishedPeriodResults")).hasSize(1);
		JsonNode result = export.get("publishedPeriodResults").get(0);
		assertThat(result.get("averageScore").asString()).isEqualTo("95.00");
		assertThat(result.get("classRank").asInt()).isEqualTo(1);
		assertThat(result.get("classSize").asInt()).isEqualTo(2);
		assertThat(export.get("amendmentsToPublishedResults")).hasSize(1);
		JsonNode change = export.get("amendmentsToPublishedResults").get(0);
		assertThat(change.get("oldScore").asString()).isEqualTo("70.00");
		assertThat(change.get("newScore").asString()).isEqualTo("95.00");
		assertThat(change.get("reason").asString()).isEqualTo("MARKING_ERROR");
		// not the note, not the classmate
		assertThat(export.toString()).doesNotContain("recounted").doesNotContain(g.a2().toString());
		// where the school shows no rank to families the export has none either
		setting(g.schoolId(), "grading.rank.visibility", "STAFF");
		JsonNode staffOnly = this.json.valueToTree(hook().export(new DataSubject(g.a1())).data());
		assertThat(staffOnly.get("publishedPeriodResults").get(0).get("classRank")).isNull();
		assertThat(staffOnly.get("publishedPeriodResults").get(0).get("classSize")).isNull();
	}

	@Test
	void theErasureRemovesPeriodResultsAndProposalsAndKeepsTheLedger() throws Exception {
		G g = g("mgov2");
		setting(g.schoolId(), "grading.rank.visibility", "OWN");
		Published p = amended(g);
		// a pending proposal for a1 as well
		this.jdbc.update("""
				insert into result_amendment_requests (school_id, marklist_id, student_id, target_type, assessment_id, new_score, reason_code, requested_by)
				values (?, ?, ?, 'RESULT', ?, 50, 'OTHER', ?)""", g.schoolId(), p.marklist(), g.a1(), p.assessment(), g.leadId());
		assertThat(rows("period_results", g.a1())).isEqualTo(1);
		assertThat(rows("result_amendment_requests", g.a1())).isEqualTo(2);
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), g.a1(), g.a1(), Set.of()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.PARTLY_RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(rows("assessment_results", g.a1())).isZero();
		assertThat(rows("period_grades", g.a1())).isZero();
		assertThat(rows("period_results", g.a1())).isZero();
		assertThat(rows("result_amendment_requests", g.a1())).isZero();
		assertThat(rows("result_amendments", g.a1())).isEqualTo(1);
		// the classmate keeps everything
		assertThat(rows("period_results", g.a2())).isEqualTo(1);
		assertThat(rows("period_grades", g.a2())).isEqualTo(1);
	}

	@Test
	void retentionRemovesTheLedgerWithTheMarksOfAFormerStudentAndOnlyThen() throws Exception {
		G g = g("mgov3");
		setting(g.schoolId(), "grading.rank.visibility", "OWN");
		amended(g);
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = cast(? as date) where student_id = ?", LocalDate.now().minusYears(30).toString(), g.a1());
		purge().purgeExpired();
		assertThat(rows("result_amendments", g.a1())).isEqualTo(1);
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		assertThat(purge().purgeExpired()).isGreaterThanOrEqualTo(1);
		assertThat(rows("result_amendments", g.a1())).isZero();
		assertThat(rows("period_results", g.a1())).isZero();
		assertThat(rows("assessment_results", g.a1())).isZero();
		// the enrolled classmate keeps theirs
		assertThat(rows("period_results", g.a2())).isEqualTo(1);
		assertThat(rows("assessment_results", g.a2())).isEqualTo(1);
	}

}
