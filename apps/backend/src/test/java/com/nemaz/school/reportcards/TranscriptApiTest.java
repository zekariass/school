package com.nemaz.school.reportcards;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Transcripts: two people, years and averages, the rank whatever the screen setting (D50), the data-only print, family requests. */
@IntegrationTest
class TranscriptApiTest extends ReportCardTestSupport {

	@Test
	void aTranscriptTakesTwoPeopleAndPrintsTheRankEvenWhenScreensHideIt() throws Exception {
		Rc rc = school("tr-two");
		G g = rc.g();
		// the school shows no rank on any screen: nothing is computed or stored
		setting(g.schoolId(), "grading.rank.visibility", "NONE");
		term1(g);
		term2(g);
		assertThat(this.jdbc.queryForObject("select count(*) from period_results where school_id = ? and class_rank is not null", Integer.class, g.schoolId()))
			.isZero();

		UUID id = prepareTranscript(g, g.a1(), g.admin(), "purpose", "TRANSFER");
		JsonNode pending = document(g, id);
		assertThat(pending.get("status").asString()).isEqualTo("PENDING_SIGNATURE");
		assertThat(pending.get("serialNo").asString()).isEqualTo("TR-000001");
		assertThat(pending.has("mediaId")).isFalse();
		// the preparer may look at it and drop it, not sign it; the second person may sign
		assertThat(can(pending)).containsExactlyInAnyOrder("preview", "cancel");
		assertThat(can(get(documents(g) + "/" + id, rc.signer()))).contains("sign", "preview", "cancel");
		assertThat(get(schoolUrl(g) + "/my-documents?studentId=" + g.a1(), g.gA1())).isEmpty();
		assertThat(sign(g, id, g.admin(), 409).get("code").asString()).isEqualTo("reportcards.signer_same_person");
		for (Persona other : List.of(g.lead(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.POST, documents(g) + "/" + id + "/sign", other, null)).isEqualTo(403);
		}
		for (Persona stranger : List.of(g.gA1(), g.outsider(), g.otherAdmin())) {
			assertThat(statusOf(HttpMethod.POST, documents(g) + "/" + id + "/sign", stranger, null)).isEqualTo(404);
		}
		assertThat(sign(g, id, rc.signer(), 200).get("status").asString()).isEqualTo("ISSUED");
		assertThat(can(document(g, id))).containsExactlyInAnyOrder("open", "preview", "replace", "revoke", "printData");

		byte[] pdf = pdf(id);
		String text = textOf(pdf);
		// Abel: Maths 70 and 61 (65.5), English 80 and 62 (71); totals 150, 123 and 136.5; averages 75.00, 61.50 and 68.25
		assertThat(text).contains("TRANSCRIPT", "TR-000001", "Abel", "Maths", "English", "70", "61", "65.5", "80", "62", "71", "150", "123", "136.5",
				"75.00", "61.50", "68.25", "Term 1", "Term 2", "AVE.", "Total", "Average", "Rank", "Conduct", "School seal", "Signature")
			.doesNotContain("Bethlehem");
		// the rank row: second of two in both terms and over the year
		assertThat(rowOf(text, "Rank")).contains("2 2 2");
		JsonNode checked = verify(tokenOf(pdf));
		assertThat(checked.get("status").asString()).isEqualTo("VALID");
		assertThat(checked.get("documentType").asString()).isEqualTo("TRANSCRIPT");
		// the registry and the family's list carry no rank
		assertThat(get(documents(g), g.admin()).toString()).doesNotContain("rank").doesNotContain("Rank");
		assertThat(get(schoolUrl(g) + "/my-documents", g.studentA1()).toString()).doesNotContain("rank").doesNotContain("Rank");
		// the screens still show none
		assertThat(get(schoolUrl(g) + "/grading/period-results?studentId=" + g.a1(), g.gA1()).toString()).doesNotContain("classRank");

		// the values alone, for pre-printed stationery: only for the issuer, only issued, shifted within bounds
		var data = perform(HttpMethod.GET, documents(g) + "/" + id + "/print-data?offsetXMm=2.5&offsetYMm=-3", g.admin(), null).andReturn().getResponse();
		assertThat(data.getStatus()).isEqualTo(200);
		assertThat(textOf(data.getContentAsByteArray())).contains("Abel", "68.25").doesNotContain("TRANSCRIPT", "Total", "TR-000001", "Signature");
		assertThat(failure(HttpMethod.GET, documents(g) + "/" + id + "/print-data?offsetXMm=300", g.admin(), null, 400)).isEqualTo("reportcards.offset_invalid");
		assertThat(statusOf(HttpMethod.GET, documents(g) + "/" + id + "/print-data", g.gA1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, documents(g) + "/" + id + "/preview", g.studentA1(), null)).isEqualTo(403);
	}

	/** The names of the {@code can} flags that are true. */
	private static List<String> can(JsonNode document) {
		JsonNode can = document.get("can");
		return java.util.stream.Stream.of("open", "preview", "sign", "cancel", "replace", "revoke", "printData")
			.filter((flag) -> can.get(flag).asBoolean())
			.toList();
	}

	private static String rowOf(String text, String label) {
		return text.lines().filter((line) -> line.strip().startsWith(label)).findFirst().orElse("").replaceAll("\\s+", " ");
	}

	@Test
	void aSingleTermYearLeavesTheAverageEmptyAndAnUnfinishedResultNeverAppears() throws Exception {
		Rc rc = school("tr-single");
		G g = rc.g();
		term1(g);
		// term 2 is entered and its marklists published, but the class's period results are not: the transcript must not show it
		published(g, g.class1A(), g.maths(), g.period2(), g.lead(), Map.of(g.a1(), 13, g.a2(), 17));
		UUID id = prepareTranscript(g, g.a1(), g.admin());
		sign(g, id, rc.signer(), 200);
		String text = textOf(pdf(id));
		assertThat(text).contains("Term 1", "Term 2", "70", "80", "75.00").doesNotContain("13", "136.5", "68.25");

		assertThat(failure(HttpMethod.POST, schoolUrl(g) + "/students/" + g.b1() + "/transcripts", g.admin(), map("purpose", "OTHER"), 409))
			.isEqualTo("reportcards.nothing_to_issue");
		assertThat(failure(HttpMethod.POST, schoolUrl(g) + "/students/" + g.a1() + "/transcripts", g.admin(),
				map("purpose", "OTHER", "academicYearIds", List.of(UUID.randomUUID())), 400)).isEqualTo("reportcards.year_invalid");
		assertThat(failure(HttpMethod.POST, schoolUrl(g) + "/students/" + UUID.randomUUID() + "/transcripts", g.admin(), map("purpose", "OTHER"), 404))
			.isEqualTo("reportcards.student_not_found");
		for (Persona denied : List.of(g.lead(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.POST, schoolUrl(g) + "/students/" + g.a1() + "/transcripts", denied, map("purpose", "OTHER"))).isEqualTo(403);
		}
		for (Persona stranger : List.of(g.gA1(), g.otherAdmin())) {
			assertThat(statusOf(HttpMethod.POST, schoolUrl(g) + "/students/" + g.a1() + "/transcripts", stranger, map("purpose", "OTHER"))).isEqualTo(404);
		}
	}

	@Test
	void aSignatureIsRefusedWhenTheResultsChangedAndAReplacementSupersedes() throws Exception {
		Rc rc = schoolWithTerm1("tr-change");
		G g = rc.g();
		UUID stale = prepareTranscript(g, g.a1(), g.admin());
		this.jdbc.update("update period_grades set final_score = 99, override_reason_code = 'CORRECTION' where student_id = ? and subject_id = ?",
				g.a1(), g.maths());
		assertThat(sign(g, stale, rc.signer(), 409).get("code").asString()).isEqualTo("reportcards.results_changed");
		call(HttpMethod.POST, documents(g) + "/" + stale + "/cancel", g.admin(), null, 200);

		UUID first = prepareTranscript(g, g.a1(), g.admin());
		sign(g, first, rc.signer(), 200);
		assertThat(failure(HttpMethod.POST, schoolUrl(g) + "/students/" + g.a2() + "/transcripts", g.admin(),
				map("purpose", "OTHER", "replacesDocumentId", first), 400)).isEqualTo("reportcards.replaces_invalid");
		String token = tokenOf(pdf(first));
		UUID second = prepareTranscript(g, g.a1(), g.admin(), "replacesDocumentId", first);
		// until the new one is signed the old one stays valid
		assertThat(verify(token).get("status").asString()).isEqualTo("VALID");
		sign(g, second, rc.signer(), 200);
		assertThat(verify(token).get("status").asString()).isEqualTo("SUPERSEDED");
		assertThat(document(g, second).get("serialNo").asString()).isEqualTo("TR-000003");
		assertThat(get(schoolUrl(g) + "/my-documents", g.studentA1())).hasSize(1);
	}

	@Test
	void aFamilyAsksOnceAndTheSchoolAnswersByIssuingOrDeclining() throws Exception {
		Rc rc = schoolWithTerm1("tr-request");
		G g = rc.g();
		String requests = schoolUrl(g) + "/transcript-requests";
		String mine = "/api/v1/me/documents/capabilities";
		JsonNode before = get(mine, g.gA1()).get("students");
		assertThat(before).hasSize(1);
		assertThat(before.get(0).get("studentId").asString()).isEqualTo(g.a1().toString());
		assertThat(before.get(0).get("schoolId").asString()).isEqualTo(g.schoolId().toString());
		assertThat(before.get(0).get("canRequestTranscript").asBoolean()).isTrue();
		for (Persona nobody : List.of(g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.lead(), g.admin(), g.outsider())) {
			assertThat(get(mine, nobody).get("students")).as(nobody.name()).isEmpty();
		}
		JsonNode asked = call(HttpMethod.POST, requests, g.gA1(), map("studentId", g.a1(), "purpose", "SCHOLARSHIP"), 201);
		assertThat(asked.get("status").asString()).isEqualTo("OPEN");
		assertThat(failure(HttpMethod.POST, requests, g.studentA1(), map("purpose", "OTHER"), 409)).isEqualTo("reportcards.request_exists");
		assertThat(get(mine, g.studentA1()).get("students").get(0).get("canRequestTranscript").asBoolean()).isFalse();
		for (Persona other : List.of(g.gA2(), g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.studentA2(), g.lead(), g.admin(),
				g.outsider(), g.otherAdmin())) {
			assertThat(failure(HttpMethod.POST, requests, other, map("studentId", g.a1(), "purpose", "OTHER"), 404)).as(other.name())
				.isEqualTo("reportcards.student_not_found");
		}
		assertThat(get(schoolUrl(g) + "/my-transcript-requests", g.studentA1())).hasSize(1);
		assertThat(statusOf(HttpMethod.GET, requests, g.gA1(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, requests, g.studentA1(), null)).isEqualTo(403);
		assertThat(get(requests + "?status=OPEN", g.admin()).get("items")).hasSize(1);

		UUID requestId = UUID.fromString(asked.get("id").asString());
		UUID id = prepareTranscript(g, g.a1(), g.admin(), "requestId", requestId);
		assertThat(get(requests + "?status=OPEN", g.admin()).get("items")).hasSize(1);
		sign(g, id, rc.signer(), 200);
		JsonNode fulfilled = get(requests + "?status=FULFILLED", g.admin()).get("items").get(0);
		assertThat(fulfilled.get("documentId").asString()).isEqualTo(id.toString());

		JsonNode second = call(HttpMethod.POST, requests, g.studentA1(), map("purpose", "OTHER"), 201);
		JsonNode declined = call(HttpMethod.POST, requests + "/" + second.get("id").asString() + "/decline", g.admin(),
				map("reasonCode", "DUPLICATE"), 200);
		assertThat(declined.get("status").asString()).isEqualTo("DECLINED");
		assertThat(failure(HttpMethod.POST, requests + "/" + second.get("id").asString() + "/decline", g.admin(), map("reasonCode", "OTHER"), 404))
			.isEqualTo("reportcards.request_not_found");
		assertThat(failure(HttpMethod.POST, schoolUrl(g) + "/students/" + g.a1() + "/transcripts", g.admin(),
				map("purpose", "OTHER", "requestId", requestId), 404)).isEqualTo("reportcards.request_not_found");
	}

}
