package com.nemaz.school.fees;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.payments.PayableReversal;
import com.nemaz.school.payments.PaymentReversed;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * M29: what a reversed in-app fee payment does to the fee books (the manual-payment void rule): negative allocations, the invoice open again,
 * the receipt VOIDED (RETURNED), the credit it left reversed, refused while that credit was used or returned (fee.credit_in_use) or while the
 * fees have not settled the success yet (fee.reversal_not_settled), never twice, and the school's settlement ledger nets to zero at once
 * (the event, delivered twice, writes one reversal).
 */
@IntegrationTest
class FeePaymentReversalTest extends FeePaymentsTestSupport {

	static final String API = "/api/v1/platform/payments";

	@Autowired
	SettingsService settings;

	@Autowired
	List<PayableReversal> owners;

	@Autowired
	ApplicationEventPublisher publisher;

	@AfterEach
	void switchOff() {
		try {
			this.settings.clear("payments.reconciliation.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
	}

	void on() {
		this.settings.set("payments.reconciliation.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
	}

	Persona finance(String label) {
		return this.personas.withRole(label, "PLATFORM_ADMIN", AccessScope.platform());
	}

	JsonNode reverse(Persona finance, UUID payment, String reference, int status) throws Exception {
		return call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, body("reasonCode", "REFUND_OUTSIDE", "providerReference", reference),
				status);
	}

	long ledger(UUID payment) {
		return this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from school_settlement_entries where payment_id = ?", Long.class, payment);
	}

	PayableReversal feeOwner() {
		return this.owners.stream().filter((o) -> o.payableTypes().contains("SCHOOL_INVOICE")).findFirst().orElseThrow();
	}

	@Test
	void aReversedFeePaymentReopensTheInvoiceVoidsTheReceiptAndNetsTheSchoolLedgerToZero() throws Exception {
		Px p = payments("fee-rev");
		UUID abel = student(p.fx(), "Abelrevxyz");
		UUID invoice = invoice(p, abel, 45_000);
		Persona mother = guardian(abel, "fee-rev-mother");
		UUID payment = payAndSettle(mother, "SCHOOL_INVOICE", invoice);
		UUID receipt = awaitReceipt(payment);
		await().atMost(Duration.ofSeconds(30)).until(() -> ledger(payment) == 45_000L);
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");

		on();
		Persona finance = finance("fee-rev-finance");
		JsonNode preview = call(HttpMethod.GET, API + "/" + payment + "/reversal", finance, null, 200);
		assertThat(preview.get("allowed").asBoolean()).isTrue();
		assertThat(preview.get("effects").toString()).contains("FEE_ALLOCATIONS_REVERSED", "FEE_INVOICE_REOPENED", "FEE_RECEIPT_VOIDED",
				"SCHOOL_SETTLEMENT_REVERSED").doesNotContain("FEE_CREDIT_REVERSED");
		reverse(finance, payment, "RF-2026-555", 201);

		assertThat(this.jdbc.queryForObject("select status from payments where id = ?", String.class, payment)).isEqualTo("REVERSED");
		assertThat(invoiceStatus(invoice)).isEqualTo("ISSUED");
		assertThat(paid(invoice)).isZero();
		assertThat(allocated(invoice)).isZero();
		assertThat(count("select count(*) from payment_allocations where payment_id = ? and amount_minor < 0 and reverses_id is not null", payment))
			.isEqualTo(1);
		assertThat(this.jdbc.queryForMap("select status, void_reason_code, voided_by from receipts where id = ?", receipt))
			.containsEntry("status", "VOIDED").containsEntry("void_reason_code", "RETURNED").containsEntry("voided_by", finance.userId());
		// the school's settlement ledger writes the reversal at once (the event), not waiting for the sweep
		await().atMost(Duration.ofSeconds(30)).until(() -> ledger(payment) == 0L);
		assertThat(count("select count(*) from school_settlement_entries where payment_id = ? and entry_type = 'REVERSAL'", payment)).isEqualTo(1);
		// the audit of the fees: ids and codes, never an amount
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'fees.payment.reverse' and target_id = ?",
				String.class, receipt);
		assertThat(metadata).doesNotContain("45000").doesNotContain("RF-2026-555");

		// a second call of the owner and a second delivery of the event change nothing
		this.tx.executeWithoutResult((s) -> feeOwner().reverse(new PayableReversal.Reversal(payment, "SCHOOL_INVOICE", invoice, p.schoolId(),
				"REFUND_OUTSIDE", finance.userId())));
		assertThat(count("select count(*) from payment_allocations where payment_id = ?", payment)).isEqualTo(2);
		PaymentReversed again = new PaymentReversed(payment, "SCHOOL_INVOICE", invoice, p.schoolId(), Ids.newId(), "REFUND_OUTSIDE", Instant.now());
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(again));
		await().pollDelay(Duration.ofMillis(500)).atMost(Duration.ofSeconds(10))
			.until(() -> count("select count(*) from school_settlement_entries where payment_id = ? and entry_type = 'REVERSAL'", payment) == 1);
		assertThat(ledger(payment)).isZero();

		// the invoice is due again: the family can pay it
		assertThat(pay(mother, "SCHOOL_INVOICE", invoice, 201).get("amountMinor").asLong()).isEqualTo(45_000L);
	}

	@Test
	void aPaymentWhoseCreditWasReturnedIsRefusedUntilTheReturnIsVoided() throws Exception {
		Px p = payments("fee-rev-credit");
		UUID abel = student(p.fx(), "Abelcreditxyz");
		UUID invoice = invoice(p, abel, 30_000);
		Persona mother = guardian(abel, "fee-rev-credit-mother");
		// a first attempt fails, a second one pays the invoice, the provider later confirms the first: 30 000 of credit
		UUID first = id(pay(mother, "SCHOOL_INVOICE", invoice, 201));
		this.provider.fail(reference(first));
		confirm(mother, first);
		payAndSettle(mother, "SCHOOL_INVOICE", invoice);
		this.provider.succeed(reference(first));
		confirm(mother, first);
		UUID lateReceipt = awaitReceipt(first);
		assertThat(creditOf(abel)).isEqualTo(30_000L);
		// 10 000 of it is returned to the family
		UUID returned = id(call(HttpMethod.POST, p.api() + "/credit-returns", p.bursar(), body("studentId", abel, "method", "BANK_TRANSFER",
				"amountMinor", 10_000, "returnedOn", today(p.fx()).toString(), "reference", "BT-1"), 201));
		call(HttpMethod.POST, p.api() + "/credit-returns/" + returned + "/verify", p.manager(), null, 200);
		assertThat(creditOf(abel)).isEqualTo(20_000L);

		on();
		Persona finance = finance("fee-rev-credit-finance");
		assertThat(call(HttpMethod.GET, API + "/" + first + "/reversal", finance, null, 200).get("refusalCode").asString())
			.isEqualTo("fee.credit_in_use");
		assertThat(reverse(finance, first, "CB-9", 409).get("code").asString()).isEqualTo("fee.credit_in_use");
		assertThat(this.jdbc.queryForObject("select status from payments where id = ?", String.class, first)).isEqualTo("SUCCEEDED");
		assertThat(this.jdbc.queryForObject("select status from receipts where id = ?", String.class, lateReceipt)).isEqualTo("ISSUED");
		assertThat(creditOf(abel)).isEqualTo(20_000L);

		// the school voids the return first; then the reversal takes the whole credit back
		call(HttpMethod.POST, p.api() + "/credit-returns/" + returned + "/void", p.manager2(), body("reasonCode", "ERROR"), 200);
		JsonNode preview = call(HttpMethod.GET, API + "/" + first + "/reversal", finance, null, 200);
		assertThat(preview.get("effects").toString()).contains("FEE_CREDIT_REVERSED", "FEE_RECEIPT_VOIDED").doesNotContain("FEE_ALLOCATIONS_REVERSED");
		reverse(finance, first, "CB-9", 201);
		assertThat(creditOf(abel)).isZero();
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");
		assertThat(this.jdbc.queryForObject("select status from receipts where id = ?", String.class, lateReceipt)).isEqualTo("VOIDED");
	}

	@Test
	void aSuccessTheFeesHaveNotSettledIsRefusedAndAReversalRacingTheSettlementNeverLeavesMoneyOnTheBooks() throws Exception {
		Px p = payments("fee-rev-race");
		UUID abel = student(p.fx(), "Abelracexyz");
		Persona mother = guardian(abel, "fee-rev-race-mother");
		on();
		Persona finance = finance("fee-rev-race-finance");
		for (int round = 0; round < 3; round++) {
			UUID invoice = invoice(p, abel, 12_000);
			UUID payment = verifiedPayment(p, invoice, mother, 12_000);
			if (round == 0) {
				// nobody settled it yet (no event): refused, nothing changes
				assertThat(call(HttpMethod.GET, API + "/" + payment + "/reversal", finance, null, 200).get("refusalCode").asString())
					.isEqualTo("fee.reversal_not_settled");
				assertThat(reverse(finance, payment, "RF-0", 409).get("code").asString()).isEqualTo("fee.reversal_not_settled");
			}
			// the success event and the reversal at the same moment
			ExecutorService pool = Executors.newFixedThreadPool(2);
			int reversal;
			try {
				CountDownLatch go = new CountDownLatch(1);
				Future<?> settle = pool.submit(() -> {
					go.await();
					this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new PaymentSucceeded(payment, "SCHOOL_INVOICE", invoice, p.schoolId(),
							mother.userId(), "SIMULATED", 12_000, p.currency(), Instant.now())));
					return null;
				});
				Persona someone = finance("fee-rev-race-finance-" + round);
				Future<Integer> reversing = pool.submit(() -> {
					go.await();
					return statusOf(HttpMethod.POST, API + "/" + payment + "/reversal", someone,
							body("reasonCode", "REFUND_OUTSIDE", "providerReference", "RF-" + Ids.newId().toString().substring(0, 8)));
				});
				go.countDown();
				settle.get(30, TimeUnit.SECONDS);
				reversal = reversing.get(30, TimeUnit.SECONDS);
			}
			finally {
				pool.shutdownNow();
			}
			assertThat(reversal).isIn(201, 409);
			if (reversal == 409) {
				// the settlement had not committed: it settles now, and finance reverses once it has
				awaitReceipt(payment);
				reverse(finance, payment, "RF-R" + round, 201);
			}
			String status = this.jdbc.queryForObject("select status from payments where id = ?", String.class, payment);
			assertThat(status).isEqualTo("REVERSED");
			// whatever the order: a reversed payment leaves nothing on the invoice and its receipt void
			await().pollDelay(Duration.ofMillis(300)).atMost(Duration.ofSeconds(30)).until(() -> allocated(invoice) == 0L);
			assertThat(invoiceStatus(invoice)).isEqualTo("ISSUED");
			assertThat(count("select count(*) from receipts where payment_id = ? and status = 'ISSUED'", payment)).isZero();
			assertThat(count("select count(*) from receipts where payment_id = ?", payment)).isEqualTo(1);
		}
	}

	/** A verified successful payment of the invoice written straight into the table, as the core leaves it (its event not delivered). */
	private UUID verifiedPayment(Px p, UUID invoice, Persona payer, long amount) {
		UUID id = Ids.newId();
		Instant now = this.clock.instant();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'SCHOOL_INVOICE', ?, ?, (select country_code from schools where id = ?), ?, 'SIMULATED', ?, ?, 'SUCCEEDED', 'VERIFIED', ?, ?,
				        ?, ?, ?)""", id, invoice, p.schoolId(), p.schoolId(), payer.userId(), amount, p.currency(), "feerev_" + id.toString().replace("-", ""),
				"feerev-" + id, Timestamp.from(now.minusSeconds(60)), Timestamp.from(now.plusSeconds(1800)), Timestamp.from(now));
		return id;
	}

}
