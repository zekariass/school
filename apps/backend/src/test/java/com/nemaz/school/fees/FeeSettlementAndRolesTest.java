package com.nemaz.school.fees;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.fees.InvoiceSettlement.InstallmentFacts;
import com.nemaz.school.fees.InvoiceSettlement.InvoiceFacts;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The settlement seam the payment side will use (balances are set from totals, never by deltas) and the finance roles. */
@IntegrationTest
class FeeSettlementAndRolesTest extends FeesTestSupport {

	@Autowired
	private InvoiceSettlement settlement;

	private UUID invoiceWithPlan(Fx f) throws Exception {
		UUID tuition = item(f, "Tuition", "TUITION", 100_000);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID plan = id(call(HttpMethod.POST, f.api() + "/payment-plans", f.manager(), Map.of("name", "Halves", "installments",
				List.of(Map.of("shareBps", 5_000, "dueOffsetDays", 0), Map.of("shareBps", 5_000, "dueOffsetDays", 30))), 201));
		UUID abel = student(f, "Abel");
		call(HttpMethod.POST, f.api() + "/assignments", f.manager(), Map.of("studentId", abel, "feeStructureId", structure, "paymentPlanId", plan), 201);
		LocalDate today = today(f);
		activeSchedule(f, structure, "MONTHLY", 1, today);
		moveTo((today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1));
		assertThat(runSchedules(f)).isEqualTo(1);
		return this.jdbc.queryForObject("select id from invoices where student_id = ?", UUID.class, abel);
	}

	@Test
	void theBalanceIsSetFromTheAllocationTotalsNotMovedByDeltas() throws Exception {
		Fx f = fees("fees-settle");
		UUID invoice = invoiceWithPlan(f);
		InvoiceFacts facts = this.settlement.find(invoice).orElseThrow();
		assertThat(facts.totalMinor()).isEqualTo(100_000L);
		assertThat(facts.status()).isEqualTo("ISSUED");
		assertThat(facts.installments()).hasSize(2);
		UUID first = facts.installments().get(0).installmentId();
		UUID second = facts.installments().get(1).installmentId();
		// part paid: 30,000 on the first instalment
		InvoiceFacts part = this.settlement.settle(invoice, 30_000, Map.of(first, 30_000L));
		assertThat(part.status()).isEqualTo("PARTIALLY_PAID");
		assertThat(part.paidMinor()).isEqualTo(30_000L);
		assertThat(part.balanceMinor()).isEqualTo(70_000L);
		// the same totals again change nothing: it is a state, not a delta
		InvoiceFacts again = this.settlement.settle(invoice, 30_000, Map.of(first, 30_000L));
		assertThat(again.paidMinor()).isEqualTo(30_000L);
		assertThat(again.installments().get(0).paidMinor()).isEqualTo(30_000L);
		assertThat(again.installments().get(1).paidMinor()).isZero();
		// paid in full
		InvoiceFacts paid = this.settlement.settle(invoice, 100_000, Map.of(first, 50_000L, second, 50_000L));
		assertThat(paid.status()).isEqualTo("PAID");
		assertThat(paid.balanceMinor()).isZero();
		assertThat(get("/api/v1/me/fees/balances", guardianOf(invoice))).isEmpty();
		// a reversal is a smaller total: the invoice goes back
		InvoiceFacts reversed = this.settlement.settle(invoice, 50_000, Map.of(first, 50_000L));
		assertThat(reversed.status()).isEqualTo("PARTIALLY_PAID");
		assertThat(reversed.installments().get(1).paidMinor()).isZero();
		InvoiceFacts none = this.settlement.settle(invoice, 0, Map.of());
		assertThat(none.status()).isEqualTo("ISSUED");
		assertThat(none.paidMinor()).isZero();
		// totals that do not fit are refused and change nothing
		assertThatThrownBy(() -> this.settlement.settle(invoice, 100_001, Map.of())).isInstanceOf(ApiException.class)
			.hasMessageContaining("fee.settlement_invalid");
		assertThatThrownBy(() -> this.settlement.settle(invoice, -1, Map.of())).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> this.settlement.settle(invoice, 10, Map.of(first, 60_000L))).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> this.settlement.settle(invoice, 10, Map.of(UUID.randomUUID(), 5L))).isInstanceOf(ApiException.class);
		assertThat(this.settlement.find(invoice).orElseThrow().paidMinor()).isZero();
		assertThat(this.settlement.find(UUID.randomUUID())).isEmpty();
		// a settled-late invoice shows as overdue, and a cancelled one cannot take payments
		moveTo(LocalDate.ofInstant(this.clock.instant(), zoneOf(f.schoolId())).plusDays(60));
		assertThat(this.settlement.settle(invoice, 10_000, Map.of(first, 10_000L)).status()).isEqualTo("OVERDUE");
		this.jdbc.update("update invoices set status = 'CANCELLED', cancelled_at = now() where id = ?", invoice);
		assertThatThrownBy(() -> this.settlement.settle(invoice, 10_000, Map.of())).isInstanceOf(ApiException.class)
			.hasMessageContaining("fee.invoice_not_payable");
		InstallmentFacts unused = facts.installments().get(0);
		assertThat(unused.amountMinor()).isEqualTo(50_000L);
	}

	private Persona guardianOf(UUID invoice) {
		UUID student = this.jdbc.queryForObject("select student_id from invoices where id = ?", UUID.class, invoice);
		return guardian(student, "fees-settle-guardian");
	}

	@Test
	void theSchoolGivesTheFinanceRolesToItsOwnActiveStaffOnly() throws Exception {
		Fx f = fees("fees-roles");
		Fx other = fees("fees-roles-other");
		UUID bursarId = this.personas.newStaff(f.schoolId(), "fees-roles-bursar", "SUPPORT_STAFF");
		Persona bursar = this.personas.personaFor("fees-roles-bursar", bursarId);
		UUID teacherId = this.personas.newTeacher(f.schoolId(), "fees-roles-teacher");
		Persona teacher = this.personas.personaFor("fees-roles-teacher", teacherId);
		UUID outsider = this.personas.newStaff(other.schoolId(), "fees-roles-outsider", "SUPPORT_STAFF");
		Persona manage = this.personas.schoolAdmin(f.schoolId(), "fees-roles-staffadmin");
		String url = f.api() + "/roles";
		// the bursar has no fee permission before the role
		assertThat(statusOf(HttpMethod.GET, f.api() + "/invoices", bursar, null)).isEqualTo(403);
		JsonNode assigned = call(HttpMethod.POST, url, manage, Map.of("userId", bursarId, "role", "BURSAR"), 200);
		assertThat(assigned).hasSize(2); // the fixture's own finance manager and the bursar
		assertThat(assigned.get(1).get("role").asString()).isEqualTo("BURSAR");
		call(HttpMethod.POST, url, manage, Map.of("userId", bursarId, "role", "BURSAR"), 200);
		assertThat(get(url, manage)).hasSize(2);
		// the bursar reads fees and cannot manage them; the finance manager can
		assertThat(statusOf(HttpMethod.GET, f.api() + "/invoices", bursar, null)).isEqualTo(200);
		assertThat(statusOf(HttpMethod.POST, f.api() + "/items", bursar, Map.of("name", "x", "category", "TUITION", "amountMinor", 1))).isEqualTo(403);
		call(HttpMethod.POST, url, manage, Map.of("userId", bursarId, "role", "FINANCE_MANAGER"), 200);
		assertThat(statusOf(HttpMethod.POST, f.api() + "/items", bursar, Map.of("name", "x", "category", "TUITION", "amountMinor", 1))).isEqualTo(201);
		// who cannot be given a role, and who cannot give one
		assertThat(codeOf(HttpMethod.POST, url, manage, Map.of("userId", outsider, "role", "BURSAR"), 400)).isEqualTo("fee.role_staff_required");
		assertThat(codeOf(HttpMethod.POST, url, manage, Map.of("userId", UUID.randomUUID(), "role", "BURSAR"), 400)).isEqualTo("fee.role_staff_required");
		assertThat(statusOf(HttpMethod.POST, url, teacher, Map.of("userId", teacherId, "role", "BURSAR"))).isEqualTo(403);
		// an administrator who is also on the staff cannot give a finance role to themself
		this.jdbc.update("insert into school_staff (id, school_id, user_id, staff_type, status, started_on) "
				+ "values (?, ?, ?, 'SUPPORT_STAFF', 'ACTIVE', current_date)", UUID.randomUUID(), f.schoolId(), manage.userId());
		assertThat(codeOf(HttpMethod.POST, url, manage, Map.of("userId", manage.userId(), "role", "FINANCE_MANAGER"), 403))
			.isEqualTo("fee.role_self_assign");
		assertThat(statusOf(HttpMethod.POST, url, bursar, Map.of("userId", bursarId, "role", "BURSAR"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, url, other.admin(), Map.of("userId", bursarId, "role", "BURSAR"))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, url, other.admin(), null)).isEqualTo(404);
		// removal ends the access at once and is idempotent
		call(HttpMethod.DELETE, url + "/" + bursarId + "/BURSAR", manage, null, 200);
		call(HttpMethod.DELETE, url + "/" + bursarId + "/FINANCE_MANAGER", manage, null, 200);
		call(HttpMethod.DELETE, url + "/" + bursarId + "/FINANCE_MANAGER", manage, null, 200);
		assertThat(statusOf(HttpMethod.GET, f.api() + "/invoices", bursar, null)).isEqualTo(403);
		assertThat(get(url, manage)).hasSize(1);
		assertThat(count("select count(*) from audit_logs where school_id = ? and action in ('fees.role.assign', 'fees.role.remove')", f.schoolId()))
			.isEqualTo(4);
		// the roles only exist where the school has the feature
		setFeature(f.schoolId(), false);
		assertThat(codeOf(HttpMethod.POST, url, manage, Map.of("userId", bursarId, "role", "BURSAR"), 403)).isEqualTo("fee.feature_disabled");
	}

}
