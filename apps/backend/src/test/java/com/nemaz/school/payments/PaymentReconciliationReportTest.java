package com.nemaz.school.payments;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The manual reconciliation report (M22 step 4): content, no payer data, audit, limits and refusals. */
@IntegrationTest
class PaymentReconciliationReportTest extends PaymentTestSupport {

	private static final String URL = "/api/v1/platform/payments/reconciliation.csv";

	/** A fresh platform administrator (the report is limited per user). */
	private Persona admin(String label) {
		return this.personas.withRole(label, "PLATFORM_ADMIN", com.nemaz.school.common.security.AccessScope.platform());
	}

	@Test
	void listsThePaymentsOfTheRangeWithReferencesAndStatusButNoPayer() throws Exception {
		Persona payer = payer("recon-payer");
		UUID paid = open(payer, 21_000);
		this.provider.succeed(reference(paid));
		confirm(payer, paid, 200);
		UUID open = open(payer, 22_000);
		Persona admin = admin("recon-admin-1");
		String today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC).toString();

		MockHttpServletResponse response = perform(get(URL).param("from", today).param("to", today).with(admin.bearer())).getResponse();
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getContentType()).startsWith("text/csv");
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		assertThat(response.getHeader("Content-Disposition")).contains("payment-reconciliation-" + today + "-" + today + ".csv");
		String csv = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(csv).startsWith("﻿");
		assertThat(csv).contains(paid.toString()).contains(reference(paid)).contains("SUCCEEDED").contains("VERIFIED").contains("21000");
		assertThat(csv).contains(open.toString()).contains("PENDING");
		assertThat(csv).doesNotContain(payer.userId().toString()).doesNotContain("checkout.simulated.invalid");
		assertThat(count("select count(*) from audit_logs where action = 'payment.reconciliation.export' and actor_user_id = ?", admin.userId()))
			.isEqualTo(1);

		// another provider's filter: nothing of SIMULATED
		String none = new String(perform(get(URL).param("from", today).param("to", today).param("providerCode", "OTHER").with(admin.bearer()))
			.getResponse()
			.getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(none).doesNotContain(paid.toString());
	}

	@Test
	void refusesBadRangesAndOtherPeopleAndFailsClosedWithoutTheLimiter() throws Exception {
		Persona admin = admin("recon-admin-2");
		assertThat(perform(get(URL).param("from", "2026-12-02").param("to", "2026-12-01").with(admin.bearer())).getResponse().getStatus())
			.isEqualTo(400);
		assertThat(perform(get(URL).param("from", "2026-01-01").param("to", "2026-12-01").with(admin.bearer())).getResponse().getStatus())
			.isEqualTo(400);
		assertThat(perform(get(URL).param("from", "2026-12-01").param("to", "2026-12-01").param("providerCode", "bad code")
			.with(admin.bearer())).getResponse().getStatus()).isEqualTo(400);
		Persona schoolAdmin = this.personas.schoolAdmin(this.personas.fixture().schoolA(), "recon-school-admin");
		assertThat(perform(get(URL).param("from", "2026-12-01").param("to", "2026-12-01").with(schoolAdmin.bearer())).getResponse().getStatus())
			.isEqualTo(403);
		assertThat(perform(get(URL).param("from", "2026-12-01").param("to", "2026-12-01")).getResponse().getStatus()).isEqualTo(401);
		this.rateLimits.set(State.DOWN);
		try {
			assertThat(perform(get(URL).param("from", "2026-12-01").param("to", "2026-12-01").with(admin.bearer())).getResponse().getStatus())
				.isEqualTo(503);
		}
		finally {
			this.rateLimits.restore();
		}
	}

	@Test
	void isRateLimitedPerUser() throws Exception {
		Persona admin = admin("recon-admin-3");
		for (int i = 0; i < 10; i++) {
			assertThat(perform(get(URL).param("from", "2026-12-01").param("to", "2026-12-01").with(admin.bearer())).getResponse().getStatus())
				.isEqualTo(200);
		}
		assertThat(perform(get(URL).param("from", "2026-12-01").param("to", "2026-12-01").with(admin.bearer())).getResponse().getStatus())
			.isEqualTo(429);
	}

}
