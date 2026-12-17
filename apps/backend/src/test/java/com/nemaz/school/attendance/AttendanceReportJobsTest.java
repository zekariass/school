package com.nemaz.school.attendance;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.reports.ReportCaps;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-34: the attendance reports in the background make the file of the synchronous CSV export, under the same rights (a teacher for
 * their own class, readers for the school), and above the cap the endpoint points to the background report.
 */
@IntegrationTest
class AttendanceReportJobsTest extends AttendanceTestSupport {

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@Autowired
	ReportCaps caps;

	@AfterEach
	void restoreCap() {
		this.caps.syncRows(50_000);
	}

	private Setup withHistory(String label) throws Exception {
		Setup s = setup(label);
		setting(s.schoolId(), "attendance.lock_after_hours", 720);
		take(s, s.lead(), rollBody(today().minusDays(1), true, mark(s.s1(), "ABSENT", null, null, null)), 200);
		take(s, s.lead(), rollBody(today(), true), 200);
		return s;
	}

	private String sync(Setup s, Persona who, String path) throws Exception {
		var response = this.mvc.perform(MockMvcRequestBuilders.get(s.api() + path).with(who.bearer())).andReturn().getResponse();
		assertThat(response.getStatus()).as(path).isEqualTo(200);
		return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
	}

	private UUID start(Setup s, Persona who, String type, Map<String, String> parameters, int status) throws Exception {
		Map<String, Object> request = new LinkedHashMap<>();
		request.put("type", type);
		request.put("parameters", parameters);
		String text = this.mvc.perform(MockMvcRequestBuilders.post(s.api() + "/report-jobs").with(who.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(request)))
			.andExpect(status().is(status))
			.andReturn()
			.getResponse()
			.getContentAsString();
		return (status == 202) ? UUID.fromString(this.json.readTree(text).get("id").asString()) : null;
	}

	private String file(Persona who, UUID job) throws Exception {
		JsonNode[] last = new JsonNode[1];
		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
			last[0] = this.json.readTree(this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/report-jobs/" + job).with(who.bearer())).andReturn().getResponse().getContentAsString());
			assertThat(last[0].get("status").asString()).as(last[0].toString()).isEqualTo("COMPLETED");
		});
		JsonNode url = this.json.readTree(this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/media/" + last[0].get("mediaId").asString() + "/url").with(who.bearer()))
			.andReturn().getResponse().getContentAsString());
		HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(URI.create(url.get("url").asString())).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		return new String(response.body(), StandardCharsets.UTF_8);
	}

	@Test
	void theSummaryInTheBackgroundIsTheCsvExport() throws Exception {
		Setup s = withHistory("Report job school");
		this.jdbc.update("update users set display_name = '=HYPERLINK(\"http://evil\")' where id = ?", s.s2());
		Map<String, String> range = Map.of("from", today().minusDays(3).toString(), "to", today().toString());
		String csv = sync(s, s.admin(), "/attendance/report.csv?from=" + range.get("from") + "&to=" + range.get("to"));
		assertThat(csv).contains("'=HYPERLINK");
		assertThat(file(s.admin(), start(s, s.admin(), "ATTENDANCE_SUMMARY", range, 202))).isEqualTo(csv);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action = 'attendance.report.export' and metadata ->> 'background' = 'true'",
				Integer.class, s.schoolId())).isEqualTo(1);

		// the per-period summary too
		String period = sync(s, s.admin(), "/attendance/period-report.csv?from=" + range.get("from") + "&to=" + range.get("to"));
		assertThat(file(s.admin(), start(s, s.admin(), "PERIOD_ATTENDANCE", range, 202))).isEqualTo(period);
	}

	@Test
	void aTeacherAsksForTheirClassOnlyAndTheDefaultRangeIsMadeExplicit() throws Exception {
		Setup s = withHistory("Report job teacher school");
		// the school's report is for readers; the lead teacher of a class may ask for the class
		start(s, s.lead(), "ATTENDANCE_SUMMARY", Map.of(), 403);
		start(s, s.otherTeacher(), "ATTENDANCE_SUMMARY", Map.of("classId", s.classId().toString()), 404);
		UUID job = start(s, s.lead(), "ATTENDANCE_SUMMARY", Map.of("classId", s.classId().toString()), 202);
		String csv = file(s.lead(), job);
		assertThat(csv).isEqualTo(sync(s, s.lead(), "/attendance/report.csv?classId=" + s.classId()));
		JsonNode view = this.json.readTree(this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/report-jobs/" + job).with(s.lead().bearer())).andReturn().getResponse().getContentAsString());
		assertThat(view.get("parameters").get("from").asString()).isEqualTo(today().minusDays(29).toString());
		assertThat(view.get("parameters").get("to").asString()).isEqualTo(today().toString());
		// a class of another school or a bad range is refused when asking
		start(s, s.admin(), "ATTENDANCE_SUMMARY", Map.of("from", today().minusDays(500).toString(), "to", today().toString()), 400);
		start(s, s.admin(), "PERIOD_ATTENDANCE", Map.of("slot", "P9"), 400);
		start(s, s.admin(), "ATTENDANCE_SUMMARY", Map.of("classId", UUID.randomUUID().toString()), 404);
		// the administrator of the school may not borrow the teacher's job
		this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/report-jobs/" + job).with(s.admin().bearer())).andExpect(status().isNotFound());
	}

	@Test
	void aTooLargeCsvPointsToTheBackgroundReport() throws Exception {
		Setup s = withHistory("Report job cap school");
		this.caps.syncRows(1);
		var response = this.mvc.perform(MockMvcRequestBuilders.get(s.api() + "/attendance/report.csv").with(s.admin().bearer())).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(413);
		JsonNode problem = this.json.readTree(response.getContentAsString());
		assertThat(problem.get("code").asString()).isEqualTo("attendance.export_too_large");
		assertThat(problem.get("backgroundReport").asString()).isEqualTo("ATTENDANCE_SUMMARY");
		// the same report runs without the cap
		String csv = file(s.admin(), start(s, s.admin(), "ATTENDANCE_SUMMARY", Map.of(), 202));
		assertThat(csv.split("\r\n").length).isGreaterThan(2);
	}

}
