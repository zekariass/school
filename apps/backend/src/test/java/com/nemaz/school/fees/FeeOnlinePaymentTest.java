package com.nemaz.school.fees;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.support.RandomIds;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Paying a school fee invoice in the app (M31b): who may pay (an ACTIVE, unrestricted link with can_view_fees and can_pay_fees),
 * the amount from the invoice and never from the client, one allocation and one receipt per payment however often the success is
 * delivered, a late second success kept as a credit, instalments, and failures that change nothing.
 */
@IntegrationTest
class FeeOnlinePaymentTest extends FeePaymentsTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	@Test
	void aGuardianPaysAnInvoiceOnceTheAmountComesFromTheInvoiceAndTheReceiptAndNoticesFollow() throws Exception {
		Px p = payments("fee-pay");
		UUID abel = student(p.fx(), "Abelpayxyz");
		UUID invoice = invoice(p, abel, 45_000);
		Persona mother = guardian(abel, "fee-pay-mother");
		Persona father = guardian(abel, "fee-pay-father");

		// the client's amount and currency are ignored: the payment asks for what the invoice says is open
		JsonNode payment = pay(mother, "SCHOOL_INVOICE", invoice, 201);
		assertThat(payment.get("amountMinor").asLong()).isEqualTo(45_000L);
		assertThat(payment.get("currencyCode").asString()).isEqualTo(p.currency());
		UUID paymentId = id(payment);
		assertThat(this.jdbc.queryForObject("select invoice_id from payments where id = ?", UUID.class, paymentId)).isEqualTo(invoice);
		// the other guardian cannot open a second checkout for the same invoice meanwhile
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", father, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 409))
			.isEqualTo("payment.in_progress");

		this.provider.succeed(reference(paymentId));
		confirm(mother, paymentId);
		UUID receipt = awaitReceipt(paymentId);
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");
		assertThat(paid(invoice)).isEqualTo(45_000L);
		assertThat(count("select count(*) from payment_allocations where payment_id = ?", paymentId)).isEqualTo(1);
		Map<String, Object> row = this.jdbc.queryForMap("select receipt_no, method, amount_minor, allocated_minor, credit_minor, payer_user_id, "
				+ "issued_by, status from receipts where id = ?", receipt);
		assertThat(row.get("receipt_no").toString()).matches("RCT-\\d{4}-000001");
		assertThat(row.get("method")).isEqualTo("ONLINE");
		assertThat(row.get("amount_minor")).isEqualTo(45_000L);
		assertThat(row.get("allocated_minor")).isEqualTo(45_000L);
		assertThat(row.get("credit_minor")).isEqualTo(0L);
		assertThat(row.get("payer_user_id")).isEqualTo(mother.userId());
		assertThat(row.get("issued_by")).isNull();
		assertThat(creditOf(abel)).isZero();

		// the payer hears that the payment arrived, the other guardian that a receipt exists: the school's name only
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "FEE_PAYMENT_RECEIVED") == 1
				&& notices(father.userId(), "FEE_RECEIPT_ISSUED") == 1);
		assertThat(notices(mother.userId(), "FEE_RECEIPT_ISSUED")).isZero();
		String school = this.jdbc.queryForObject("select name from schools where id = ?", String.class, p.schoolId());
		for (Persona g : List.of(mother, father)) {
			Map<String, Object> n = this.jdbc.queryForMap("select title, body, data::text as data from notifications where user_id = ? "
					+ "and type_code like 'FEE_%'", g.userId());
			String text = n.get("title") + " " + n.get("body") + " " + n.get("data");
			assertThat(RandomIds.removed(text)).contains(school).doesNotContain("45000").doesNotContain("45,000")
				.doesNotContain("Abelpayxyz").doesNotContain("RCT-");
		}
		assertThat(notices(abel, "FEE_RECEIPT_ISSUED") + notices(abel, "FEE_PAYMENT_RECEIVED")).isZero();
		assertThat(notices(p.manager().userId(), "FEE_RECEIPT_ISSUED")).isZero();

		// both guardians and the finance staff read the receipt; it names the one student
		JsonNode mine = get("/api/v1/me/fees/receipts/" + receipt, father);
		assertThat(mine.get("studentName").asString()).isEqualTo("Abelpayxyz");
		assertThat(mine.get("lines")).hasSize(1);
		assertThat(mine.get("lines").get(0).get("invoiceId").asString()).isEqualTo(invoice.toString());
		assertThat(mine.has("issuedBy")).isFalse();
		assertThat(items(get("/api/v1/me/fees/receipts", mother))).hasSize(1);
		assertThat(get(p.api() + "/receipts/" + receipt, p.manager()).get("paymentId").asString()).isEqualTo(paymentId.toString());

		// paid: nothing is due any more
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", mother, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 409))
			.isEqualTo("fee.nothing_due");

		// a replayed or duplicated success allocates nothing more, issues no second receipt and notifies nobody again
		PaymentSucceeded again = new PaymentSucceeded(paymentId, "SCHOOL_INVOICE", invoice, p.schoolId(), mother.userId(), "SIMULATED",
				45_000L, p.currency(), Instant.now());
		// the two copies differ only by their time, so each has its own outbox row (two byte-identical events in one transaction
		// can race to complete the same row) and every listener still sees the same payment twice
		PaymentSucceeded againLater = new PaymentSucceeded(paymentId, "SCHOOL_INVOICE", invoice, p.schoolId(), mother.userId(), "SIMULATED",
				45_000L, p.currency(), again.completedAt().plusMillis(1));
		this.tx.executeWithoutResult((st) -> {
			this.publisher.publishEvent(again);
			this.publisher.publishEvent(againLater);
		});
		awaitEventsDone(paymentId);
		assertThat(count("select count(*) from payment_allocations where payment_id = ?", paymentId)).isEqualTo(1);
		assertThat(count("select count(*) from receipts where payment_id = ?", paymentId)).isEqualTo(1);
		assertThat(paid(invoice)).isEqualTo(45_000L);
		assertThat(creditOf(abel)).isZero();
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%");
		assertThat(notices(mother.userId(), "FEE_PAYMENT_RECEIVED")).isEqualTo(1);
		assertThat(notices(father.userId(), "FEE_RECEIPT_ISSUED")).isEqualTo(1);
	}

	@Test
	void aLateSecondSuccessForASettledInvoiceBecomesACreditNeverASecondAllocation() throws Exception {
		Px p = payments("fee-late");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 30_000);
		Persona mother = guardian(abel, "fee-late-mother");

		// the first attempt fails (the invoice is still due), the second one succeeds
		UUID first = id(pay(mother, "SCHOOL_INVOICE", invoice, 201));
		this.provider.fail(reference(first));
		assertThat(confirm(mother, first).get("status").asString()).isEqualTo("FAILED");
		assertThat(invoiceStatus(invoice)).isEqualTo("ISSUED");
		assertThat(count("select count(*) from payment_allocations where invoice_id = ?", invoice)).isZero();
		UUID second = payAndSettle(mother, "SCHOOL_INVOICE", invoice);
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");

		// the provider later confirms the first one too: the money is kept as a credit for the student
		this.provider.succeed(reference(first));
		assertThat(confirm(mother, first).get("status").asString()).isEqualTo("SUCCEEDED");
		UUID lateReceipt = awaitReceipt(first);
		assertThat(count("select count(*) from payment_allocations where payment_id = ?", first)).isZero();
		assertThat(allocated(invoice)).isEqualTo(30_000L);
		assertThat(paid(invoice)).isEqualTo(30_000L);
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");
		assertThat(creditOf(abel)).isEqualTo(30_000L);
		Map<String, Object> late = this.jdbc.queryForMap("select allocated_minor, credit_minor, lines::text as lines from receipts where id = ?",
				lateReceipt);
		assertThat(late.get("allocated_minor")).isEqualTo(0L);
		assertThat(late.get("credit_minor")).isEqualTo(30_000L);
		assertThat(late.get("lines").toString()).contains("CREDIT");
		JsonNode credit = get(p.api() + "/students/" + abel + "/credit", p.manager());
		assertThat(credit.get("balances").get(0).get("balanceMinor").asLong()).isEqualTo(30_000L);
		assertThat(credit.get("entries").get(0).get("paymentId").asString()).isEqualTo(first.toString());
		assertThat(receiptNumbers(p.schoolId())).hasSize(2);
		assertThat(second).isNotEqualTo(first);
	}

	@Test
	void aConfirmedPaymentNotSettledYetBlocksEveryNewPaymentOfTheInvoiceForEveryGuardian() throws Exception {
		Px p = payments("fee-settling");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 45_000, 20_000, 25_000);
		Persona mother = guardian(abel, "fee-settling-mother");
		Persona father = guardian(abel, "fee-settling-father");
		UUID payment = id(pay(mother, "SCHOOL_INVOICE", invoice, 201));
		try (Held held = holdSettlement(invoice)) {
			this.provider.succeed(reference(payment));
			assertThat(confirm(mother, payment).get("status").asString()).isEqualTo("SUCCEEDED");
			// the settlement waits: no receipt, and the ledger still shows the whole invoice open
			assertThat(count("select count(*) from receipts where payment_id = ?", payment)).isZero();
			assertThat(allocated(invoice)).isZero();
			for (Persona payer : List.of(mother, father)) {
				for (Object[] payable : List.of(new Object[] { "SCHOOL_INVOICE", invoice },
						new Object[] { "SCHOOL_INVOICE_INSTALLMENT", installment(invoice, 1) },
						new Object[] { "SCHOOL_INVOICE_INSTALLMENT", installment(invoice, 2) })) {
					assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", payer, body("payableType", payable[0], "payableId", payable[1]), 409))
						.as(payer + " " + payable[0])
						.isEqualTo("fee.payment_in_progress");
				}
				// no pay button meanwhile; the balance is what the ledger says until the receipt exists
				JsonNode view = get("/api/v1/me/fees/invoices/" + invoice, payer);
				assertThat(view.get("canPay").asBoolean()).isFalse();
				assertThat(view.get("status").asString()).isEqualTo("ISSUED");
				assertThat(view.get("balanceMinor").asLong()).isEqualTo(45_000L);
				assertThat(get("/api/v1/me/fees/balances", payer).get(0).get("canPay").asBoolean()).isFalse();
			}
		}
		awaitReceipt(payment);
		assertThat(count("select count(*) from payments where invoice_id = ?", invoice)).isEqualTo(1);
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");
		assertThat(paid(invoice)).isEqualTo(45_000L);
		assertThat(creditOf(abel)).isZero();
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", father, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 409))
			.isEqualTo("fee.nothing_due");
	}

	@Test
	void anInstalmentPaidButNotSettledYetBlocksTheInvoiceUntilItsReceiptExists() throws Exception {
		Px p = payments("fee-settling-inst");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 45_000, 20_000, 25_000);
		Persona mother = guardian(abel, "fee-settling-inst-mother");
		Persona father = guardian(abel, "fee-settling-inst-father");
		UUID payment = id(pay(mother, "SCHOOL_INVOICE_INSTALLMENT", installment(invoice, 2), 201));
		try (Held held = holdSettlement(invoice)) {
			this.provider.succeed(reference(payment));
			assertThat(confirm(mother, payment).get("status").asString()).isEqualTo("SUCCEEDED");
			assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", father, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 409))
				.isEqualTo("fee.payment_in_progress");
			assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", mother,
					body("payableType", "SCHOOL_INVOICE_INSTALLMENT", "payableId", installment(invoice, 2)), 409))
				.isEqualTo("fee.payment_in_progress");
			assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", father,
					body("payableType", "SCHOOL_INVOICE_INSTALLMENT", "payableId", installment(invoice, 1)), 409))
				.isEqualTo("fee.payment_in_progress");
			assertThat(get("/api/v1/me/fees/invoices/" + invoice, father).get("canPay").asBoolean()).isFalse();
			assertThat(get("/api/v1/me/fees/balances", father).get(0).get("canPay").asBoolean()).isFalse();
		}
		awaitReceipt(payment);
		assertThat(invoiceStatus(invoice)).isEqualTo("PARTIALLY_PAID");
		// settled: the rest of the invoice can be paid again, and only the rest
		assertThat(get("/api/v1/me/fees/invoices/" + invoice, father).get("canPay").asBoolean()).isTrue();
		assertThat(get("/api/v1/me/fees/balances", father).get(0).get("canPay").asBoolean()).isTrue();
		assertThat(pay(father, "SCHOOL_INVOICE", invoice, 201).get("amountMinor").asLong()).isEqualTo(20_000L);
	}

	/** The invoice row held by another transaction, so that {@code FeeOnlinePayments} waits before it settles. */
	private interface Held extends AutoCloseable {

		@Override
		void close() throws Exception;

	}

	/**
	 * Holds the invoice row as the settlement's own lock would ({@code for no key update}: it blocks the settlement's
	 * {@code for update} but not the key-share lock a new payment's foreign key takes), until the returned handle is closed.
	 */
	private Held holdSettlement(UUID invoice) throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService holder = Executors.newSingleThreadExecutor();
		Future<?> done = holder.submit(() -> this.tx.executeWithoutResult((st) -> {
			this.jdbc.queryForObject("select id from invoices where id = ? for no key update", UUID.class, invoice);
			locked.countDown();
			try {
				release.await(60, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
		return () -> {
			release.countDown();
			try {
				done.get(30, TimeUnit.SECONDS);
			}
			finally {
				holder.shutdownNow();
			}
		};
	}

	@Test
	void theGuardianIsOfferedPaymentOnlyWhereTheSchoolCanTakeIt() throws Exception {
		Px p = payments("fee-canpay");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 45_000);
		Persona mother = guardian(abel, "fee-canpay-mother");
		assertThat(get("/api/v1/me/fees/invoices/" + invoice, mother).get("canPay").asBoolean()).isTrue();
		assertThat(get("/api/v1/me/fees/balances", mother).get(0).get("canPay").asBoolean()).isTrue();

		this.jdbc.update("update feature_overrides set enabled = false where school_id = ? and feature_key = 'payments'", p.schoolId());
		this.cacheManager.getCache("school-configuration").clear();
		assertThat(get("/api/v1/me/fees/invoices/" + invoice, mother).get("canPay").asBoolean()).isFalse();
		assertThat(get("/api/v1/me/fees/balances", mother).get(0).get("canPay").asBoolean()).isFalse();
	}

	@Test
	void anInstalmentIsPaidByItselfAndTheInvoiceHasOneCheckoutAtATime() throws Exception {
		Px p = payments("fee-inst");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 45_000, 20_000, 25_000);
		Persona mother = guardian(abel, "fee-inst-mother");
		UUID second = installment(invoice, 2);

		JsonNode open = pay(mother, "SCHOOL_INVOICE_INSTALLMENT", second, 201);
		assertThat(open.get("amountMinor").asLong()).isEqualTo(25_000L);
		// while the instalment is being paid, the whole invoice cannot be paid by anybody
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", mother, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 409))
			.isEqualTo("fee.payment_in_progress");
		UUID payment = id(open);
		// two starts at the same moment pass the read check together: the database keeps one live checkout per invoice
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor,
				                      currency_code, status, verification_status, merchant_reference, idempotency_key, initiated_at, expires_at)
				select ?, 'SCHOOL_INVOICE', ?, school_id, country_code, payer_id, provider_code, 45000, currency_code, 'INITIATED',
				       'PENDING', ?, ?, now(), now() + interval '15 minutes'
				from payments where id = ?""", Ids.newId(), invoice, "race-" + Ids.newId(), "race-" + Ids.newId(), payment))
			.isInstanceOf(DuplicateKeyException.class);
		this.provider.succeed(reference(payment));
		confirm(mother, payment);
		awaitReceipt(payment);
		assertThat(invoiceStatus(invoice)).isEqualTo("PARTIALLY_PAID");
		assertThat(this.jdbc.queryForObject("select paid_minor from invoice_installments where id = ?", Long.class, second)).isEqualTo(25_000L);
		assertThat(this.jdbc.queryForObject("select paid_minor from invoice_installments where id = ?", Long.class, installment(invoice, 1)))
			.isZero();
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", mother, body("payableType", "SCHOOL_INVOICE_INSTALLMENT", "payableId", second),
				409))
			.isEqualTo("fee.nothing_due");

		// the rest of the invoice is the first instalment
		assertThat(pay(mother, "SCHOOL_INVOICE", invoice, 201).get("amountMinor").asLong()).isEqualTo(20_000L);
	}

	@Test
	void onlyAGuardianWhoMaySeeAndPayTheChildsFeesMayPayAndEverybodyElseFindsNothing() throws Exception {
		Px p = payments("fee-who");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 10_000);
		Persona noPay = this.personas.newUser("fee-who-nopay");
		this.jdbc.update("update student_guardians set can_pay_fees = false where id = ?",
				this.personas.linkGuardian(abel, noPay.userId(), "ACTIVE", false));
		Persona noView = this.personas.newUser("fee-who-noview");
		this.jdbc.update("update student_guardians set can_view_fees = false where id = ?",
				this.personas.linkGuardian(abel, noView.userId(), "ACTIVE", false));
		Persona restricted = this.personas.newUser("fee-who-restricted");
		this.personas.linkGuardian(abel, restricted.userId(), "ACTIVE", true);
		Persona revoked = this.personas.newUser("fee-who-revoked");
		this.personas.linkGuardian(abel, revoked.userId(), "REVOKED", false);
		Persona pending = this.personas.newUser("fee-who-pending");
		this.personas.linkGuardian(abel, pending.userId(), "PENDING", false);
		UUID otherChild = student(p.fx(), "Other");
		Persona otherFamily = guardian(otherChild, "fee-who-otherfamily");
		Persona student = this.personas.personaFor("fee-who-student", abel);
		Persona teacher = this.personas.personaFor("fee-who-teacher", this.personas.newTeacher(p.schoolId(), "fee-who-teacher"));
		Px other = payments("fee-who-other");
		for (Persona nobody : List.of(noPay, noView, restricted, revoked, pending, otherFamily, student, teacher, p.manager(), p.fx().admin(),
				other.manager())) {
			assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", nobody, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 404))
				.as(nobody.toString())
				.isEqualTo("payment.payable_not_found");
		}
		assertThat(count("select count(*) from payments where invoice_id = ?", invoice)).isZero();

		// a cancelled invoice and a school without the fees feature have nothing to pay either
		Persona mother = guardian(abel, "fee-who-mother");
		UUID cancelled = invoice(p, abel, 5_000);
		call(HttpMethod.POST, p.api() + "/invoices/" + cancelled + "/cancel", p.manager(), body("reasonCode", "ERROR"), 200);
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", mother, body("payableType", "SCHOOL_INVOICE", "payableId", cancelled), 404))
			.isEqualTo("payment.payable_not_found");
		setFeature(p.schoolId(), false);
		assertThat(codeOf(HttpMethod.POST, "/api/v1/payments", mother, body("payableType", "SCHOOL_INVOICE", "payableId", invoice), 404))
			.isEqualTo("payment.payable_not_found");
		setFeature(p.schoolId(), true);
		assertThat(pay(mother, "SCHOOL_INVOICE", invoice, 201).get("amountMinor").asLong()).isEqualTo(10_000L);
	}

	@Test
	void aFailedPaymentChangesNothingAndASuccessForACancelledInvoiceIsKeptAsCredit() throws Exception {
		Px p = payments("fee-fail");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 12_000);
		Persona mother = guardian(abel, "fee-fail-mother");
		UUID failed = id(pay(mother, "SCHOOL_INVOICE", invoice, 201));
		this.provider.cancel(reference(failed));
		assertThat(confirm(mother, failed).get("status").asString()).isEqualTo("CANCELLED");
		await().atMost(Duration.ofSeconds(20)).until(() -> count("select count(*) from event_publication where completion_date is null "
				+ "and position(? in serialized_event::text) > 0", failed.toString()) == 0);
		assertThat(invoiceStatus(invoice)).isEqualTo("ISSUED");
		assertThat(count("select count(*) from payment_allocations where invoice_id = ?", invoice)).isZero();
		assertThat(count("select count(*) from receipts where payment_id = ?", failed)).isZero();

		// the school cancels the invoice while a payment is open: the money that still arrives is the student's credit
		UUID open = id(pay(mother, "SCHOOL_INVOICE", invoice, 201));
		call(HttpMethod.POST, p.api() + "/invoices/" + invoice + "/cancel", p.manager(), body("reasonCode", "WITHDRAWN"), 200);
		this.provider.succeed(reference(open));
		confirm(mother, open);
		awaitReceipt(open);
		assertThat(invoiceStatus(invoice)).isEqualTo("CANCELLED");
		assertThat(paid(invoice)).isZero();
		assertThat(creditOf(abel)).isEqualTo(12_000L);
	}

	private void awaitEventsDone(UUID paymentId) {
		await().atMost(Duration.ofSeconds(20)).until(() -> count("select count(*) from event_publication where completion_date is null "
				+ "and event_type like '%PaymentSucceeded' and position(? in serialized_event::text) > 0", paymentId.toString()) == 0);
	}

}
