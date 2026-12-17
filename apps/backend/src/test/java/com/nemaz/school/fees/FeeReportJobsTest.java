package com.nemaz.school.fees;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.reports.ReportCaps;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-34: the fee reports that run in the background make the very file the synchronous export makes (same code, same order), for a
 * whole school and for a campus; above the cap the CSV endpoint says where to go; and the file follows the permission.
 */
@IntegrationTest
class FeeReportJobsTest extends FeePaymentsTestSupport {

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@Autowired
	ReportCaps caps;

	@Autowired
	RoleAssignments roleAssignments;

	@AfterEach
	void restoreCap() {
		this.caps.syncRows(50_000);
	}

	private String syncCsv(Px p, Persona as, String path) throws Exception {
		var response = perform(HttpMethod.GET, p.api() + "/reports" + path, as, null).andReturn().getResponse();
		assertThat(response.getStatus()).as(path).isEqualTo(200);
		return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
	}

	private JsonNode view(Persona who, String path) throws Exception {
		return this.json.readTree(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).with(who.bearer())).andReturn().getResponse().getContentAsString());
	}

	private UUID startJob(Px p, Persona who, String type, Map<String, String> parameters, int status) throws Exception {
		Map<String, Object> request = new java.util.LinkedHashMap<>();
		request.put("type", type);
		request.put("parameters", parameters);
		String text = this.mvc.perform(post("/api/v1/schools/" + p.schoolId() + "/report-jobs").with(who.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(request)))
			.andExpect(status().is(status))
			.andReturn()
			.getResponse()
			.getContentAsString();
		return (status == 202) ? UUID.fromString(this.json.readTree(text).get("id").asString()) : null;
	}

	private JsonNode completed(Persona who, UUID job) {
		JsonNode[] last = new JsonNode[1];
		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
			last[0] = view(who, "/api/v1/report-jobs/" + job);
			assertThat(last[0].get("status").asString()).as(last[0].toString()).isEqualTo("COMPLETED");
		});
		return last[0];
	}

	private String download(Persona who, JsonNode job) throws Exception {
		JsonNode url = view(who, "/api/v1/media/" + job.get("mediaId").asString() + "/url");
		HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(URI.create(url.get("url").asString())).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertThat(response.statusCode()).isEqualTo(200);
		return new String(response.body(), StandardCharsets.UTF_8);
	}

	private void verifiedCash(Px p, UUID student, UUID invoice, long amount) throws Exception {
		JsonNode payment = record(p, p.bursar(), student, invoice, amount, true, 201);
		verify(p, p.manager(), UUID.fromString(payment.get("id").asString()), 200);
	}

	private UUID campus(Px p, String name, UUID... students) {
		UUID campus = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name) values (?, ?, ?)", campus, p.schoolId(), name);
		for (UUID student : students) {
			this.jdbc.update("update school_students set campus_id = ? where school_id = ? and student_id = ?", campus, p.schoolId(), student);
		}
		return campus;
	}

	@Test
	void theBackgroundFilesAreTheSynchronousFiles() throws Exception {
		Px p = payments("job-same");
		UUID abel = student(p.fx(), "Abel");
		UUID bete = student(p.fx(), "=HYPERLINK(\"x\")");
		UUID first = invoice(p, abel, 50_000);
		UUID second = invoice(p, bete, 30_000);
		invoice(p, abel, 7_000);
		verifiedCash(p, abel, first, 1_000);
		verifiedCash(p, bete, second, 2_500);
		java.time.LocalDate today = today(p.fx());

		Persona manager = p.manager();
		for (Object[] each : new Object[][] { { "FEE_ARREARS", "/arrears.csv", Map.of() },
				{ "FEE_CASH_BOOK", "/cash-book.csv", Map.of("from", today.minusDays(5).toString(), "to", today.toString()) },
				{ "FEE_RECEIPT_REGISTER", "/receipt-register.csv", Map.of() } }) {
			@SuppressWarnings("unchecked")
			Map<String, String> parameters = (Map<String, String>) each[2];
			String path = (String) each[1];
			String query = parameters.isEmpty() ? "" : "?from=" + parameters.get("from") + "&to=" + parameters.get("to");
			String sync = syncCsv(p, manager, path + query);
			UUID job = startJob(p, manager, (String) each[0], parameters, 202);
			String background = download(manager, completed(manager, job));
			assertThat(background).as(each[0].toString()).isEqualTo(sync);
			assertThat(background).contains("'=HYPERLINK").doesNotContain(",=HYPERLINK");
		}
		// both are audited as the same export, the background ones flagged
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action = 'fees.report.export' and metadata ->> 'background' = 'true'",
				Integer.class, p.schoolId())).isEqualTo(3);
		// the normalized parameters say exactly what was asked
		JsonNode book = view(manager, "/api/v1/schools/" + p.schoolId() + "/report-jobs").get("items");
		assertThat(book.toString()).contains("\"from\":\"" + today.minusDays(5) + "\"");
	}

	@Test
	void aCampusAdministratorsBackgroundFileHoldsTheirStudentsOnly() throws Exception {
		Px p = payments("job-campus");
		UUID north = student(p.fx(), "Northstudent");
		UUID south = student(p.fx(), "Southstudent");
		UUID northCampus = campus(p, "North", north);
		campus(p, "South", south);
		invoice(p, north, 10_000);
		invoice(p, south, 20_000);
		Persona northAdmin = this.personas.withRole("job-campus-north", "CAMPUS_ADMIN", AccessScope.campus(p.schoolId(), northCampus));

		String sync = syncCsv(p, northAdmin, "/arrears.csv");
		assertThat(sync).contains("Northstudent").doesNotContain("Southstudent");
		String background = download(northAdmin, completed(northAdmin, startJob(p, northAdmin, "FEE_ARREARS", Map.of(), 202)));
		assertThat(background).isEqualTo(sync);

		// the types they may ask for are the three fee reports and no more
		String types = view(northAdmin, "/api/v1/schools/" + p.schoolId() + "/report-jobs/types").toString();
		assertThat(types).contains("FEE_ARREARS").contains("FEE_CASH_BOOK").contains("FEE_RECEIPT_REGISTER").doesNotContain("ATTENDANCE_SUMMARY");

		// the role is revoked: the file they made is theirs no more, and nothing new is made
		UUID done = UUID.fromString(this.jdbc.queryForObject("select id from report_jobs where requested_by = ?", String.class, northAdmin.userId()));
		JsonNode finished = view(northAdmin, "/api/v1/report-jobs/" + done);
		this.roleAssignments.revokeAsSystem(northAdmin.userId(), "CAMPUS_ADMIN", AccessScope.campus(p.schoolId(), northCampus));
		this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/media/" + finished.get("mediaId").asString() + "/url").with(northAdmin.bearer())).andExpect(status().isNotFound());
		startJob(p, northAdmin, "FEE_ARREARS", Map.of(), 404);
	}

	@Test
	void aTooLargeDownloadSaysWhereToGoAndTheBackgroundReportHasNoCap() throws Exception {
		Px p = payments("job-cap");
		for (int i = 0; i < 3; i++) {
			invoice(p, student(p.fx(), "Capstudent" + i), 10_000);
		}
		this.caps.syncRows(2);
		var response = perform(HttpMethod.GET, p.api() + "/reports/arrears.csv", p.manager(), null).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(413);
		JsonNode problem = this.json.readTree(response.getContentAsString());
		assertThat(problem.get("code").asString()).isEqualTo("fee.report_too_large");
		assertThat(problem.get("backgroundReport").asString()).isEqualTo("FEE_ARREARS");
		assertThat(problem.get("detail").asString()).contains("Downloads");
		// the report that is below the cap still downloads
		this.caps.syncRows(50_000);
		String small = syncCsv(p, p.manager(), "/arrears.csv");

		this.caps.syncRows(2);
		String large = download(p.manager(), completed(p.manager(), startJob(p, p.manager(), "FEE_ARREARS", Map.of(), 202)));
		assertThat(large).isEqualTo(small);
		assertThat(large.split("\r\n")).hasSize(1 + 3);
	}

	@Test
	void aSchoolWithoutTheFeeModuleOrAMemberWithoutTheReportPermissionCannotAsk() throws Exception {
		Px p = payments("job-denied");
		Persona teacher = this.personas.personaFor("job-denied-teacher", this.personas.newTeacher(p.schoolId(), "job-denied-teacher"));
		startJob(p, teacher, "FEE_ARREARS", Map.of(), 403);
		assertThat(this.jdbc.queryForObject("select count(*) from report_jobs where requested_by = ?", Integer.class, teacher.userId())).isZero();
		// a cash book range the report refuses is refused at the start, as the endpoint refuses it
		startJob(p, p.manager(), "FEE_CASH_BOOK", Map.of("from", "2026-01-01", "to", "2027-12-31"), 400);
	}

}
