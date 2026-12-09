package com.nemaz.school.reportcards;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Report cards: issue from published results, immutability, replacement and revocation, who reads them, the second person. */
@IntegrationTest
class ReportCardApiTest extends ReportCardTestSupport {

	@Test
	void everythingIsOffUntilASchoolIsGivenTheFeatureAndThePermission() throws Exception {
		G g = g("rc-off");
		term1(g);
		for (Persona by : List.of(g.admin())) {
			assertThat(failure(HttpMethod.GET, documents(g), by, null, 403)).isEqualTo("reportcards.feature_disabled");
			assertThat(failure(HttpMethod.POST, reportCards(g), by, map("academicPeriodId", g.period1()), 403)).isEqualTo("reportcards.feature_disabled");
		}
		assertThat(failure(HttpMethod.GET, schoolUrl(g) + "/my-documents?studentId=" + g.a1(), g.gA1(), null, 403))
			.isEqualTo("reportcards.feature_disabled");
		// menus learn it without an error
		assertThat(get(documents(g) + "/capabilities", g.admin()).get("enabled").asBoolean()).isFalse();
		assertThat(statusOf(HttpMethod.GET, documents(g) + "/capabilities", g.lead(), null)).isEqualTo(403);
		this.configuration.setFeatureOverride("reportcards", SettingScope.school(g.schoolId()), true, null, this.personas.platformAdmin().userId());
		// teachers of the class, students and guardians never issue, sign or read the registry
		for (Persona denied : List.of(g.lead(), g.co(), g.mathsTeacher(), g.assistant(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.POST, reportCards(g), denied, map("academicPeriodId", g.period1()))).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, documents(g), denied, null)).isEqualTo(403);
		}
		// a guardian is not a member of the school: it does not exist for them on the staff paths
		for (Persona stranger : List.of(g.outsider(), g.otherAdmin(), g.gA1(), g.gPending(), g.gRevoked())) {
			assertThat(statusOf(HttpMethod.POST, reportCards(g), stranger, map("academicPeriodId", g.period1()))).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, documents(g), stranger, null)).isEqualTo(404);
		}
		JsonNode capabilities = get(documents(g) + "/capabilities", g.admin());
		assertThat(capabilities.get("canIssue").asBoolean()).isTrue();
		assertThat(capabilities.get("readyToIssue").asBoolean()).isTrue();
		assertThat(capabilities.get("secondSignatureRequired").asBoolean()).isFalse();
	}

	@Test
	void cardsAreMadeFromPublishedResultsOnlyAndRepeatingChangesNothing() throws Exception {
		Rc rc = schoolWithTerm1("rc-issue");
		G g = rc.g();
		// term 2 is marked but not published: nothing of it can be put on a card
		assertThat(failure(HttpMethod.POST, reportCards(g), g.admin(), map("academicPeriodId", g.period2()), 409)).isEqualTo("reportcards.nothing_to_issue");
		UUID newcomer = newStudentIn(g, g.class1A(), "Newcomer");
		JsonNode result = call(HttpMethod.POST, reportCards(g), g.admin(),
				map("academicPeriodId", g.period1(), "studentIds", List.of(g.a1(), g.a2(), newcomer)), 200);
		assertThat(itemOf(result, g.a1()).get("outcome").asString()).isEqualTo("ISSUED");
		assertThat(itemOf(result, g.a2()).get("outcome").asString()).isEqualTo("ISSUED");
		assertThat(itemOf(result, newcomer).get("outcome").asString()).isEqualTo("NO_PUBLISHED_RESULT");
		JsonNode again = issueCards(g, g.admin(), false);
		assertThat(itemOf(again, g.a1()).get("outcome").asString()).isEqualTo("ALREADY_ISSUED");
		assertThat(cardOf(again, g.a1())).isEqualTo(cardOf(result, g.a1()));
		assertThat(this.jdbc.queryForObject("select count(*) from school_documents where school_id = ?", Integer.class, g.schoolId())).isEqualTo(2);

		// the printed page: the period it is for, the published marks, total and average (rank: its own test)
		String text = textOf(pdf(cardOf(result, g.a1())));
		assertThat(text).contains("Abel", "Maths", "English", "70", "80", "150", "75.00", "Term 1", "1A", "Prepared by")
			.doesNotContain("Bethlehem", "Newcomer");

		// the registry says what exists, never what is in it
		JsonNode registry = get(documents(g) + "?type=REPORT_CARD&status=ISSUED&classId=" + g.class1A(), g.admin());
		assertThat(registry.get("items")).hasSize(2);
		for (JsonNode row : registry.get("items")) {
			assertThat(fields(row)).doesNotContain("snapshot", "average", "total", "rank", "marks", "verificationHash");
			assertThat(row.get("mediaId").asString()).isNotBlank();
		}
		JsonNode paged = get(documents(g) + "?limit=1", g.admin());
		assertThat(paged.get("items")).hasSize(1);
		JsonNode next = get(documents(g) + "?limit=1&cursor=" + paged.get("nextCursor").asString(), g.admin());
		assertThat(next.get("items")).hasSize(1);
		assertThat(next.get("items").get(0).get("id").asString()).isNotEqualTo(paged.get("items").get(0).get("id").asString());

		assertThat(failure(HttpMethod.POST, reportCards(g), g.admin(), map("academicPeriodId", UUID.randomUUID()), 400)).isEqualTo("reportcards.period_invalid");
		assertThat(failure(HttpMethod.POST, classUrl(g, UUID.randomUUID()) + "/report-cards", g.admin(), map("academicPeriodId", g.period1()), 404))
			.isEqualTo("reportcards.class_not_found");
		assertThat(failure(HttpMethod.POST, reportCards(g), g.admin(), map("academicPeriodId", g.period1(), "language", "fr"), 400))
			.isEqualTo("reportcards.language_unsupported");
	}

	@Test
	void anIssuedCardNeverChangesAndACorrectionSupersedesIt() throws Exception {
		Rc rc = schoolWithTerm1("rc-immutable");
		G g = rc.g();
		UUID first = cardOf(issueCards(g, g.admin(), false), g.a1());
		byte[] original = pdf(first);
		String token = tokenOf(original);
		JsonNode valid = verify(token);
		assertThat(valid.get("status").asString()).isEqualTo("VALID");

		// the marks change afterwards: the issued card, its snapshot and its hash do not
		this.jdbc.update("update period_grades set final_score = 99, override_reason_code = 'CORRECTION' where student_id = ? and subject_id = ?",
				g.a1(), g.maths());
		String sha = this.jdbc.queryForObject("select content_sha256 from school_documents where id = ?", String.class, first);
		assertThat(pdf(first)).isEqualTo(original);
		assertThat(this.jdbc.queryForObject("select encode(sha256(convert_to(snapshot, 'UTF8')), 'hex') from school_documents where id = ?", String.class, first))
			.isEqualTo(sha);

		// the database refuses to edit or delete what was issued, whoever tries
		for (String sql : List.of("update school_documents set snapshot = '{}' where id = ?", "update school_documents set student_id = prepared_by where id = ?",
				"update school_documents set verification_hash = repeat('0', 64) where id = ?", "update school_documents set status = 'CANCELLED' where id = ?",
				"update school_documents set issued_on = issued_on + 1 where id = ?", "delete from school_documents where id = ?")) {
			assertThatThrownBy(() -> this.jdbc.update(sql, first)).as(sql).isInstanceOf(org.springframework.dao.DataAccessException.class);
		}

		this.jdbc.update("update period_results set total_score = 179, average_score = 89.50 where student_id = ? and academic_period_id = ?", g.a1(), g.period1());
		UUID second = cardOf(issueCards(g, g.admin(), true), g.a1());
		assertThat(second).isNotEqualTo(first);
		assertThat(textOf(pdf(second))).contains("99", "179", "89.50");
		assertThat(document(g, first).get("status").asString()).isEqualTo("SUPERSEDED");
		assertThat(document(g, first).has("mediaId")).isFalse();
		assertThat(document(g, second).get("replacesId").asString()).isEqualTo(first.toString());
		assertThat(verify(token).get("status").asString()).isEqualTo("SUPERSEDED");
		assertThat(verify(tokenOf(pdf(second))).get("status").asString()).isEqualTo("VALID");

		call(HttpMethod.POST, documents(g) + "/" + second + "/revoke", g.admin(), map("reasonCode", "ISSUED_IN_ERROR"), 200);
		assertThat(verify(tokenOf(pdf(second))).get("status").asString()).isEqualTo("REVOKED");
		assertThat(failure(HttpMethod.POST, documents(g) + "/" + second + "/revoke", g.admin(), map("reasonCode", "FRAUD"), 409))
			.isEqualTo("reportcards.document_status");
		assertThat(get(schoolUrl(g) + "/my-documents?studentId=" + g.a1(), g.gA1())).isEmpty();
	}

	@Test
	void thePdfIsReadThroughItsDocumentOnlyByTheChildTheirGuardiansAndTheRegistryStaff() throws Exception {
		Rc rc = schoolWithTerm1("rc-access");
		G g = rc.g();
		UUID card = cardOf(issueCards(g, g.admin(), false), g.a1());
		UUID mediaId = UUID.fromString(document(g, card).get("mediaId").asString());

		for (Persona reader : List.of(g.studentA1(), g.gA1(), g.gA1Second(), g.admin(), rc.signer())) {
			assertThat(mediaStatus(mediaId, reader)).isEqualTo(200);
		}
		List<Persona> others = List.of(g.studentA2(), g.studentB1(), g.gA2(), g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.lead(),
				g.mathsTeacher(), g.teacherB(), g.outsider(), g.otherAdmin());
		for (Persona other : others) {
			assertThat(mediaStatus(mediaId, other)).as(other.name()).isEqualTo(404);
		}
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'media.read' and target_id = ?", Integer.class, mediaId))
			.isEqualTo(5);

		// the family's own list: the child only, through the same rule
		JsonNode mine = get(schoolUrl(g) + "/my-documents", g.studentA1());
		assertThat(mine).hasSize(1);
		assertThat(mine.get(0).get("mediaId").asString()).isEqualTo(mediaId.toString());
		assertThat(get(schoolUrl(g) + "/my-documents?studentId=" + g.a1(), g.gA1())).hasSize(1);
		for (Persona other : List.of(g.studentA2(), g.gA2(), g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.lead(), g.outsider(),
				g.otherAdmin(), g.admin())) {
			assertThat(failure(HttpMethod.GET, schoolUrl(g) + "/my-documents?studentId=" + g.a1(), other, null, 404)).as(other.name())
				.isEqualTo("reportcards.student_not_found");
		}
		// the card of one school does not exist under another
		assertThat(statusOf(HttpMethod.GET, "/api/v1/schools/" + g.otherSchool() + "/documents/" + card, g.otherAdmin(), null)).isIn(403, 404);

		// nobody uploads, replaces or deletes such a file
		Map<String, Object> upload = map("purpose", "REPORT", "filename", "x.pdf", "mimeType", "application/pdf", "sizeBytes", 100,
				"context", map("type", "SCHOOL", "id", g.schoolId()));
		assertThat(statusOf(HttpMethod.POST, "/api/v1/media/uploads", g.admin(), upload)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + mediaId, g.admin(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + mediaId, g.studentA2(), null)).isEqualTo(404);

		// a link that turns restricted stops working on the next call
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", g.gA1().userId());
		assertThat(mediaStatus(mediaId, g.gA1())).isEqualTo(404);
		// a child who transferred keeps their documents, and so do their guardians
		this.jdbc.update("update school_students set status = 'TRANSFERRED', left_on = current_date where school_id = ? and student_id = ?", g.schoolId(), g.a1());
		assertThat(mediaStatus(mediaId, g.gA1Second())).isEqualTo(200);
		this.jdbc.update("update school_students set status = 'WITHDRAWN' where school_id = ? and student_id = ?", g.schoolId(), g.a1());
		assertThat(mediaStatus(mediaId, g.gA1Second())).isEqualTo(404);
		// switching the feature off closes the files
		this.configuration.setFeatureOverride("reportcards", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(mediaStatus(mediaId, g.admin())).isEqualTo(404);
	}

	@Test
	void whenTheSchoolAsksForASecondPersonNothingIsIssuedUntilSomebodyElseSigns() throws Exception {
		Rc rc = schoolWithTerm1("rc-second");
		G g = rc.g();
		setting(g.schoolId(), "reportcards.second_signature_required", true);
		JsonNode result = issueCards(g, g.admin(), false);
		assertThat(itemOf(result, g.a1()).get("outcome").asString()).isEqualTo("AWAITING_SIGNATURE");
		UUID card = cardOf(result, g.a1());
		assertThat(document(g, card).get("status").asString()).isEqualTo("PENDING_SIGNATURE");
		assertThat(document(g, card).get("preparedByMe").asBoolean()).isTrue();
		assertThat(get(schoolUrl(g) + "/my-documents", g.studentA1())).isEmpty();
		assertThat(itemOf(issueCards(g, g.admin(), false), g.a1()).get("outcome").asString()).isEqualTo("ALREADY_PENDING");
		assertThat(sign(g, card, g.admin(), 409).get("code").asString()).isEqualTo("reportcards.signer_same_person");
		for (Persona other : List.of(g.lead(), g.studentA1())) {
			sign(g, card, other, 403);
		}
		for (Persona stranger : List.of(g.gA1(), g.otherAdmin())) {
			sign(g, card, stranger, 404);
		}

		var preview = perform(HttpMethod.GET, documents(g) + "/" + card + "/preview", rc.signer(), null).andReturn().getResponse();
		assertThat(preview.getStatus()).isEqualTo(200);
		assertThat(preview.getHeader("Cache-Control")).contains("no-store");
		// the slanted watermark is split up by position-sorted text extraction: its start is enough
		assertThat(textOf(preview.getContentAsByteArray())).contains("PREVIE", "Abel").doesNotContain("Scan to check");

		JsonNode signed = sign(g, card, rc.signer(), 200);
		assertThat(signed.get("status").asString()).isEqualTo("ISSUED");
		assertThat(textOf(pdf(card))).contains(this.jdbc.queryForObject("select signer_name from school_documents where id = ?", String.class, card));
		assertThat(get(schoolUrl(g) + "/my-documents", g.studentA1())).hasSize(1);
		assertThat(sign(g, card, rc.signer(), 409).get("code").asString()).isEqualTo("reportcards.document_status");

		// a pending card can be dropped
		UUID other = cardOf(result, g.a2());
		call(HttpMethod.POST, documents(g) + "/" + other + "/cancel", g.admin(), null, 200);
		assertThat(sign(g, other, rc.signer(), 409).get("code").asString()).isEqualTo("reportcards.document_status");
	}

	@Test
	void twoPeopleIssuingAtOnceMakeOneCardPerStudent() throws Exception {
		Rc rc = schoolWithTerm1("rc-race");
		G g = rc.g();
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<CompletableFuture<Integer>> calls = List.of(g.admin(), rc.signer())
				.stream()
				.map((by) -> CompletableFuture.supplyAsync(() -> {
					try {
						start.await(5, TimeUnit.SECONDS);
						return statusOf(HttpMethod.POST, reportCards(g), by, map("academicPeriodId", g.period1()));
					}
					catch (Exception ex) {
						throw new IllegalStateException(ex);
					}
				}, pool))
				.toList();
			start.countDown();
			for (CompletableFuture<Integer> call : calls) {
				assertThat(call.get(60, TimeUnit.SECONDS)).isEqualTo(200);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(this.jdbc.queryForList("select student_id, count(*) from school_documents where school_id = ? group by student_id", g.schoolId()))
			.hasSize(2)
			.allSatisfy((row) -> assertThat(((Number) row.get("count")).intValue()).isEqualTo(1));
	}

	@Test
	void aRepeatedRequestWithTheSameKeyIsAnsweredOnce() throws Exception {
		Rc rc = schoolWithTerm1("rc-idem");
		G g = rc.g();
		String key = UUID.randomUUID().toString();
		String body = this.json.writeValueAsString(map("academicPeriodId", g.period1(), "replace", true));
		String first = null;
		for (int i = 0; i < 2; i++) {
			var response = this.mvc
				.perform(MockMvcRequestBuilders.post(reportCards(g))
					.header("Idempotency-Key", key)
					.contentType(MediaType.APPLICATION_JSON)
					.content(body)
					.with(g.admin().bearer()))
				.andReturn()
				.getResponse();
			assertThat(response.getStatus()).isEqualTo(200);
			if (first == null) {
				first = response.getContentAsString();
			}
			else {
				// the replayed body is the stored one (the same values; the store does not keep the order of the keys)
				assertThat(this.json.readTree(response.getContentAsString())).isEqualTo(this.json.readTree(first));
			}
		}
		assertThat(this.jdbc.queryForObject("select count(*) from school_documents where school_id = ?", Integer.class, g.schoolId())).isEqualTo(2);
	}

	@Test
	void aRankIsPrintedOnAReportCardOnlyWhenFamiliesMaySeeIt() throws Exception {
		Rc rc = school("rc-rank");
		G g = rc.g();
		setting(g.schoolId(), "grading.rank.visibility", "STAFF");
		term1(g);
		UUID hidden = cardOf(issueCards(g, g.admin(), false), g.a1());
		assertThat(textOf(pdf(hidden))).doesNotContain("Rank", "2 / 2");
		setting(g.schoolId(), "grading.rank.visibility", "OWN");
		UUID shown = cardOf(issueCards(g, g.admin(), true), g.a1());
		assertThat(textOf(pdf(shown))).contains("Rank", "2 / 2");
	}

	@Test
	void aNameTheFontCannotPrintRefusesThatCardOnly() throws Exception {
		Rc rc = schoolWithTerm1("rc-glyph");
		G g = rc.g();
		this.jdbc.update("update users set given_name = ? where id = ?", "Abel 😀", g.a1());
		this.jdbc.update("update users set given_name = ?, display_name = ? where id = ?", "ቤተልሄም", "ቤተልሄም", g.a2());
		JsonNode result = issueCards(g, g.admin(), false);
		assertThat(itemOf(result, g.a1()).get("outcome").asString()).isEqualTo("UNPRINTABLE_TEXT");
		assertThat(itemOf(result, g.a2()).get("outcome").asString()).isEqualTo("ISSUED");
		assertThat(textOf(pdf(cardOf(result, g.a2())))).contains("ቤተልሄም");
		assertThat(this.jdbc.queryForObject("select count(*) from school_documents where student_id = ?", Integer.class, g.a1())).isZero();
	}

	@Test
	void theFamilyIsToldOncePerDocumentWithTheSchoolsNameOnly() throws Exception {
		Rc rc = schoolWithTerm1("rc-notify");
		G g = rc.g();
		issueCards(g, g.admin(), false);
		issueCards(g, g.admin(), false);
		String sql = "select title || ' | ' || coalesce(body, '') || ' | ' || coalesce(data::text, '') from notifications where user_id = ? and type_code = 'SCHOOL_DOCUMENT_ISSUED'";
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForList(sql, String.class, g.gA1().userId())).hasSize(1));
		assertThat(this.jdbc.queryForList(sql, String.class, g.studentA1().userId())).hasSize(1);
		String school = this.jdbc.queryForObject("select name from schools where id = ?", String.class, g.schoolId());
		String told = this.jdbc.queryForList(sql, String.class, g.gA1().userId()).getFirst();
		assertThat(told).contains(school, "/documents").contains("\"studentId\": \"" + g.a1() + "\"");
		// the id is random hex (it may hold the digits of a mark), so it is taken out before looking for the child's data
		assertThat(told.replace(g.a1().toString(), "")).doesNotContain("Abel", "Maths", "75");
		for (Persona nobody : List.of(g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.lead(), g.admin())) {
			assertThat(this.jdbc.queryForList(sql, String.class, nobody.userId())).as(nobody.name()).isEmpty();
		}
		com.nemaz.school.support.NotificationFanoutSupport.awaitFanout(this.jdbc, g.schoolId(), "SCHOOL_DOCUMENT_ISSUED");
	}

}
