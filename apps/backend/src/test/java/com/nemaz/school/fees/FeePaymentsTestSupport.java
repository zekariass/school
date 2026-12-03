package com.nemaz.school.fees;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.payments.infrastructure.SimulatedPaymentProvider;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.awaitility.Awaitility.await;

/**
 * The payment side of a fee school (M31b): the fees and payments features on (both ship off), the simulated provider enabled for
 * the school's country (as an operator would), a bursar and a second finance manager, invoices written straight into the table, and
 * helpers to pay in the app and to record and verify cash.
 */
abstract class FeePaymentsTestSupport extends FeesTestSupport {

	@Autowired
	protected SimulatedPaymentProvider provider;

	@Autowired
	protected ControllableRateLimitStore rateLimits;

	@Autowired
	protected CacheManager cacheManager;

	@AfterEach
	void resetPaymentDoubles() {
		this.provider.reset();
		this.clock.reset();
		this.rateLimits.restore();
	}

	/** A fee school with payments on: {@code bursar} records, {@code manager} (and {@code manager2}) verify and void. */
	protected record Px(Fx fx, Persona bursar, Persona manager2, String currency) {

		UUID schoolId() {
			return this.fx.schoolId();
		}

		Persona manager() {
			return this.fx.manager();
		}

		String api() {
			return this.fx.api();
		}

	}

	protected Px payments(String label) {
		Fx f = fees(label);
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) values ('payments', 'SCHOOL', ?, true)",
				f.schoolId());
		this.cacheManager.getCache("school-configuration").clear();
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, f.schoolId());
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""", country);
		// the bursar is a staff member of the school, as the finance roles are given (a member without a permission gets 403)
		UUID bursarId = this.personas.newStaff(f.schoolId(), label + "-bursar", "SUPPORT_STAFF");
		this.personas.grant(bursarId, "SCHOOL_BURSAR", AccessScope.school(f.schoolId()));
		Persona bursar = this.personas.personaFor(label + "-bursar", bursarId);
		Persona manager2 = this.personas.withRole(label + "-manager2", "SCHOOL_FINANCE_MANAGER", AccessScope.school(f.schoolId()));
		String currency = this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code "
				+ "where s.id = ?", String.class, f.schoolId()).trim();
		return new Px(f, bursar, manager2, currency);
	}

	/** A person holding both finance roles (records, verifies and voids), as in a very small school. */
	protected Persona dual(Px p, String label) {
		Persona dual = this.personas.withRole(label, "SCHOOL_BURSAR", AccessScope.school(p.schoolId()));
		this.personas.grant(dual.userId(), "SCHOOL_FINANCE_MANAGER", AccessScope.school(p.schoolId()));
		return dual;
	}

	/** An ISSUED invoice of the student, due in two weeks; with instalments when amounts are given (they must add up). */
	protected UUID invoice(Px p, UUID student, long total, long... installments) {
		return invoiceDue(p, student, total, 14, installments);
	}

	protected UUID invoiceDue(Px p, UUID student, long total, int dueInDays, long... installments) {
		UUID id = Ids.newId();
		java.time.LocalDate today = today(p.fx());
		this.jdbc.update("""
				insert into invoices (id, school_id, invoice_number, student_id, currency_code, issue_date, due_date, subtotal_minor, total_minor,
				                      status, issued_at)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'ISSUED', now())""", id, p.schoolId(), "INV-T-" + id.toString().substring(24), student,
				p.currency(), java.sql.Date.valueOf(today), java.sql.Date.valueOf(today.plusDays(Math.max(dueInDays, 0))), total, total);
		for (int i = 0; i < installments.length; i++) {
			this.jdbc.update("""
					insert into invoice_installments (id, invoice_id, school_id, installment_no, due_date, amount_minor)
					values (?, ?, ?, ?, ?, ?)""", Ids.newId(), id, p.schoolId(), i + 1, java.sql.Date.valueOf(today.plusDays(Math.max(dueInDays, 0) + i)),
					installments[i]);
		}
		return id;
	}

	protected UUID installment(UUID invoice, int number) {
		return this.jdbc.queryForObject("select id from invoice_installments where invoice_id = ? and installment_no = ?", UUID.class, invoice,
				number);
	}

	// --- in-app payments ----------------------------------------------------------------------------

	protected JsonNode pay(Persona payer, String type, UUID payableId, int status) throws Exception {
		return call(HttpMethod.POST, "/api/v1/payments", payer,
				body("payableType", type, "payableId", payableId, "amountMinor", 1, "currencyCode", "USD"), status);
	}

	protected String reference(UUID paymentId) {
		return this.jdbc.queryForObject("select merchant_reference from payments where id = ?", String.class, paymentId);
	}

	protected JsonNode confirm(Persona payer, UUID paymentId) throws Exception {
		return call(HttpMethod.POST, "/api/v1/payments/" + paymentId + "/confirm", payer, null, 200);
	}

	/** Pays the payable in full through the simulated provider and waits for its receipt; answers the payment id. */
	protected UUID payAndSettle(Persona payer, String type, UUID payableId) throws Exception {
		UUID payment = id(pay(payer, type, payableId, 201));
		this.provider.succeed(reference(payment));
		confirm(payer, payment);
		awaitReceipt(payment);
		return payment;
	}

	protected UUID awaitReceipt(UUID paymentId) {
		await().atMost(Duration.ofSeconds(30)).until(() -> count("select count(*) from receipts where payment_id = ?", paymentId) == 1);
		return this.jdbc.queryForObject("select id from receipts where payment_id = ?", UUID.class, paymentId);
	}

	// --- manual payments ----------------------------------------------------------------------------

	protected JsonNode record(Px p, Persona as, UUID student, UUID invoice, long amount, Boolean allowCredit, int status) throws Exception {
		Map<String, Object> request = new java.util.LinkedHashMap<>(body("studentId", student, "method", "CASH", "amountMinor", amount,
				"receivedOn", today(p.fx()).toString()));
		if (invoice != null) {
			request.put("invoiceId", invoice);
		}
		if (allowCredit != null) {
			request.put("allowCredit", allowCredit);
		}
		return call(HttpMethod.POST, p.api() + "/manual-payments", as, request, status);
	}

	protected JsonNode verify(Px p, Persona as, UUID manualPayment, int status) throws Exception {
		return call(HttpMethod.POST, p.api() + "/manual-payments/" + manualPayment + "/verify", as, null, status);
	}

	protected JsonNode voidIt(Px p, Persona as, UUID manualPayment, String reason, int status) throws Exception {
		return call(HttpMethod.POST, p.api() + "/manual-payments/" + manualPayment + "/void", as, body("reasonCode", reason), status);
	}

	// --- reading the books --------------------------------------------------------------------------

	protected String invoiceStatus(UUID invoice) {
		return this.jdbc.queryForObject("select status from invoices where id = ?", String.class, invoice);
	}

	protected long paid(UUID invoice) {
		return this.jdbc.queryForObject("select amount_paid_minor from invoices where id = ?", Long.class, invoice);
	}

	protected long allocated(UUID invoice) {
		return this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from payment_allocations where invoice_id = ?", Long.class,
				invoice);
	}

	protected long creditOf(UUID student) {
		return this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from student_fee_credits where student_id = ?", Long.class,
				student);
	}

	protected int notices(UUID user, String type) {
		return count("select count(*) from notifications where user_id = ? and type_code = ?", user, type);
	}

	protected List<String> receiptNumbers(UUID school) {
		return new ArrayList<>(this.jdbc.queryForList("select receipt_no from receipts where school_id = ? order by receipt_seq", String.class,
				school));
	}

}
