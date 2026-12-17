package com.nemaz.school.fees;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A student's credit in use (owner decision D47): applied to a later invoice and returned to the family outside the system, each
 * only after a second person decides (the school's single-person mode is the only exception, flagged), voided by negative rows that
 * keep the history, never spending more than the credit holds or more than the invoice asks for, also under real concurrency, and
 * read by finance staff and by the child's guardians who may see fees.
 */
@IntegrationTest
class FeeCreditUseTest extends FeePaymentsTestSupport {

	/** Gives the student {@code amount} of credit the way it arises: cash above what is open, kept as credit, verified. */
	private UUID credit(Px p, UUID student, long amount) throws Exception {
		UUID invoice = invoice(p, student, 1_000);
		UUID cash = id(record(p, p.bursar(), student, invoice, 1_000 + amount, true, 201));
		verify(p, p.manager(), cash, 200);
		return cash;
	}

	private JsonNode requestUse(Px p, Persona as, UUID student, UUID invoice, long amount, int status) throws Exception {
		return call(HttpMethod.POST, p.api() + "/credit-applications", as, body("studentId", student, "invoiceId", invoice, "amountMinor", amount),
				status);
	}

	private JsonNode decide(Px p, Persona as, String path, Object body, int status) throws Exception {
		return call(HttpMethod.POST, p.api() + path, as, body, status);
	}

	private JsonNode recordReturn(Px p, Persona as, UUID student, String method, long amount, String reference, int status) throws Exception {
		Map<String, Object> request = new java.util.LinkedHashMap<>(body("studentId", student, "method", method, "amountMinor", amount,
				"returnedOn", today(p.fx()).toString()));
		if (reference != null) {
			request.put("reference", reference);
		}
		return call(HttpMethod.POST, p.api() + "/credit-returns", as, request, status);
	}

	private long balance(Px p, UUID student) throws Exception {
		JsonNode balances = get(p.api() + "/students/" + student + "/credit", p.manager()).get("balances");
		return balances.isEmpty() ? 0 : balances.get(0).get("balanceMinor").asLong();
	}

	@Test
	void aCreditPaysALaterInvoiceOnlyAfterASecondPersonApprovesIt() throws Exception {
		Px p = payments("fee-use");
		UUID abel = student(p.fx(), "Abel");
		Persona mother = guardian(abel, "fee-use-mother");
		credit(p, abel, 6_000);
		UUID later = invoice(p, abel, 10_000);
		assertThat(creditOf(abel)).isEqualTo(6_000L);

		// more than the credit, more than is open, another student's invoice, a bad amount
		assertThat(requestUse(p, p.bursar(), abel, later, 6_001, 409).get("code").asString()).isEqualTo("fee.credit_insufficient");
		UUID small = invoice(p, abel, 2_000);
		assertThat(requestUse(p, p.bursar(), abel, small, 2_001, 409).get("code").asString()).isEqualTo("fee.credit_more_than_open");
		UUID other = student(p.fx(), "Other");
		UUID othersInvoice = invoice(p, other, 5_000);
		assertThat(requestUse(p, p.bursar(), abel, othersInvoice, 1_000, 404).get("code").asString()).isEqualTo("fee.invoice_not_found");
		assertThat(requestUse(p, p.bursar(), abel, later, 0, 400).get("code").asString()).isEqualTo("fee.amount_invalid");
		// the administrator reads fees but moves no money; a teacher has no fee view at all
		assertThat(statusOf(HttpMethod.POST, p.api() + "/credit-applications", p.fx().admin(),
				body("studentId", abel, "invoiceId", later, "amountMinor", 100))).isEqualTo(403);

		JsonNode requested = requestUse(p, p.bursar(), abel, later, 4_000, 201);
		UUID use = id(requested);
		assertThat(requested.get("status").asString()).isEqualTo("PENDING");
		assertThat(requested.get("invoiceId").asString()).isEqualTo(later.toString());
		assertThat(allocated(later)).isZero();
		assertThat(creditOf(abel)).isEqualTo(6_000L);
		// what waits for a second person is held: only 2,000 is free for another request
		JsonNode credit = get(p.api() + "/students/" + abel + "/credit", p.manager()).get("balances").get(0);
		assertThat(credit.get("balanceMinor").asLong()).isEqualTo(6_000L);
		assertThat(credit.get("pendingMinor").asLong()).isEqualTo(4_000L);
		assertThat(credit.get("availableMinor").asLong()).isEqualTo(2_000L);
		assertThat(requestUse(p, p.bursar(), abel, small, 2_001, 409).get("code").asString()).isEqualTo("fee.credit_insufficient");
		// the invoice says what a further use may still ask, and the queue's size is counted
		assertThat(get(p.api() + "/invoices/" + later, p.manager()).get("openAfterPendingMinor").asLong()).isEqualTo(6_000L);
		JsonNode waiting = get(p.api() + "/credit-pending-count", p.manager());
		assertThat(waiting.get("applications").asInt()).isEqualTo(1);
		assertThat(waiting.get("returns").asInt()).isZero();

		// the bursar holds no verify permission; a person holding both roles may not approve their own request
		assertThat(statusOf(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/approve", p.bursar(), null)).isEqualTo(403);
		Persona dual = dual(p, "fee-use-dual");
		UUID own = id(requestUse(p, dual, abel, small, 1_000, 201));
		assertThat(decide(p, dual, "/credit-applications/" + own + "/approve", null, 403).get("code").asString())
			.isEqualTo("fee.second_person_required");
		setting(p.schoolId(), "fees.second_approval", false);
		assertThat(decide(p, dual, "/credit-applications/" + own + "/approve", null, 403).get("code").asString())
			.isEqualTo("fee.second_person_required");

		JsonNode approved = decide(p, p.manager(), "/credit-applications/" + use + "/approve", null, 200);
		assertThat(approved.get("status").asString()).isEqualTo("APPLIED");
		assertThat(approved.get("approvalMode").asString()).isEqualTo("SECOND_PERSON");
		assertThat(approved.get("singlePerson").asBoolean()).isFalse();
		assertThat(allocated(later)).isEqualTo(4_000L);
		assertThat(paid(later)).isEqualTo(4_000L);
		assertThat(invoiceStatus(later)).isEqualTo("PARTIALLY_PAID");
		assertThat(creditOf(abel)).isEqualTo(2_000L);
		// the allocation and the credit row both name the application they come from
		assertThat(count("select count(*) from payment_allocations where credit_application_id = ? and invoice_id = ? and amount_minor = 4000",
				use, later)).isEqualTo(1);
		assertThat(count("select count(*) from student_fee_credits where credit_application_id = ? and kind = 'APPLIED' and amount_minor = -4000",
				use)).isEqualTo(1);
		// no receipt: no money was received (it was receipted as credit when it arose)
		assertThat(count("select count(*) from receipts where student_id = ?", abel)).isEqualTo(1);
		// approving twice is refused and moves nothing
		assertThat(decide(p, p.manager2(), "/credit-applications/" + use + "/approve", null, 409).get("code").asString())
			.isEqualTo("fee.credit_application_state");
		assertThat(allocated(later)).isEqualTo(4_000L);
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "FEE_CREDIT_APPLIED") == 1);
		Map<String, Object> audit = this.jdbc.queryForMap("select actor_user_id, metadata::text as metadata from audit_logs "
				+ "where action = 'fees.credit_application.approve' and target_id = ?", use);
		assertThat(audit.get("actor_user_id")).isEqualTo(p.manager().userId());
		assertThat(audit.get("metadata").toString()).contains("\"flagged\": false").doesNotContain("amount");

		// a rejection needs a second person too, and moves nothing
		assertThat(decide(p, dual, "/credit-applications/" + own + "/reject", body("reasonCode", "WRONG_INVOICE"), 403).get("code").asString())
			.isEqualTo("fee.second_person_required");
		JsonNode rejected = decide(p, p.manager(), "/credit-applications/" + own + "/reject", body("reasonCode", "WRONG_INVOICE"), 200);
		assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
		assertThat(rejected.get("rejectionCode").asString()).isEqualTo("WRONG_INVOICE");
		assertThat(allocated(small)).isZero();
		assertThat(creditOf(abel)).isEqualTo(2_000L);
		assertThat(items(get(p.api() + "/credit-applications?status=PENDING", p.manager()))).isEmpty();
	}

	private String nameOf(UUID userId) {
		return this.jdbc.queryForObject("select display_name from users where id = ?", String.class, userId);
	}

	@Test
	void aVoidRestoresTheCreditReopensTheInvoiceAndACashVoidWaitsForIt() throws Exception {
		Px p = payments("fee-use-void");
		UUID abel = student(p.fx(), "Abel");
		UUID cash = credit(p, abel, 5_000);
		UUID later = invoice(p, abel, 5_000);
		Persona dual = dual(p, "fee-use-void-dual");
		UUID use = id(requestUse(p, dual, abel, later, 5_000, 201));
		decide(p, p.manager(), "/credit-applications/" + use + "/approve", null, 200);
		assertThat(invoiceStatus(later)).isEqualTo("PAID");
		assertThat(creditOf(abel)).isZero();

		// the cash whose credit paid the invoice cannot be voided while the credit is spent
		assertThat(voidIt(p, p.manager2(), cash, "BOUNCED", 409).get("code").asString()).isEqualTo("fee.credit_in_use");
		assertThat(get(p.api() + "/manual-payments/" + cash, p.manager()).get("status").asString()).isEqualTo("VERIFIED");

		// the requester may not void it (even holding the permission), the bursar holds no void permission
		assertThat(decide(p, dual, "/credit-applications/" + use + "/void", body("reasonCode", "ERROR"), 403).get("code").asString())
			.isEqualTo("fee.second_person_required");
		assertThat(statusOf(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/void", p.bursar(), body("reasonCode", "ERROR")))
			.isEqualTo(403);
		JsonNode voided = decide(p, p.manager2(), "/credit-applications/" + use + "/void", body("reasonCode", "WRONG_INVOICE"), 200);
		assertThat(voided.get("status").asString()).isEqualTo("VOIDED");
		assertThat(voided.get("voidReasonCode").asString()).isEqualTo("WRONG_INVOICE");
		assertThat(voided.get("approvedByName").asString()).isEqualTo(nameOf(p.manager().userId()));
		assertThat(voided.get("voidedByName").asString()).isEqualTo(nameOf(p.manager2().userId()));
		assertThat(voided.has("rejectedByName")).isFalse();
		get(p.api() + "/students/" + abel + "/credit", p.manager()).get("entries").forEach((e) -> {
			if (e.has("creditApplicationId")) {
				assertThat(e.get("invoiceNumber").asString()).isEqualTo(voided.get("invoiceNumber").asString());
			}
		});
		assertThat(invoiceStatus(later)).isEqualTo("ISSUED");
		assertThat(paid(later)).isZero();
		assertThat(creditOf(abel)).isEqualTo(5_000L);
		List<Long> rows = this.jdbc.queryForList("select amount_minor from payment_allocations where credit_application_id = ?", Long.class, use);
		assertThat(rows).containsExactlyInAnyOrder(5_000L, -5_000L);
		List<String> kinds = this.jdbc.queryForList("select kind from student_fee_credits where credit_application_id = ?", String.class, use);
		assertThat(kinds).containsExactlyInAnyOrder("APPLIED", "REVERSAL");
		assertThat(decide(p, p.manager(), "/credit-applications/" + use + "/void", body("reasonCode", "ERROR"), 409).get("code").asString())
			.isEqualTo("fee.credit_application_state");

		// now the cash can be voided, and the credit is back to nothing
		voidIt(p, p.manager2(), cash, "BOUNCED", 200);
		assertThat(creditOf(abel)).isZero();
	}

	@Test
	void aReturnIsRecordedThenVerifiedByASecondPersonAndCanBeVoided() throws Exception {
		Px p = payments("fee-return");
		UUID abel = student(p.fx(), "Abel");
		Persona mother = guardian(abel, "fee-return-mother");
		credit(p, abel, 7_000);

		// input: a number for a transfer, a day not ahead, an amount the credit has
		assertThat(recordReturn(p, p.bursar(), abel, "BANK_TRANSFER", 1_000, null, 400).get("code").asString()).isEqualTo("fee.reference_required");
		assertThat(recordReturn(p, p.bursar(), abel, "MOBILE_MONEY", 1_000, "TX‮ab", 400).get("code").asString())
			.isEqualTo("fee.reference_invalid");
		assertThat(call(HttpMethod.POST, p.api() + "/credit-returns", p.bursar(), body("studentId", abel, "method", "CASH", "amountMinor", 100,
				"returnedOn", today(p.fx()).plusDays(1).toString()), 400).get("code").asString()).isEqualTo("fee.returned_on_invalid");
		assertThat(recordReturn(p, p.bursar(), abel, "CASH", 7_001, null, 409).get("code").asString()).isEqualTo("fee.credit_insufficient");

		JsonNode recorded = recordReturn(p, p.bursar(), abel, "MOBILE_MONEY", 3_000, "MM-55120", 201);
		UUID ret = id(recorded);
		assertThat(recorded.get("status").asString()).isEqualTo("PENDING");
		assertThat(recorded.get("reference").asString()).isEqualTo("MM-55120");
		assertThat(creditOf(abel)).isEqualTo(7_000L);
		// cash needs no number; a pending return holds its amount
		UUID cashBack = id(recordReturn(p, p.bursar(), abel, "CASH", 4_000, null, 201));
		assertThat(recordReturn(p, p.bursar(), abel, "CASH", 1, null, 409).get("code").asString()).isEqualTo("fee.credit_insufficient");

		Persona dual = dual(p, "fee-return-dual");
		UUID own = id(call(HttpMethod.POST, p.api() + "/credit-returns/" + cashBack + "/reject", p.manager(), body("reasonCode", "NOT_RETURNED"), 200));
		assertThat(own).isEqualTo(cashBack);
		UUID mine = id(recordReturn(p, dual, abel, "CHEQUE", 1_000, "CHQ-1", 201));
		assertThat(decide(p, dual, "/credit-returns/" + mine + "/verify", null, 403).get("code").asString()).isEqualTo("fee.second_person_required");
		assertThat(statusOf(HttpMethod.POST, p.api() + "/credit-returns/" + ret + "/verify", p.bursar(), null)).isEqualTo(403);

		JsonNode verified = decide(p, p.manager(), "/credit-returns/" + ret + "/verify", null, 200);
		assertThat(verified.get("status").asString()).isEqualTo("VERIFIED");
		assertThat(verified.get("verificationMode").asString()).isEqualTo("SECOND_PERSON");
		assertThat(verified.get("verifiedByName").asString()).isEqualTo(nameOf(p.manager().userId()));
		assertThat(creditOf(abel)).isEqualTo(4_000L);
		assertThat(count("select count(*) from student_fee_credits where credit_return_id = ? and kind = 'RETURNED' and amount_minor = -3000", ret))
			.isEqualTo(1);
		assertThat(decide(p, p.manager2(), "/credit-returns/" + ret + "/verify", null, 409).get("code").asString()).isEqualTo("fee.credit_return_state");
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "FEE_CREDIT_RETURNED") == 1);

		// the transfer failed: a second person voids it and the credit is whole again, the history stays
		assertThat(decide(p, p.bursar(), "/credit-returns/" + ret + "/void", body("reasonCode", "TRANSFER_FAILED"), 403)).isNotNull();
		JsonNode voided = decide(p, p.manager2(), "/credit-returns/" + ret + "/void", body("reasonCode", "TRANSFER_FAILED"), 200);
		assertThat(voided.get("status").asString()).isEqualTo("VOIDED");
		assertThat(creditOf(abel)).isEqualTo(7_000L);
		assertThat(this.jdbc.queryForList("select kind from student_fee_credits where credit_return_id = ?", String.class, ret))
			.containsExactlyInAnyOrder("RETURNED", "REVERSAL");
		assertThat(decide(p, p.manager(), "/credit-returns/" + ret + "/void", body("reasonCode", "ERROR"), 409).get("code").asString())
			.isEqualTo("fee.credit_return_state");
		String audit = String.join("\n", this.jdbc.queryForList("select metadata::text from audit_logs where target_id = ?", String.class, ret));
		assertThat(audit).contains("MOBILE_MONEY").doesNotContain("MM-55120").doesNotContain("amount");
	}

	@Test
	void singlePersonModeLetsTheMakerDecideAndFlagsItInTheRowTheAuditAndTheDatabase() throws Exception {
		Px p = payments("fee-use-single");
		UUID abel = student(p.fx(), "Abel");
		credit(p, abel, 5_000);
		UUID later = invoice(p, abel, 3_000);
		Persona dual = dual(p, "fee-use-single-dual");
		setting(p.schoolId(), "fees.single_person_mode", true);
		UUID use = id(requestUse(p, dual, abel, later, 3_000, 201));
		JsonNode approved = decide(p, dual, "/credit-applications/" + use + "/approve", null, 200);
		assertThat(approved.get("approvalMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(approved.get("singlePerson").asBoolean()).isTrue();
		assertThat(this.jdbc.queryForObject("select metadata->>'flagged' from audit_logs where action = 'fees.credit_application.approve' "
				+ "and target_id = ?", String.class, use)).isEqualTo("true");
		UUID ret = id(recordReturn(p, dual, abel, "CASH", 2_000, null, 201));
		assertThat(decide(p, dual, "/credit-returns/" + ret + "/verify", null, 200).get("singlePerson").asBoolean()).isTrue();
		assertThat(creditOf(abel)).isZero();
		// the database refuses an unflagged self-decision
		UUID pending = Ids.newId();
		UUID next = invoice(p, abel, 1_000);
		this.jdbc.update("""
				insert into fee_credit_applications (id, school_id, student_id, invoice_id, amount_minor, currency_code, requested_by, requested_at)
				values (?, ?, ?, ?, 500, ?, ?, now())""", pending, p.schoolId(), abel, next, p.currency(), dual.userId());
		assertThatThrownBy(() -> this.jdbc.update("""
				update fee_credit_applications set status = 'APPLIED', approved_by = requested_by, approved_at = now(), approval_mode = 'SECOND_PERSON'
				where id = ?""", pending)).hasMessageContaining("ck_fee_credit_applications_approver");
		// an application must name an invoice of the same student
		UUID other = student(p.fx(), "Other");
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into fee_credit_applications (id, school_id, student_id, invoice_id, amount_minor, currency_code, requested_by, requested_at)
				values (?, ?, ?, ?, 500, ?, ?, now())""", Ids.newId(), p.schoolId(), other, next, p.currency(), dual.userId()))
			.hasMessageContaining("same student");
	}

	@Test
	void concurrentUsesAndReturnsNeverSpendMoreThanTheCredit() throws Exception {
		Px p = payments("fee-use-race");
		UUID abel = student(p.fx(), "Abel");
		credit(p, abel, 10_000);
		// six uses and two returns of 4,000 each, written as if they had all passed the request check at the same moment
		List<String> calls = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			UUID invoice = invoice(p, abel, 5_000);
			UUID use = Ids.newId();
			this.jdbc.update("""
					insert into fee_credit_applications (id, school_id, student_id, invoice_id, amount_minor, currency_code, requested_by, requested_at)
					values (?, ?, ?, ?, 4000, ?, ?, now())""", use, p.schoolId(), abel, invoice, p.currency(), p.bursar().userId());
			calls.add("/credit-applications/" + use + "/approve");
		}
		for (int i = 0; i < 2; i++) {
			UUID ret = Ids.newId();
			this.jdbc.update("""
					insert into fee_credit_returns (id, school_id, student_id, method, amount_minor, currency_code, returned_on, recorded_by, recorded_at)
					values (?, ?, ?, 'CASH', 4000, ?, current_date, ?, now())""", ret, p.schoolId(), abel, p.currency(), p.bursar().userId());
			calls.add("/credit-returns/" + ret + "/verify");
		}
		ExecutorService pool = Executors.newFixedThreadPool(8);
		CountDownLatch start = new CountDownLatch(1);
		List<Integer> statuses = new ArrayList<>();
		try {
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < calls.size(); i++) {
				Persona who = (i % 2 == 0) ? p.manager() : p.manager2();
				String path = calls.get(i);
				Callable<Integer> task = () -> {
					start.await();
					return statusOf(HttpMethod.POST, p.api() + path, who, null);
				};
				results.add(pool.submit(task));
			}
			start.countDown();
			for (Future<Integer> f : results) {
				statuses.add(f.get());
			}
		}
		finally {
			pool.shutdown();
		}
		assertThat(statuses).containsOnly(200, 409);
		assertThat(statuses.stream().filter((s) -> s == 200).count()).isEqualTo(2);
		assertThat(creditOf(abel)).isEqualTo(2_000L);
		long spent = this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from student_fee_credits where student_id = ? "
				+ "and kind in ('APPLIED', 'RETURNED')", Long.class, abel);
		assertThat(spent).isEqualTo(-8_000L);
		long allocatedFromCredit = this.jdbc.queryForObject("select coalesce(sum(a.amount_minor), 0) from payment_allocations a "
				+ "join fee_credit_applications c on c.id = a.credit_application_id where c.student_id = ?", Long.class, abel);
		long applied = this.jdbc.queryForObject("select coalesce(-sum(amount_minor), 0) from student_fee_credits where student_id = ? "
				+ "and kind = 'APPLIED'", Long.class, abel);
		assertThat(allocatedFromCredit).isEqualTo(applied);
	}

	@Test
	void theSameApplicationApprovedTwiceAtOnceMovesMoneyOnce() throws Exception {
		Px p = payments("fee-use-twice");
		UUID abel = student(p.fx(), "Abel");
		credit(p, abel, 3_000);
		UUID later = invoice(p, abel, 3_000);
		UUID use = id(requestUse(p, p.bursar(), abel, later, 3_000, 201));
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		try {
			Future<Integer> a = pool.submit(() -> {
				start.await();
				return statusOf(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/approve", p.manager(), null);
			});
			Future<Integer> b = pool.submit(() -> {
				start.await();
				return statusOf(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/approve", p.manager2(), null);
			});
			start.countDown();
			assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(200, 409);
		}
		finally {
			pool.shutdown();
		}
		assertThat(allocated(later)).isEqualTo(3_000L);
		assertThat(creditOf(abel)).isZero();
	}

	/**
	 * A use of credit and two cash payments of the same invoice decided at the same moment: whatever the order, the invoice takes
	 * exactly its total, and what it does not take is the student's credit again (a use that comes last finds nothing due and moves
	 * nothing; a payment that comes last keeps what no longer fits as credit). Nothing is lost or made.
	 */
	@Test
	void aUseRacingPaymentsOfTheSameInvoiceNeverOverpaysTheInvoiceOrLosesMoney() throws Exception {
		Px p = payments("fee-use-pay");
		UUID abel = student(p.fx(), "Abel");
		credit(p, abel, 6_000);
		for (int round = 0; round < 3; round++) {
			long creditBefore = creditOf(abel);
			UUID invoice = invoice(p, abel, 10_000);
			UUID use = id(requestUse(p, p.bursar(), abel, invoice, 6_000, 201));
			UUID cash = id(record(p, p.bursar(), abel, invoice, 4_000, null, 201));
			UUID more = id(record(p, p.bursar(), abel, null, 6_000, true, 201));
			ExecutorService pool = Executors.newFixedThreadPool(3);
			CountDownLatch start = new CountDownLatch(1);
			try {
				Future<Integer> a = pool.submit(() -> {
					start.await();
					return statusOf(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/approve", p.manager(), null);
				});
				Future<Integer> b = pool.submit(() -> {
					start.await();
					return statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/verify", p.manager2(), null);
				});
				Future<Integer> c = pool.submit(() -> {
					start.await();
					return statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + more + "/verify", p.manager(), null);
				});
				start.countDown();
				assertThat(b.get()).isEqualTo(200);
				assertThat(c.get()).isEqualTo(200);
				int used = a.get();
				assertThat(used).isIn(200, 409);
				if (used == 409) {
					// a refused approval leaves the request PENDING (it still holds the credit) until a second person rejects it
					assertThat(get(p.api() + "/credit-applications/" + use, p.manager()).get("status").asString()).isEqualTo("PENDING");
					decide(p, p.manager2(), "/credit-applications/" + use + "/reject", body("reasonCode", "WRONG_AMOUNT"), 200);
				}
			}
			finally {
				pool.shutdown();
			}
			assertThat(allocated(invoice)).isEqualTo(10_000L);
			assertThat(invoiceStatus(invoice)).isEqualTo("PAID");
			assertThat(creditOf(abel)).isEqualTo(creditBefore);
		}
	}

	@Test
	void guardiansWhoMaySeeFeesReadTheirChildsCreditAndNobodyElseDoes() throws Exception {
		Px p = payments("fee-credit-read");
		UUID abel = student(p.fx(), "Abel");
		Persona mother = guardian(abel, "fee-credit-read-mother");
		Persona noView = this.personas.newUser("fee-credit-read-noview");
		this.jdbc.update("update student_guardians set can_view_fees = false where id = ?",
				this.personas.linkGuardian(abel, noView.userId(), "ACTIVE", false));
		Persona restricted = this.personas.newUser("fee-credit-read-restricted");
		this.personas.linkGuardian(abel, restricted.userId(), "ACTIVE", true);
		UUID otherChild = student(p.fx(), "Other");
		Persona otherFamily = guardian(otherChild, "fee-credit-read-other");
		Persona student = this.personas.personaFor("fee-credit-read-student", abel);
		Persona teacher = this.personas.personaFor("fee-credit-read-teacher", this.personas.newTeacher(p.schoolId(), "fee-credit-read-teacher"));

		credit(p, abel, 5_000);
		UUID later = invoice(p, abel, 2_000);
		UUID use = id(requestUse(p, p.bursar(), abel, later, 2_000, 201));
		decide(p, p.manager(), "/credit-applications/" + use + "/approve", null, 200);
		UUID ret = id(recordReturn(p, p.bursar(), abel, "BANK_TRANSFER", 1_000, "BT-REF-998877", 201));
		decide(p, p.manager(), "/credit-returns/" + ret + "/verify", null, 200);
		// a pending return is not shown to the family
		recordReturn(p, p.bursar(), abel, "CASH", 500, null, 201);

		JsonNode mine = get("/api/v1/me/fees/credits", mother);
		assertThat(mine).hasSize(1);
		JsonNode account = mine.get(0);
		assertThat(account.get("studentId").asString()).isEqualTo(abel.toString());
		assertThat(account.get("balanceMinor").asLong()).isEqualTo(2_000L);
		List<String> kinds = new ArrayList<>();
		account.get("entries").forEach((e) -> kinds.add(e.get("kind").asString()));
		assertThat(kinds).containsExactlyInAnyOrder("OVERPAYMENT", "APPLIED", "RETURNED");
		account.get("entries").forEach((e) -> {
			if (e.get("kind").asString().equals("APPLIED")) {
				assertThat(e.get("invoiceId").asString()).isEqualTo(later.toString());
				assertThat(e.get("amountMinor").asLong()).isEqualTo(-2_000L);
			}
			if (e.get("kind").asString().equals("RETURNED")) {
				assertThat(e.get("returnMethod").asString()).isEqualTo("BANK_TRANSFER");
			}
		});
		// no staff, no reference, no reason
		String text = mine.toString();
		assertThat(text).doesNotContain("ByName").doesNotContain("BT-REF-998877").doesNotContain(p.manager().userId().toString())
			.doesNotContain(p.bursar().userId().toString()).doesNotContain("reasonCode");
		assertThat(get("/api/v1/me/fees/credits?studentId=" + otherChild, mother)).isEmpty();

		for (Persona nobody : List.of(noView, restricted, otherFamily, student, teacher)) {
			assertThat(get("/api/v1/me/fees/credits", nobody)).as(nobody.toString()).isEmpty();
		}
		// staff of no finance role see nothing of it; another school's manager finds no school
		assertThat(statusOf(HttpMethod.GET, p.api() + "/credit-applications", teacher, null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, p.api() + "/credit-returns/" + ret, student, null)).isEqualTo(403);
		Px other = payments("fee-credit-read-other-school");
		assertThat(statusOf(HttpMethod.GET, p.api() + "/credit-returns/" + ret, other.manager(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, other.api() + "/credit-returns/" + ret + "/void", other.manager(), body("reasonCode", "ERROR")))
			.isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, other.api() + "/credit-applications/" + use + "/void", other.manager(), body("reasonCode", "ERROR")))
			.isEqualTo(404);
		// without the feature the family sees nothing and staff get the feature code
		setFeature(p.schoolId(), false);
		assertThat(get("/api/v1/me/fees/credits", mother)).isEmpty();
		assertThat(codeOf(HttpMethod.GET, p.api() + "/credit-applications", p.manager(), null, 403)).isEqualTo("fee.feature_disabled");
	}

	@Test
	void aRepeatedRequestWithTheSameKeyIsRecordedOnce() throws Exception {
		Px p = payments("fee-use-idem");
		UUID abel = student(p.fx(), "Abel");
		credit(p, abel, 2_000);
		UUID later = invoice(p, abel, 2_000);
		String key = UUID.randomUUID().toString();
		String body = this.json.writeValueAsString(body("studentId", abel, "invoiceId", later, "amountMinor", 2_000));
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			var response = this.mvc.perform(post(p.api() + "/credit-applications").with(p.bursar().bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.header("Idempotency-Key", key)
				.content(body)).andReturn().getResponse();
			assertThat(response.getStatus()).isEqualTo(201);
			ids.add(this.json.readTree(response.getContentAsString()).get("id").asString());
		}
		assertThat(ids.get(0)).isEqualTo(ids.get(1));
		assertThat(count("select count(*) from fee_credit_applications where student_id = ?", abel)).isEqualTo(1);
	}

}
