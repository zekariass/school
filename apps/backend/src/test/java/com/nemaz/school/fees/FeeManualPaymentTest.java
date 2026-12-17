package com.nemaz.school.fees;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.support.RandomIds;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Cash, cheques and deposit slips (M31b, D30): recorded by a bursar, counted only after a second person verifies them (the
 * school's single-person mode is the only exception, flagged), voided only by a second person as negative rows that leave the
 * history in place, more than is open only with an explicit credit, gapless receipt numbers under concurrency, and who reads a
 * receipt.
 */
@IntegrationTest
class FeeManualPaymentTest extends FeePaymentsTestSupport {

	private String displayName(UUID user) {
		return this.jdbc.queryForObject("select display_name from users where id = ?", String.class, user);
	}

	@Test
	void cashCountsOnlyAfterASecondPersonVerifiesItAndTheRecorderCanNeverVerifyItself() throws Exception {
		Px p = payments("fee-cash");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 50_000);
		Persona mother = guardian(abel, "fee-cash-mother");

		JsonNode recorded = record(p, p.bursar(), abel, invoice, 20_000, null, 201);
		UUID cash = id(recorded);
		assertThat(recorded.get("status").asString()).isEqualTo("PENDING");
		assertThat(recorded.get("currencyCode").asString()).isEqualTo(p.currency());
		assertThat(recorded.has("receiptId")).isFalse();
		assertThat(allocated(invoice)).isZero();
		assertThat(invoiceStatus(invoice)).isEqualTo("ISSUED");
		assertThat(count("select count(*) from receipts where manual_payment_id = ?", cash)).isZero();
		// the bursar holds no verify permission; the administrator reads fees but neither records nor verifies
		assertThat(statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/verify", p.bursar(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/verify", p.fx().admin(), null)).isEqualTo(403);
		assertThat(record(p, p.fx().admin(), abel, invoice, 1_000, null, 403)).isNotNull();

		// somebody who holds both roles may not verify what they recorded themselves
		Persona dual = dual(p, "fee-cash-dual");
		UUID own = id(record(p, dual, abel, invoice, 5_000, null, 201));
		assertThat(verify(p, dual, own, 403).get("code").asString()).isEqualTo("fee.second_person_required");
		// switching the second approval of schedules off does not relax money
		setting(p.schoolId(), "fees.second_approval", false);
		assertThat(verify(p, dual, own, 403).get("code").asString()).isEqualTo("fee.second_person_required");

		JsonNode verified = verify(p, p.manager(), cash, 200);
		assertThat(verified.get("status").asString()).isEqualTo("VERIFIED");
		assertThat(verified.get("verificationMode").asString()).isEqualTo("SECOND_PERSON");
		assertThat(verified.get("singlePerson").asBoolean()).isFalse();
		// the detail names who verified it, as it names who recorded it (staff see names; nothing else is added)
		assertThat(verified.get("verifiedByName").asString()).isEqualTo(displayName(p.manager().userId()));
		assertThat(verified.get("recordedByName").asString()).isEqualTo(displayName(p.bursar().userId()));
		assertThat(verified.has("voidedByName")).isFalse();
		assertThat(allocated(invoice)).isEqualTo(20_000L);
		assertThat(paid(invoice)).isEqualTo(20_000L);
		assertThat(invoiceStatus(invoice)).isEqualTo("PARTIALLY_PAID");
		UUID receipt = UUID.fromString(verified.get("receiptId").asString());
		Map<String, Object> r = this.jdbc.queryForMap("select method, amount_minor, issued_by, status from receipts where id = ?", receipt);
		assertThat(r.get("method")).isEqualTo("CASH");
		assertThat(r.get("amount_minor")).isEqualTo(20_000L);
		assertThat(r.get("issued_by")).isEqualTo(p.manager().userId());
		// verifying twice is refused; the books did not move
		assertThat(verify(p, p.manager2(), cash, 409).get("code").asString()).isEqualTo("fee.manual_payment_state");
		assertThat(allocated(invoice)).isEqualTo(20_000L);
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "FEE_RECEIPT_ISSUED") == 1);
		assertThat(notices(mother.userId(), "FEE_PAYMENT_RECEIVED")).isZero();
		// the audit says who and how, never how much
		Map<String, Object> audit = this.jdbc.queryForMap("select actor_user_id, metadata::text as metadata from audit_logs "
				+ "where action = 'fees.manual_payment.verify' and target_id = ?", cash);
		assertThat(audit.get("actor_user_id")).isEqualTo(p.manager().userId());
		assertThat(RandomIds.removed(audit.get("metadata"))).contains("\"flagged\": false").doesNotContain("20000");
	}

	@Test
	void singlePersonModeLetsTheRecorderVerifyAndVoidAndFlagsEveryOne() throws Exception {
		Px p = payments("fee-single");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 8_000);
		Persona dual = dual(p, "fee-single-dual");
		setting(p.schoolId(), "fees.single_person_mode", true);
		UUID cash = id(record(p, dual, abel, invoice, 8_000, null, 201));
		JsonNode verified = verify(p, dual, cash, 200);
		assertThat(verified.get("verificationMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(verified.get("singlePerson").asBoolean()).isTrue();
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");
		assertThat(this.jdbc.queryForObject("select metadata->>'flagged' from audit_logs where action = 'fees.manual_payment.verify' "
				+ "and target_id = ?", String.class, cash)).isEqualTo("true");
		JsonNode voided = voidIt(p, dual, cash, "ERROR", 200);
		assertThat(voided.get("voidMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(this.jdbc.queryForObject("select metadata->>'flagged' from audit_logs where action = 'fees.manual_payment.void' "
				+ "and target_id = ?", String.class, cash)).isEqualTo("true");
		// the database itself refuses a self-verification that is not flagged as single-person
		UUID other = id(record(p, dual, abel, invoice, 1_000, true, 201));
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update("""
				update manual_payments set status = 'VERIFIED', verified_by = recorded_by, verified_at = now(), verification_mode = 'SECOND_PERSON'
				where id = ?""", other)).hasMessageContaining("ck_manual_payments_verifier");
	}

	@Test
	void aVoidNeedsASecondPersonReversesWithNegativeRowsAndKeepsTheHistory() throws Exception {
		Px p = payments("fee-void");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 30_000);
		Persona dual = dual(p, "fee-void-dual");
		UUID cash = id(record(p, dual, abel, invoice, 30_000, null, 201));
		JsonNode verified = verify(p, p.manager(), cash, 200);
		UUID receipt = UUID.fromString(verified.get("receiptId").asString());
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");

		// the recorder may not void (even holding the permission), the bursar has no void permission
		assertThat(voidIt(p, dual, cash, "ERROR", 403).get("code").asString()).isEqualTo("fee.second_person_required");
		assertThat(statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/void", p.bursar(), body("reasonCode", "ERROR")))
			.isEqualTo(403);
		assertThat(invoiceStatus(invoice)).isEqualTo("PAID");

		JsonNode voided = voidIt(p, p.manager2(), cash, "BOUNCED", 200);
		assertThat(voided.get("status").asString()).isEqualTo("VOIDED");
		assertThat(voided.get("voidReasonCode").asString()).isEqualTo("BOUNCED");
		assertThat(voided.get("voidedByName").asString()).isEqualTo(displayName(p.manager2().userId()));
		assertThat(voided.get("verifiedByName").asString()).isEqualTo(displayName(p.manager().userId()));
		assertThat(invoiceStatus(invoice)).isEqualTo("ISSUED");
		assertThat(paid(invoice)).isZero();
		List<Long> rows = this.jdbc.queryForList("select amount_minor from payment_allocations where manual_payment_id = ? order by allocated_at, amount_minor desc",
				Long.class, cash);
		assertThat(rows).containsExactly(30_000L, -30_000L);
		Map<String, Object> r = this.jdbc.queryForMap("select status, void_reason_code, voided_by, amount_minor from receipts where id = ?", receipt);
		assertThat(r.get("status")).isEqualTo("VOIDED");
		assertThat(r.get("void_reason_code")).isEqualTo("BOUNCED");
		assertThat(r.get("voided_by")).isEqualTo(p.manager2().userId());
		assertThat(r.get("amount_minor")).isEqualTo(30_000L);
		assertThat(this.jdbc.queryForObject("select amount_minor from manual_payments where id = ?", Long.class, cash)).isEqualTo(30_000L);
		// a void is final and happens once
		assertThat(voidIt(p, p.manager(), cash, "ERROR", 409).get("code").asString()).isEqualTo("fee.manual_payment_state");
		assertThat(count("select count(*) from payment_allocations where manual_payment_id = ?", cash)).isEqualTo(2);
		// the voided receipt stays listed, and a guardian sees it as void without a reason
		JsonNode listed = get(p.api() + "/receipts?status=VOIDED", p.manager());
		assertThat(items(listed)).extracting((n) -> n.get("id").asString()).contains(receipt.toString());
		Persona mother = guardian(abel, "fee-void-mother");
		JsonNode seen = get("/api/v1/me/fees/receipts/" + receipt, mother);
		assertThat(seen.get("status").asString()).isEqualTo("VOIDED");
		assertThat(seen.has("voidReasonCode")).isFalse();
	}

	@Test
	void moreThanIsOpenNeedsAnExplicitCreditAndAPaymentWithoutAnInvoicePaysTheOldestFirst() throws Exception {
		Px p = payments("fee-credit");
		UUID abel = student(p.fx(), "Abel");
		UUID later = invoiceDue(p, abel, 20_000, 30);
		UUID sooner = invoiceDue(p, abel, 10_000, 5);
		assertThat(record(p, p.bursar(), abel, sooner, 15_000, null, 409).get("code").asString()).isEqualTo("fee.amount_exceeds_balance");
		assertThat(record(p, p.bursar(), abel, null, 35_000, false, 409).get("code").asString()).isEqualTo("fee.amount_exceeds_balance");
		// a pending payment already covers part of what is open
		UUID pending = id(record(p, p.bursar(), abel, null, 25_000, null, 201));
		assertThat(record(p, p.bursar(), abel, null, 10_000, null, 409).get("code").asString()).isEqualTo("fee.amount_exceeds_balance");
		JsonNode verified = verify(p, p.manager(), pending, 200);
		assertThat(invoiceStatus(sooner)).isEqualTo("PAID");
		assertThat(invoiceStatus(later)).isEqualTo("PARTIALLY_PAID");
		assertThat(paid(later)).isEqualTo(15_000L);
		assertThat(this.jdbc.queryForObject("select jsonb_array_length(lines) from receipts where id = ?", Integer.class,
				UUID.fromString(verified.get("receiptId").asString()))).isEqualTo(2);

		// with an explicit credit the rest is kept for the student, and a void takes the credit back
		UUID extra = id(record(p, p.bursar(), abel, later, 8_000, true, 201));
		JsonNode withCredit = verify(p, p.manager(), extra, 200);
		assertThat(invoiceStatus(later)).isEqualTo("PAID");
		assertThat(creditOf(abel)).isEqualTo(3_000L);
		Map<String, Object> r = this.jdbc.queryForMap("select allocated_minor, credit_minor from receipts where id = ?",
				UUID.fromString(withCredit.get("receiptId").asString()));
		assertThat(r.get("allocated_minor")).isEqualTo(5_000L);
		assertThat(r.get("credit_minor")).isEqualTo(3_000L);
		assertThat(get(p.api() + "/students/" + abel + "/credit", p.manager()).get("balances").get(0).get("balanceMinor").asLong())
			.isEqualTo(3_000L);
		voidIt(p, p.manager2(), extra, "DUPLICATE", 200);
		assertThat(creditOf(abel)).isZero();
		assertThat(paid(later)).isEqualTo(15_000L);
		assertThat(count("select count(*) from student_fee_credits where student_id = ?", abel)).isEqualTo(2);
	}

	@Test
	void aRejectionNeedsASecondPersonAndMovesNoMoney() throws Exception {
		Px p = payments("fee-reject");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 9_000);
		Persona dual = dual(p, "fee-reject-dual");
		UUID cash = id(record(p, dual, abel, invoice, 9_000, null, 201));
		assertThat(call(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/reject", dual, body("reasonCode", "NOT_RECEIVED"), 403)
			.get("code").asString()).isEqualTo("fee.second_person_required");
		JsonNode rejected = call(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/reject", p.manager(),
				body("reasonCode", "NOT_RECEIVED"), 200);
		assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
		assertThat(rejected.get("rejectionCode").asString()).isEqualTo("NOT_RECEIVED");
		assertThat(allocated(invoice)).isZero();
		assertThat(count("select count(*) from receipts where manual_payment_id = ?", cash)).isZero();
		assertThat(verify(p, p.manager(), cash, 409).get("code").asString()).isEqualTo("fee.manual_payment_state");
		assertThat(voidIt(p, p.manager(), cash, "ERROR", 409).get("code").asString()).isEqualTo("fee.manual_payment_state");
		// the pending queue no longer lists it
		assertThat(items(get(p.api() + "/manual-payments?status=PENDING", p.manager()))).isEmpty();
	}

	@Test
	void anotherSchoolFindsNothingAndTheInputIsChecked() throws Exception {
		Px p = payments("fee-iso");
		Px other = payments("fee-iso-other");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 9_000);
		UUID cash = id(record(p, p.bursar(), abel, invoice, 9_000, null, 201));
		assertThat(statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + cash + "/verify", other.manager(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, p.api() + "/manual-payments/" + cash, other.manager(), null)).isEqualTo(404);
		// the other school's own URL does not reach this school's payment either
		assertThat(statusOf(HttpMethod.POST, other.api() + "/manual-payments/" + cash + "/verify", other.manager(), null)).isEqualTo(404);
		assertThat(record(p, other.bursar(), abel, invoice, 1_000, null, 404)).isNotNull();
		// a student or invoice of another school, a date ahead, a bad amount or reference
		UUID stranger = student(other.fx(), "Stranger");
		assertThat(record(p, p.bursar(), stranger, null, 1_000, true, 404).get("code").asString()).isEqualTo("fee.student_not_found");
		UUID otherInvoice = invoice(other, stranger, 5_000);
		assertThat(record(p, p.bursar(), abel, otherInvoice, 1_000, null, 404).get("code").asString()).isEqualTo("fee.invoice_not_found");
		assertThat(record(p, p.bursar(), abel, invoice, 0, null, 400).get("code").asString()).isEqualTo("fee.amount_invalid");
		assertThat(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel, "method", "CASH", "amountMinor", 100,
				"receivedOn", today(p.fx()).plusDays(2).toString()), 400).get("code").asString()).isEqualTo("fee.received_on_invalid");
		assertThat(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel, "method", "CHEQUE", "amountMinor", 100,
				"receivedOn", today(p.fx()).toString(), "reference", "AB‮cd"), 400).get("code").asString()).isEqualTo("fee.reference_invalid");
		// without the feature nothing of it answers
		setFeature(p.schoolId(), false);
		assertThat(record(p, p.bursar(), abel, invoice, 1_000, null, 403).get("code").asString()).isEqualTo("fee.feature_disabled");
	}

	@Test
	void receiptNumbersAreGaplessUnderConcurrentVerification() throws Exception {
		Px p = payments("fee-gapless");
		UUID abel = student(p.fx(), "Abel");
		List<UUID> cash = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			UUID invoice = invoice(p, abel, 1_000 + i);
			cash.add(id(record(p, p.bursar(), abel, invoice, 1_000 + i, null, 201)));
		}
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			List<Future<Integer>> results = new ArrayList<>();
			for (UUID id : cash) {
				Persona who = (cash.indexOf(id) % 2 == 0) ? p.manager() : p.manager2();
				Callable<Integer> task = () -> statusOf(HttpMethod.POST, p.api() + "/manual-payments/" + id + "/verify", who, null);
				results.add(pool.submit(task));
			}
			for (Future<Integer> f : results) {
				assertThat(f.get()).isEqualTo(200);
			}
		}
		finally {
			pool.shutdown();
		}
		List<Long> seqs = this.jdbc.queryForList("select receipt_seq from receipts where school_id = ? order by receipt_seq", Long.class,
				p.schoolId());
		assertThat(seqs).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
		assertThat(receiptNumbers(p.schoolId())).allMatch((n) -> n.matches("RCT-\\d{4}-00000[1-8]"));
	}

	@Test
	void receiptsAreReadByTheChildsGuardiansWhoMaySeeFeesAndByNobodyElse() throws Exception {
		Px p = payments("fee-read");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 4_000);
		Persona mother = guardian(abel, "fee-read-mother");
		Persona noView = this.personas.newUser("fee-read-noview");
		this.jdbc.update("update student_guardians set can_view_fees = false where id = ?",
				this.personas.linkGuardian(abel, noView.userId(), "ACTIVE", false));
		Persona restricted = this.personas.newUser("fee-read-restricted");
		this.personas.linkGuardian(abel, restricted.userId(), "ACTIVE", true);
		UUID otherChild = student(p.fx(), "Other");
		Persona otherFamily = guardian(otherChild, "fee-read-other");
		Persona student = this.personas.personaFor("fee-read-student", abel);
		Persona teacher = this.personas.personaFor("fee-read-teacher", this.personas.newTeacher(p.schoolId(), "fee-read-teacher"));
		UUID cash = id(record(p, p.bursar(), abel, invoice, 4_000, null, 201));
		UUID receipt = UUID.fromString(verify(p, p.manager(), cash, 200).get("receiptId").asString());

		assertThat(get("/api/v1/me/fees/receipts/" + receipt, mother).get("number").asString()).startsWith("RCT-");
		for (Persona nobody : List.of(noView, restricted, otherFamily, student, teacher)) {
			assertThat(codeOf(HttpMethod.GET, "/api/v1/me/fees/receipts/" + receipt, nobody, null, 404)).isEqualTo("fee.receipt_not_found");
			assertThat(items(get("/api/v1/me/fees/receipts", nobody))).isEmpty();
		}
		// teachers and students have no staff view of fees
		assertThat(statusOf(HttpMethod.GET, p.api() + "/receipts/" + receipt, teacher, null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, p.api() + "/receipts", student, null)).isEqualTo(403);
		// another school's finance manager does not find the school at all
		Px other = payments("fee-read-other-school");
		assertThat(statusOf(HttpMethod.GET, p.api() + "/receipts/" + receipt, other.manager(), null)).isEqualTo(404);
		// a school without the feature shows nothing to guardians
		setFeature(p.schoolId(), false);
		assertThat(codeOf(HttpMethod.GET, "/api/v1/me/fees/receipts/" + receipt, mother, null, 404)).isEqualTo("fee.receipt_not_found");
		assertThat(items(get("/api/v1/me/fees/receipts", mother))).isEmpty();
	}

}
