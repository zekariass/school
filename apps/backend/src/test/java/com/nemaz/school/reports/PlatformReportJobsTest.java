package com.nemaz.school.reports;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** U-34: a platform report (the payment reconciliation) in the background: its own permission, its own person, a file of no school. */
@IntegrationTest
class PlatformReportJobsTest extends ReportJobSupport {

	private static final String BASE = "/api/v1/platform/report-jobs";

	private ResultActions startPlatform(Persona who, String type, Map<String, String> parameters) throws Exception {
		return this.mvc.perform(post(BASE).with(who.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("type", type, "parameters", parameters))));
	}

	@Test
	void thePaymentReportRunsForThePersonWhoHoldsItsPermission() throws Exception {
		Persona finance = this.personas.withPlatformPermissions(Permissions.PLATFORM_PAYMENTS_READ);
		JsonNode types = body(this.mvc.perform(get(BASE + "/types").with(finance.bearer())).andExpect(status().isOk()));
		assertThat(types.toString()).contains("PAYMENT_RECONCILIATION").contains("\"scope\":\"PLATFORM\"");

		Map<String, String> range = Map.of("from", "2026-12-01", "to", "2026-12-02");
		JsonNode queued = body(startPlatform(finance, "PAYMENT_RECONCILIATION", range).andExpect(status().isAccepted()));
		assertThat(queued.get("scope").asString()).isEqualTo("PLATFORM");
		assertThat(queued.hasNonNull("schoolId")).isFalse();
		UUID id = UUID.fromString(queued.get("id").asString());
		JsonNode done = awaitJob(finance, id, "COMPLETED");

		String sync = new String(this.mvc.perform(get("/api/v1/platform/payments/reconciliation.csv?from=2026-12-01&to=2026-12-02").with(finance.bearer()))
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(download(finance, done)).isEqualTo(sync);
		assertThat(this.jdbc.queryForMap("select context_type, school_id, owner_id from media where id = ?", UUID.fromString(done.get("mediaId").asString())))
			.containsEntry("context_type", "USER").containsEntry("owner_id", finance.userId()).containsEntry("school_id", null);
		assertThat(body(this.mvc.perform(get(BASE).with(finance.bearer())).andExpect(status().isOk())).get("items")).hasSize(1);

		// nobody else sees the job or the file: not a platform administrator, not another holder of the permission
		Persona other = this.personas.withPlatformPermissions(Permissions.PLATFORM_PAYMENTS_READ, Permissions.AUDIT_READ);
		for (Persona who : new Persona[] { other, this.personas.platformAdmin() }) {
			this.mvc.perform(get("/api/v1/report-jobs/" + id).with(who.bearer())).andExpect(status().isNotFound());
			mediaUrl(who, done.get("mediaId").asString()).andExpect(status().isNotFound());
			// the platform administrator is a shared persona (the authorization matrix starts reports as it): check this job only
			assertThat(body(this.mvc.perform(get(BASE).with(who.bearer())).andExpect(status().isOk())).get("items").toString())
				.doesNotContain(id.toString());
		}
	}

	@Test
	void anyoneElseSeesNoPlatformReportAndAsksInVain() throws Exception {
		Persona nobody = this.personas.newUser("platform-report-nobody");
		assertThat(body(this.mvc.perform(get(BASE + "/types").with(nobody.bearer())).andExpect(status().isOk()))).isEmpty();
		startPlatform(nobody, "PAYMENT_RECONCILIATION", Map.of("from", "2026-12-01", "to", "2026-12-01")).andExpect(status().isForbidden());
		assertThat(this.jdbc.queryForObject("select count(*) from report_jobs where requested_by = ?", Integer.class, nobody.userId())).isZero();

		Persona finance = this.personas.withPlatformPermissions(Permissions.PLATFORM_PAYMENTS_READ);
		// the range rules of the endpoint, and a school report is not a platform report
		startPlatform(finance, "PAYMENT_RECONCILIATION", Map.of("from", "2026-12-03", "to", "2026-12-01")).andExpect(status().isBadRequest());
		startPlatform(finance, "PAYMENT_RECONCILIATION", Map.of("from", "2026-01-01", "to", "2026-12-01")).andExpect(status().isBadRequest());
		startPlatform(finance, "PAYMENT_RECONCILIATION", Map.of("from", "2026-12-01")).andExpect(status().isBadRequest());
		startPlatform(finance, "PAYMENT_RECONCILIATION", Map.of("from", "2026-12-01", "to", "2026-12-01", "providerCode", "bad code")).andExpect(status().isBadRequest());
		startPlatform(finance, "FEE_ARREARS", Map.of()).andExpect(status().isBadRequest());
		UUID school = this.personas.newSchool("Platform report school");
		start(this.personas.schoolAdmin(school, "platform-report-admin"), school, "PAYMENT_RECONCILIATION", Map.of("from", "2026-12-01", "to", "2026-12-01"))
			.andExpect(status().isBadRequest());
	}

}
