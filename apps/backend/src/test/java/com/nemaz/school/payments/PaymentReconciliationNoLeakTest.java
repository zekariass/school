package com.nemaz.school.payments;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.payments.application.PaymentReconciler;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The canary of the reconciliation (M29): the references finance types (a refund's or a chargeback's, a return's), the payment's merchant
 * reference used in a lookup and the amounts never reach the application log, the audit log or the stored events; the payer never appears in
 * finance's answers.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PaymentReconciliationNoLeakTest extends PaymentTestSupport {

	private static final String REFERENCE = "LEAKREF-M29-4471";

	private static final String RETURN = "LEAKRET-M29-9902";

	private static final long AMOUNT = 73_917;

	@Autowired
	PaymentReconciler reconciler;

	@Autowired
	SettingsService settings;

	@AfterEach
	void off() {
		try {
			this.settings.clear("payments.reconciliation.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
	}

	@Test
	void referencesAndAmountsStayOutOfLogsAuditAndEvents(CapturedOutput output) throws Exception {
		this.settings.set("payments.reconciliation.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		Persona finance = this.personas.withRole("leak-recon-finance", "PLATFORM_ADMIN", AccessScope.platform());
		Persona payer = payer("leak-recon-payer");

		// a verified payment the provider no longer knows, found by the reconciliation and reversed by finance
		UUID reversed = open(payer, AMOUNT);
		this.provider.succeed(reference(reversed));
		confirm(payer, reversed, 200);
		String merchantReference = reference(reversed);
		this.provider.forget(merchantReference);
		// a mismatched one whose money finance returns
		UUID mismatched = open(payer, AMOUNT + 1);
		this.provider.succeed(reference(mismatched));
		this.provider.report(reference(mismatched), AMOUNT + 2, null);
		confirm(payer, mismatched, 200);
		UUID run = this.jdbc.queryForObject("""
				insert into payment_reconciliation_runs (run_trigger, window_from, window_to, requested_at) values ('SCHEDULED', ?, ?, ?) returning id""",
				UUID.class, Timestamp.from(this.clock.instant().minus(Duration.ofDays(14))), Timestamp.from(this.clock.instant().plusSeconds(1)),
				Timestamp.from(this.clock.instant()));
		this.reconciler.execute(run, List.of(reversed, mismatched));

		assertThat(perform(post("/api/v1/platform/payments/lookup").with(finance.bearer()).contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("reference", merchantReference)))).getResponse().getContentAsString())
			.doesNotContain(payer.userId().toString());
		assertThat(perform(post("/api/v1/platform/payments/" + reversed + "/reversal").with(finance.bearer()).contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("reasonCode", "CHARGEBACK", "providerReference", REFERENCE)))).getResponse().getStatus())
			.isEqualTo(201);
		UUID discrepancy = this.jdbc.queryForObject("select id from payment_discrepancies where payment_id = ? and status = 'OPEN'", UUID.class,
				mismatched);
		assertThat(perform(post("/api/v1/platform/payments/discrepancies/" + discrepancy + "/resolve").with(finance.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("resolutionCode", "RETURNED_TO_PAYER", "reference", RETURN)))).getResponse().getStatus())
			.isEqualTo(200);

		List<String> secrets = List.of(REFERENCE, RETURN, merchantReference);
		String audit = String.join("\n", this.jdbc.queryForList("""
				select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs
				 where action like 'payment.%' and (target_id in (?, ?, ?) or actor_user_id = ?)""", String.class, reversed, mismatched, discrepancy,
				finance.userId()));
		assertThat(audit).isNotBlank();
		String reconciliationAudit = String.join("\n", this.jdbc.queryForList("""
				select coalesce(metadata::text, '') from audit_logs
				 where action in ('payment.reversed', 'payment.discrepancy.resolve', 'payment.lookup', 'payment.reconciliation.run')
				   and (target_id in (?, ?, ?, ?) or actor_user_id = ?)""", String.class, reversed, mismatched, discrepancy, run, finance.userId()));
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication where event_type like '%PaymentReversed%'"
				+ " or event_type like '%PaymentFailed%'", String.class));
		for (String secret : secrets) {
			assertThat(audit).as("audit").doesNotContain(secret);
			assertThat(events).as("events").doesNotContain(secret);
			assertThat(output.getAll()).as("log").doesNotContain(secret);
		}
		// the reconciliation's own audit rows carry no amount (the core's success row of M22a does, unchanged)
		assertThat(reconciliationAudit).doesNotContain(String.valueOf(AMOUNT)).doesNotContain(String.valueOf(AMOUNT + 1))
			.doesNotContain(String.valueOf(AMOUNT + 2));
		assertThat(events).doesNotContain(String.valueOf(AMOUNT));
	}

}
