package com.nemaz.school.tutors;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M29: a reversed payment of a platform invoice follows the administrator's void of a PAID invoice (billing README rule 4): the invoice is
 * VOID (REFUNDED), the tutor loses the period it bought, in the reversal's transaction; an invoice billing voided already needs nothing more;
 * a payment billing has not settled yet is refused (billing.reversal_not_settled).
 */
@IntegrationTest
class TutorListingReversalTest extends TutorListingTestSupport {

	static final String API = "/api/v1/platform/payments";

	@BeforeEach
	void reconciliationOn() {
		this.settings.set("payments.reconciliation.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
	}

	@AfterEach
	void reconciliationOff() {
		try {
			this.settings.clear("payments.reconciliation.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
		// the billing wipe deletes the payment rows, so their reversal rows go first (in the test's own transaction, as the README allows)
		this.tx.executeWithoutResult((s) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from payment_discrepancies where payment_id in (select id from payments where payable_type = 'PLATFORM_INVOICE')");
			this.jdbc.update("delete from payment_reversals where payable_type = 'PLATFORM_INVOICE'");
		});
	}

	Persona finance(String label) {
		return this.personas.withRole(label, "PLATFORM_ADMIN", AccessScope.platform());
	}

	@Test
	void aReversedPaymentOfAPaidTutorInvoiceVoidsItAndTakesBackThePeriod() throws Exception {
		price(100_000);
		Persona tutor = approved("m29-bill-tutor");
		Persona family = family("m29-bill-family");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID payment = payInvoice(tutor, invoiceId);
		assertThat(visible(family, tutor)).isTrue();
		Persona finance = finance("m29-bill-finance");

		JsonNode preview = call(HttpMethod.GET, API + "/" + payment + "/reversal", finance, null, 200);
		assertThat(preview.get("allowed").asBoolean()).isTrue();
		assertThat(preview.get("effects").toString()).contains("BILLING_INVOICE_VOIDED", "BILLING_PERIOD_TAKEN_BACK")
			.doesNotContain("SCHOOL_SETTLEMENT_REVERSED");
		call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, map("reasonCode", "CHARGEBACK", "providerReference", "CB-TUTOR-1"), 201);

		assertThat(this.jdbc.queryForObject("select status from payments where id = ?", String.class, payment)).isEqualTo("REVERSED");
		assertThat(this.jdbc.queryForMap("select status, void_reason_code, voided_by from platform_invoices where id = ?", invoiceId))
			.containsEntry("status", "VOID").containsEntry("void_reason_code", "REFUNDED").containsEntry("voided_by", finance.userId());
		assertThat(this.jdbc.queryForObject("select status from subscriptions where tutor_id = ?", String.class, tutor.userId())).isEqualTo("CANCELLED");
		assertThat(visible(family, tutor)).isFalse();
		assertThat(count("select count(*) from audit_logs where action = 'billing.invoice.reverse' and target_id = ?", invoiceId)).isEqualTo(1);
		assertThat(code(call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, map("reasonCode", "CHARGEBACK", "providerReference", "CB-TUTOR-1"),
				409))).isEqualTo("payment.already_reversed");
	}

	@Test
	void anInvoiceBillingVoidedAlreadyNeedsNothingMoreAndAnUnsettledPaymentIsRefused() throws Exception {
		price(100_000);
		Persona tutor = approved("m29-bill-void-tutor");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID payment = payInvoice(tutor, invoiceId);
		// the administrator returned the money through billing's own void first
		call(HttpMethod.POST, BILLING + "/invoices/" + invoiceId + "/void", admin(), map("reasonCode", "REFUNDED"), 200);
		Persona finance = finance("m29-bill-void-finance");
		JsonNode preview = call(HttpMethod.GET, API + "/" + payment + "/reversal", finance, null, 200);
		assertThat(preview.get("allowed").asBoolean()).isTrue();
		assertThat(preview.get("effects").size()).isZero();
		call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, map("reasonCode", "REFUND_OUTSIDE", "providerReference", "RF-T-2"), 201);
		assertThat(count("select count(*) from audit_logs where action = 'billing.invoice.reverse' and target_id = ?", invoiceId)).isEqualTo(1);

		// a verified payment billing has not recorded yet (its event not delivered): refused, nothing changes
		UUID other = id(invoice(tutor, 201), "id");
		UUID unsettled = Ids.newId();
		Instant now = this.clock.instant();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'PLATFORM_INVOICE', ?, ?, ?, 'SIMULATED', 100000, ?, 'SUCCEEDED', 'VERIFIED', ?, ?, ?, ?, ?)""", unsettled, other, COUNTRY,
				tutor.userId(), CURRENCY, "billrev_" + unsettled.toString().replace("-", ""), "billrev-" + unsettled, Timestamp.from(now.minusSeconds(60)),
				Timestamp.from(now.plusSeconds(1800)), Timestamp.from(now));
		assertThat(call(HttpMethod.GET, API + "/" + unsettled + "/reversal", finance, null, 200).get("refusalCode").asString())
			.isEqualTo("billing.reversal_not_settled");
		assertThat(code(call(HttpMethod.POST, API + "/" + unsettled + "/reversal", finance, map("reasonCode", "OTHER", "providerReference", "X-1"), 409)))
			.isEqualTo("billing.reversal_not_settled");
		assertThat(invoiceStatus(other)).isEqualTo("ISSUED");
	}

}
