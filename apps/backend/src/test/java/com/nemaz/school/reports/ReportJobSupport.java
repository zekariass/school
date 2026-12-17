package com.nemaz.school.reports;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.reports.application.ReportJobMaintenance;
import com.nemaz.school.reports.application.ReportJobWorker;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Helpers of the background report tests: ask for a report, wait for it, download it the way a client does. */
public abstract class ReportJobSupport extends AuthTestSupport {

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@Autowired
	protected ReportJobWorker worker;

	@Autowired
	protected ReportJobMaintenance maintenance;

	protected static String jobs(UUID school) {
		return "/api/v1/schools/" + school + "/report-jobs";
	}

	protected ResultActions start(Persona who, UUID school, String type, Map<String, String> parameters) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", type);
		if (parameters != null) {
			body.put("parameters", parameters);
		}
		return this.mvc.perform(post(jobs(school)).with(who.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body)));
	}

	protected JsonNode body(ResultActions result) throws Exception {
		return this.json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	/** Asks for a report that must be accepted and returns the QUEUED job's id. */
	protected UUID startOk(Persona who, UUID school, String type, Map<String, String> parameters) throws Exception {
		JsonNode job = body(start(who, school, type, parameters).andExpect(status().isAccepted()));
		assertThat(job.get("status").asString()).isIn("QUEUED", "RUNNING", "COMPLETED");
		return UUID.fromString(job.get("id").asString());
	}

	protected JsonNode job(Persona who, UUID id) throws Exception {
		return body(this.mvc.perform(get("/api/v1/report-jobs/" + id).with(who.bearer())).andExpect(status().isOk()));
	}

	/** Polls until the job has this status; returns its view. */
	protected JsonNode awaitJob(Persona who, UUID id, String status) {
		JsonNode[] last = new JsonNode[1];
		await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
			last[0] = job(who, id);
			assertThat(last[0].get("status").asString()).as(last[0].toString()).isEqualTo(status);
		});
		return last[0];
	}

	protected ResultActions mediaUrl(Persona who, String mediaId) throws Exception {
		return this.mvc.perform(get("/api/v1/media/" + mediaId + "/url").with(who.bearer()));
	}

	/** The file of a COMPLETED job as a client gets it: a signed link from the media API, then the object store. */
	protected String download(Persona who, JsonNode job) throws Exception {
		JsonNode url = body(mediaUrl(who, job.get("mediaId").asString()).andExpect(status().isOk()));
		HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(URI.create(url.get("url").asString())).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertThat(response.statusCode()).isEqualTo(200);
		return new String(response.body(), StandardCharsets.UTF_8);
	}

	protected ResultActions cancel(Persona who, UUID id) throws Exception {
		return this.mvc.perform(post("/api/v1/report-jobs/" + id + "/cancel").with(who.bearer()));
	}

	protected ResultActions remove(Persona who, UUID id) throws Exception {
		return this.mvc.perform(delete("/api/v1/report-jobs/" + id).with(who.bearer()));
	}

	/** A job row as the facility itself would have written it, without the event that starts a worker. */
	protected UUID insertJob(UUID school, UUID user, String type, String status, int attempts, String leaseUntil) {
		UUID id = UUID.randomUUID();
		this.jdbc.update("""
				insert into report_jobs (id, scope, school_id, requested_by, report_type, parameters, locale, status, attempts, lease_owner,
				                         lease_until, created_at, updated_at)
				values (?, 'SCHOOL', ?, ?, ?, '{}'::jsonb, 'en', ?, ?, case when cast(? as text) is null then null else 'dead-worker' end,
				        case when cast(? as text) is null then null else now() + cast(? as interval) end, now() - interval '10 minutes',
				        now() - interval '10 minutes')""", id, school, user, type, status, attempts, leaseUntil, leaseUntil, leaseUntil);
		return id;
	}

}
