package com.nemaz.school.reports;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.media.domain.ObjectStorage;
import com.nemaz.school.support.ControllableReportSource;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-34: the life of a background report job (lifecycle, lease takeover, cancel, expiry and deletion of the file), who may see and
 * download it, one active job per person and type, the rate limit, and that no content of a report reaches a log-like place.
 */
@IntegrationTest
class ReportJobApiTest extends ReportJobSupport {

	private static final String TYPE = ControllableReportSource.TYPE;

	@Autowired
	ControllableReportSource source;

	@Autowired
	ControllableRateLimitStore rateLimits;

	@Autowired
	ObjectStorage storage;

	@AfterEach
	void restore() {
		this.source.reset();
		this.rateLimits.restore();
	}

	private record Fx(UUID school, Persona admin) {
	}

	private Fx fixture(String label) {
		UUID school = this.personas.newSchool("Reports " + label);
		return new Fx(school, this.personas.schoolAdmin(school, "rep-admin-" + label));
	}

	// --- the life of a job ------------------------------------------------------------------------

	@Test
	void aJobRunsAndTheFileIsTheOwnersToDownload() throws Exception {
		Fx f = fixture("life");
		this.source.rows(3);
		JsonNode queued = body(start(f.admin(), f.school(), TYPE, Map.of("from", "2026-01-01")).andExpect(status().isAccepted()));
		assertThat(queued.get("status").asString()).isIn("QUEUED", "RUNNING", "COMPLETED");
		assertThat(queued.get("type").asString()).isEqualTo(TYPE);
		assertThat(queued.get("parameters").get("from").asString()).isEqualTo("2026-01-01");
		UUID id = UUID.fromString(queued.get("id").asString());

		JsonNode done = awaitJob(f.admin(), id, "COMPLETED");
		assertThat(done.get("rowsWritten").asLong()).isEqualTo(3);
		assertThat(done.get("progressPercent").asInt()).isEqualTo(100);
		assertThat(done.get("fileName").asString()).isEqualTo("test-report.csv");
		assertThat(done.get("sizeBytes").asLong()).isPositive();
		// seven days, the default
		assertThat(java.time.Instant.parse(done.get("expiresAt").asString()))
			.isBetween(java.time.Instant.now().plus(Duration.ofDays(7)).minusSeconds(120), java.time.Instant.now().plus(Duration.ofDays(7)).plusSeconds(120));

		assertThat(download(f.admin(), done)).isEqualTo("﻿n,value\r\n1,row-1\r\n2,row-2\r\n3,row-3\r\n");

		// the link is short and never cached
		MvcResult link = mediaUrl(f.admin(), done.get("mediaId").asString()).andExpect(status().isOk()).andReturn();
		assertThat(link.getResponse().getHeader("Cache-Control")).contains("no-store");
		JsonNode url = this.json.readTree(link.getResponse().getContentAsString());
		assertThat(java.time.Instant.parse(url.get("expiresAt").asString())).isBefore(java.time.Instant.now().plus(Duration.ofMinutes(3)));

		// the file is a private, generated report of the school
		Map<String, Object> media = this.jdbc.queryForMap("select purpose, context_type, school_id, owner_id, status, scanned_by from media where id = ?",
				UUID.fromString(done.get("mediaId").asString()));
		assertThat(media).containsEntry("purpose", "REPORT_EXPORT").containsEntry("context_type", "SCHOOL").containsEntry("status", "READY")
			.containsEntry("scanned_by", "generated");
		assertThat(media.get("owner_id")).isEqualTo(f.admin().userId());
		assertThat(media.get("school_id")).isEqualTo(f.school());

		// "your report is ready": generic text, one notification, the page to open is Downloads
		Map<String, Object> notice = this.jdbc.queryForMap("select title, body, data ->> 'path' as path from notifications where user_id = ? and type_code = 'REPORT_READY'",
				f.admin().userId());
		assertThat(notice.get("title").toString() + notice.get("body")).doesNotContain("row-").doesNotContain("3");
		assertThat(notice.get("path").toString()).endsWith("/downloads");

		// it appears in the person's list
		JsonNode list = body(this.mvc.perform(get(jobs(f.school())).with(f.admin().bearer())).andExpect(status().isOk()));
		assertThat(list.get("items")).hasSize(1);
	}

	@Test
	void aFailedJobIsACodeNeverContent() throws Exception {
		Fx f = fixture("fail");
		this.source.failWith(new IllegalStateException("Abebe Kebede, grade 4, owes 1234"));
		UUID id = startOk(f.admin(), f.school(), TYPE, null);
		JsonNode failed = awaitJob(f.admin(), id, "FAILED");
		assertThat(failed.get("failureCode").asString()).isEqualTo("report.failed");
		assertThat(failed.get("failureMessage").asString()).doesNotContain("Abebe");
		assertThat(failed.hasNonNull("mediaId")).isFalse();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = 'REPORT_FAILED'", Integer.class,
				f.admin().userId())).isEqualTo(1);

		// a report's own refusal keeps its code
		this.source.failWith(ApiException.badRequest("fee.report_range_invalid"));
		UUID again = startOk(f.admin(), f.school(), TYPE, null);
		assertThat(awaitJob(f.admin(), again, "FAILED").get("failureCode").asString()).isEqualTo("fee.report_range_invalid");
	}

	@Test
	void oneActiveJobPerPersonAndType() throws Exception {
		Fx f = fixture("one");
		this.source.rows(1200);
		this.source.blockAt(600);
		UUID first = startOk(f.admin(), f.school(), TYPE, null);
		assertThat(this.source.awaitReached()).isTrue();
		body(start(f.admin(), f.school(), TYPE, null).andExpect(status().isConflict()));
		assertThat(this.jdbc.queryForObject("select count(*) from report_jobs where requested_by = ?", Integer.class, f.admin().userId())).isEqualTo(1);
		// somebody else may ask for the same report meanwhile
		Persona other = this.personas.schoolAdmin(f.school(), "rep-admin-one-other");
		UUID second = startOk(other, f.school(), TYPE, null);
		this.source.release();
		awaitJob(f.admin(), first, "COMPLETED");
		awaitJob(other, second, "COMPLETED");
		// and once it is over the person may ask again
		startOk(f.admin(), f.school(), TYPE, null);
	}

	@Test
	void aRunningJobIsCancelledAndLeavesNoFile() throws Exception {
		Fx f = fixture("cancel");
		this.source.rows(1200);
		this.source.blockAt(600);
		UUID id = startOk(f.admin(), f.school(), TYPE, null);
		assertThat(this.source.awaitReached()).isTrue();
		awaitJob(f.admin(), id, "RUNNING");
		JsonNode asked = body(cancel(f.admin(), id).andExpect(status().isOk()));
		assertThat(asked.get("cancelRequested").asBoolean()).isTrue();
		this.source.release();
		JsonNode done = awaitJob(f.admin(), id, "CANCELLED");
		assertThat(done.hasNonNull("mediaId")).isFalse();
		assertThat(this.jdbc.queryForObject("select count(*) from media where owner_id = ? and purpose = 'REPORT_EXPORT'", Integer.class,
				f.admin().userId())).isZero();
		cancel(f.admin(), id).andExpect(status().isConflict());
		// a cancelled job may be removed from the list
		remove(f.admin(), id).andExpect(status().isNoContent());
		this.mvc.perform(get("/api/v1/report-jobs/" + id).with(f.admin().bearer())).andExpect(status().isNotFound());
	}

	@Test
	void aQueuedJobIsCancelledAtOnceAndANewOneMayFollow() throws Exception {
		Fx f = fixture("queued");
		UUID id = insertJob(f.school(), f.admin().userId(), TYPE, "QUEUED", 0, null);
		assertThat(body(cancel(f.admin(), id).andExpect(status().isOk())).get("status").asString()).isEqualTo("CANCELLED");
		// the worker never starts a cancelled job
		this.worker.run(id);
		assertThat(job(f.admin(), id).get("status").asString()).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select count(*) from media where owner_id = ? and purpose = 'REPORT_EXPORT'", Integer.class,
				f.admin().userId())).isZero();
		startOk(f.admin(), f.school(), TYPE, null);
	}

	@Test
	void anActiveJobCannotBeRemovedButAFinishedOneCan() throws Exception {
		Fx f = fixture("remove");
		UUID queued = insertJob(f.school(), f.admin().userId(), TYPE, "QUEUED", 0, null);
		remove(f.admin(), queued).andExpect(status().isConflict());
		cancel(f.admin(), queued).andExpect(status().isOk());

		UUID id = startOk(f.admin(), f.school(), TYPE, null);
		JsonNode done = awaitJob(f.admin(), id, "COMPLETED");
		String key = this.jdbc.queryForObject("select object_key from media where id = ?", String.class, UUID.fromString(done.get("mediaId").asString()));
		// removing a ready file deletes it now
		remove(f.admin(), id).andExpect(status().isNoContent());
		JsonNode gone = job(f.admin(), id);
		assertThat(gone.get("status").asString()).isEqualTo("EXPIRED");
		assertThat(gone.hasNonNull("mediaId")).isFalse();
		mediaUrl(f.admin(), done.get("mediaId").asString()).andExpect(status().isNotFound());
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.storage.head(key)).isEmpty());
	}

	// --- workers --------------------------------------------------------------------------------------

	@Test
	void aJobWhoseWorkerIsGoneIsTakenOverAndALiveOneIsNot() throws Exception {
		Fx f = fixture("lease");
		UUID live = insertJob(f.school(), f.admin().userId(), TYPE, "RUNNING", 1, "10 minutes");
		this.worker.run(live);
		assertThat(this.source.generated()).as("a live lease is respected").isZero();
		assertThat(this.jdbc.queryForObject("select status from report_jobs where id = ?", String.class, live)).isEqualTo("RUNNING");

		Persona second = this.personas.schoolAdmin(f.school(), "rep-admin-lease-2");
		UUID lost = insertJob(f.school(), second.userId(), TYPE, "RUNNING", 1, "-1 minute");
		this.worker.run(lost);
		JsonNode done = job(second, lost);
		assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
		assertThat(download(second, done)).contains("row-3");
		assertThat(this.jdbc.queryForObject("select attempts from report_jobs where id = ?", Integer.class, lost)).isEqualTo(2);
		// a second run of the same job (a redelivered event) does nothing
		int before = this.source.generated();
		this.worker.run(lost);
		assertThat(this.source.generated()).isEqualTo(before);
	}

	@Test
	void theSweeperQueuesLostJobsAgainAndGivesUpAfterTheLastAttempt() throws Exception {
		Fx f = fixture("sweep");
		// never started: queued longer than the stuck time
		UUID waiting = insertJob(f.school(), f.admin().userId(), TYPE, "QUEUED", 0, null);
		// a worker that died for the third time
		Persona second = this.personas.schoolAdmin(f.school(), "rep-admin-sweep-2");
		UUID doomed = insertJob(f.school(), second.userId(), TYPE, "RUNNING", 3, "-1 minute");
		// a cancellation nobody saw
		Persona third = this.personas.schoolAdmin(f.school(), "rep-admin-sweep-3");
		UUID abandoned = insertJob(f.school(), third.userId(), TYPE, "RUNNING", 1, "-1 minute");
		this.jdbc.update("update report_jobs set cancel_requested = true where id = ?", abandoned);

		assertThat(this.maintenance.resubmitStuck()).isGreaterThanOrEqualTo(3);
		awaitJob(f.admin(), waiting, "COMPLETED");
		JsonNode failed = job(second, doomed);
		assertThat(failed.get("status").asString()).isEqualTo("FAILED");
		assertThat(failed.get("failureCode").asString()).isEqualTo("report.worker_lost");
		assertThat(job(third, abandoned).get("status").asString()).isEqualTo("CANCELLED");
	}

	// --- expiry ---------------------------------------------------------------------------------------

	@Test
	void theFileIsDeletedWhenItExpires() throws Exception {
		Fx f = fixture("expire");
		UUID id = startOk(f.admin(), f.school(), TYPE, null);
		JsonNode done = awaitJob(f.admin(), id, "COMPLETED");
		UUID media = UUID.fromString(done.get("mediaId").asString());
		String key = this.jdbc.queryForObject("select object_key from media where id = ?", String.class, media);
		assertThat(this.storage.head(key)).isPresent();

		// not yet
		assertThat(this.maintenance.expireFiles()).isGreaterThanOrEqualTo(0);
		assertThat(job(f.admin(), id).get("status").asString()).isEqualTo("COMPLETED");

		this.jdbc.update("update report_jobs set expires_at = now() - interval '1 minute' where id = ?", id);
		// an expired file is not readable even before the job is swept
		mediaUrl(f.admin(), media.toString()).andExpect(status().isNotFound());
		assertThat(this.maintenance.expireFiles()).isGreaterThanOrEqualTo(1);

		JsonNode expired = job(f.admin(), id);
		assertThat(expired.get("status").asString()).isEqualTo("EXPIRED");
		assertThat(expired.hasNonNull("mediaId")).isFalse();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, media)).isEqualTo("DELETED");
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.storage.head(key)).isEmpty());
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'report.job.expired' and target_id = ?", Integer.class, id))
			.isEqualTo(1);
		// the row of a finished job is kept for the list, then purged
		this.jdbc.update("update report_jobs set finished_at = now() - interval '91 days' where id = ?", id);
		assertThat(this.maintenance.purgeHistory()).isGreaterThanOrEqualTo(1);
		this.mvc.perform(get("/api/v1/report-jobs/" + id).with(f.admin().bearer())).andExpect(status().isNotFound());
	}

	// --- access ---------------------------------------------------------------------------------------

	@Test
	void aJobIsItsRequestersAloneAndSoIsItsFile() throws Exception {
		Fx f = fixture("mine");
		UUID id = startOk(f.admin(), f.school(), TYPE, null);
		JsonNode done = awaitJob(f.admin(), id, "COMPLETED");
		String media = done.get("mediaId").asString();

		Persona colleague = this.personas.schoolAdmin(f.school(), "rep-admin-mine-colleague");
		UUID elsewhere = this.personas.newSchool("Reports elsewhere");
		Persona stranger = this.personas.schoolAdmin(elsewhere, "rep-admin-mine-stranger");
		for (Persona other : List.of(colleague, stranger, this.personas.platformAdmin(), this.personas.plainUser())) {
			this.mvc.perform(get("/api/v1/report-jobs/" + id).with(other.bearer())).andExpect(status().isNotFound());
			cancel(other, id).andExpect(status().isNotFound());
			remove(other, id).andExpect(status().isNotFound());
			mediaUrl(other, media).andExpect(status().isNotFound());
			this.mvc.perform(get("/api/v1/media/" + media).with(other.bearer())).andExpect(status().isNotFound());
			// deleting the file through the media API is nobody's right (it is read like any media, but not managed)
			this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/media/" + media).with(other.bearer()))
				.andExpect(status().isNotFound());
		}
		// not even the requester deletes it through the media API: the job owns the file
		this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/media/" + media).with(f.admin().bearer()))
			.andExpect(status().is4xxClientError());
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, UUID.fromString(media))).isEqualTo("READY");
		// the colleague's list of the same school is empty, the owner's holds the job
		assertThat(body(this.mvc.perform(get(jobs(f.school())).with(colleague.bearer())).andExpect(status().isOk())).get("items")).isEmpty();
		// a person who cannot see the school finds no school
		this.mvc.perform(get(jobs(f.school())).with(stranger.bearer())).andExpect(status().isNotFound());
		start(stranger, f.school(), TYPE, null).andExpect(status().isNotFound());
	}

	@Test
	void losingThePermissionTakesTheFileAwayAndRefusesNewJobs() throws Exception {
		Fx f = fixture("revoke");
		UUID id = startOk(f.admin(), f.school(), TYPE, null);
		JsonNode done = awaitJob(f.admin(), id, "COMPLETED");
		String media = done.get("mediaId").asString();
		mediaUrl(f.admin(), media).andExpect(status().isOk());

		this.source.deny(true);
		mediaUrl(f.admin(), media).andExpect(status().isNotFound());
		this.mvc.perform(get("/api/v1/media/" + media).with(f.admin().bearer())).andExpect(status().isNotFound());
		start(f.admin(), f.school(), TYPE, null).andExpect(status().isForbidden());
		// the job itself is still the person's to see (and to remove)
		assertThat(job(f.admin(), id).get("status").asString()).isEqualTo("COMPLETED");
		this.source.deny(false);
		mediaUrl(f.admin(), media).andExpect(status().isOk());
	}

	@Test
	void aJobStartedThenDeniedFailsWithoutWritingAnything() throws Exception {
		Fx f = fixture("denied");
		UUID id = insertJob(f.school(), f.admin().userId(), TYPE, "QUEUED", 0, null);
		this.source.deny(true);
		this.worker.run(id);
		JsonNode failed = job(f.admin(), id);
		assertThat(failed.get("status").asString()).isEqualTo("FAILED");
		assertThat(failed.get("failureCode").asString()).isEqualTo("report.access_lost");
		assertThat(this.source.generated()).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from media where owner_id = ? and purpose = 'REPORT_EXPORT'", Integer.class,
				f.admin().userId())).isZero();
	}

	@Test
	void aLockedAccountsJobIsNotRun() throws Exception {
		Fx f = fixture("locked");
		UUID id = insertJob(f.school(), f.admin().userId(), TYPE, "QUEUED", 0, null);
		this.jdbc.update("update users set status = 'LOCKED' where id = ?", f.admin().userId());
		this.worker.run(id);
		assertThat(this.jdbc.queryForObject("select failure_code from report_jobs where id = ?", String.class, id)).isEqualTo("report.access_lost");
		assertThat(this.source.generated()).isZero();
	}

	@Test
	void whatMayBeAskedIsTheSynchronousEndpointsRights() throws Exception {
		Fx f = fixture("types");
		JsonNode types = body(this.mvc.perform(get(jobs(f.school()) + "/types").with(f.admin().bearer())).andExpect(status().isOk()));
		assertThat(types.toString()).contains(TYPE);
		JsonNode test = null;
		for (JsonNode type : types) {
			if (TYPE.equals(type.get("type").asString())) {
				test = type;
			}
		}
		assertThat(test.get("scope").asString()).isEqualTo("SCHOOL");
		assertThat(test.get("parameters").toString()).contains("\"name\":\"from\"").contains("\"kind\":\"DATE\"");

		// a teacher sees the school but no report; a stranger no school
		Persona teacher = this.personas.personaFor("rep-teacher", this.personas.newTeacher(f.school(), "rep-teacher"));
		assertThat(body(this.mvc.perform(get(jobs(f.school()) + "/types").with(teacher.bearer())).andExpect(status().isOk()))).isEmpty();
		start(teacher, f.school(), TYPE, null).andExpect(status().isForbidden());
		Persona stranger = this.personas.schoolAdmin(this.personas.newSchool("Reports types elsewhere"), "rep-types-stranger");
		this.mvc.perform(get(jobs(f.school()) + "/types").with(stranger.bearer())).andExpect(status().isNotFound());
	}

	// --- parameters, limits ----------------------------------------------------------------------------

	@Test
	void onlyDeclaredIdsDatesAndCodesAreAccepted() throws Exception {
		Fx f = fixture("params");
		start(f.admin(), f.school(), "NO_SUCH_REPORT", null).andExpect(status().isBadRequest());
		start(f.admin(), f.school(), "no such", null).andExpect(status().isBadRequest());
		// an undeclared name, a name in a code, a free text, a bad date: never stored
		start(f.admin(), f.school(), TYPE, Map.of("studentName", "Abebe")).andExpect(status().isBadRequest());
		start(f.admin(), f.school(), TYPE, Map.of("code", "Abebe Kebede")).andExpect(status().isBadRequest());
		start(f.admin(), f.school(), TYPE, Map.of("code", "x".repeat(41))).andExpect(status().isBadRequest());
		start(f.admin(), f.school(), TYPE, Map.of("from", "2026-02-30")).andExpect(status().isBadRequest());
		start(f.admin(), f.school(), TYPE, Map.of("from", "tomorrow")).andExpect(status().isBadRequest());
		assertThat(this.jdbc.queryForObject("select count(*) from report_jobs where requested_by = ?", Integer.class, f.admin().userId())).isZero();
		// a code passes
		startOk(f.admin(), f.school(), TYPE, Map.of("code", "P1"));
	}

	@Test
	void startsAreRateLimitedAndFailClosed() throws Exception {
		Fx f = fixture("rate");
		this.source.rows(1200);
		this.source.blockAt(600);
		startOk(f.admin(), f.school(), TYPE, null);
		assertThat(this.source.awaitReached()).isTrue();
		// twenty an hour: the first took one, nineteen refusals take the rest, the next is a 429
		for (int i = 0; i < 19; i++) {
			start(f.admin(), f.school(), TYPE, null).andExpect(status().isConflict());
		}
		MvcResult limited = start(f.admin(), f.school(), TYPE, null).andExpect(status().isTooManyRequests()).andReturn();
		assertThat(limited.getResponse().getHeader("Retry-After")).isNotBlank();
		this.source.release();

		Fx other = fixture("rate-closed");
		this.rateLimits.set(ControllableRateLimitStore.State.DOWN);
		try {
			start(other.admin(), other.school(), TYPE, null).andExpect(status().isServiceUnavailable());
			assertThat(this.jdbc.queryForObject("select count(*) from report_jobs where requested_by = ?", Integer.class, other.admin().userId())).isZero();
		}
		finally {
			this.rateLimits.restore();
		}
	}

	@Test
	void theListIsPagedNewestFirst() throws Exception {
		Fx f = fixture("page");
		for (int i = 0; i < 3; i++) {
			UUID id = insertJob(f.school(), f.admin().userId(), TYPE + "_" + i, "FAILED", 1, null);
			this.jdbc.update("update report_jobs set created_at = now() - cast(? as interval) where id = ?", (i + 1) + " hours", id);
		}
		JsonNode first = body(this.mvc.perform(get(jobs(f.school()) + "?limit=2").with(f.admin().bearer())).andExpect(status().isOk()));
		assertThat(first.get("items")).hasSize(2);
		assertThat(first.get("items").get(0).get("type").asString()).isEqualTo(TYPE + "_0");
		String cursor = first.get("nextCursor").asString();
		JsonNode rest = body(this.mvc.perform(get(jobs(f.school()) + "?limit=2&cursor=" + cursor).with(f.admin().bearer())).andExpect(status().isOk()));
		assertThat(rest.get("items")).hasSize(1);
		assertThat(rest.get("items").get(0).get("type").asString()).isEqualTo(TYPE + "_2");
		this.mvc.perform(get(jobs(f.school()) + "?cursor=garbage").with(f.admin().bearer())).andExpect(status().isBadRequest());
	}

	// --- nothing of a report leaks ------------------------------------------------------------------------

	@Test
	void noContentOfAReportReachesAnAuditRowAnEventOrANotification() throws Exception {
		Fx f = fixture("leak");
		this.source.rows(5);
		UUID id = startOk(f.admin(), f.school(), TYPE, Map.of("from", "2026-03-01", "code", "P1"));
		awaitJob(f.admin(), id, "COMPLETED");
		String audit = String.join(" ", this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where target_id = ?",
				String.class, id));
		assertThat(audit).contains("\"type\"").doesNotContain("row-").doesNotContain("2026-03-01").doesNotContain("P1");
		assertThat(this.jdbc.queryForList("select action from audit_logs where target_id = ? order by occurred_at", String.class, id))
			.contains("report.job.requested", "report.job.completed");
		String notices = String.join(" ", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where source_id = ?",
				String.class, id));
		assertThat(notices).isNotBlank().doesNotContain("row-").doesNotContain("2026-03-01");
		String events = String.join(" ", this.jdbc.queryForList("select serialized_event from event_publication where event_type like '%ReportJob%'", String.class));
		assertThat(events).doesNotContain("row-").doesNotContain("2026-03-01");
		// the file is the only place the rows are
		assertThat(this.jdbc.queryForObject("select count(*) from report_jobs where cast(report_jobs as text) like '%row-%'", Integer.class)).isZero();
	}

}
