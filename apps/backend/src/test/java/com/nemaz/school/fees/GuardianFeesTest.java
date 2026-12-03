package com.nemaz.school.fees;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** What a guardian sees of fees, and who sees nothing: restricted, revoked, unflagged, other families, students, teachers. */
@IntegrationTest
class GuardianFeesTest extends FeesTestSupport {

	private record World(Fx f, UUID abel, UUID bethlehem, Persona mother, UUID invoiceAbel, UUID invoiceBethlehem) {
	}

	private World world(String label) throws Exception {
		Fx f = fees(label);
		UUID tuition = item(f, "Tuition", "TUITION", 100_000);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID abel = student(f, "Abel");
		UUID bethlehem = student(f, "Bethlehem");
		assign(f, abel, structure);
		assign(f, bethlehem, structure);
		call(HttpMethod.POST, f.api() + "/discounts", f.manager(), Map.of("studentId", abel, "type", "PERCENT", "valueBps", 1_000, "reasonCode", "HARDSHIP",
				"validFrom", f.yearStart().toString()), 201);
		Persona mother = guardian(abel, label + "-mother");
		LocalDate today = today(f);
		activeSchedule(f, structure, "MONTHLY", 1, today);
		moveTo((today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1));
		assertThat(runSchedules(f)).isEqualTo(2);
		UUID a = this.jdbc.queryForObject("select id from invoices where student_id = ?", UUID.class, abel);
		UUID b = this.jdbc.queryForObject("select id from invoices where student_id = ?", UUID.class, bethlehem);
		return new World(f, abel, bethlehem, mother, a, b);
	}

	@Test
	void aGuardianSeesTheirOwnChildsInvoicesAndBalanceAndNothingAboutDiscountReasonsOrRuns() throws Exception {
		World w = world("fees-guardian");
		JsonNode balances = get("/api/v1/me/fees/balances", w.mother());
		assertThat(balances).hasSize(1);
		assertThat(balances.get(0).get("studentId").asString()).isEqualTo(w.abel().toString());
		assertThat(balances.get(0).get("outstandingMinor").asLong()).isEqualTo(90_000L);
		assertThat(balances.get(0).get("overdueMinor").asLong()).isZero();
		assertThat(balances.get(0).get("openInvoices").asInt()).isEqualTo(1);
		// the school has no online payments: nothing to offer, whatever the guardian's flag says (FeeOnlinePaymentTest: with them)
		assertThat(balances.get(0).get("canPay").asBoolean()).isFalse();
		JsonNode list = get("/api/v1/me/fees/invoices", w.mother());
		assertThat(list.get("items")).hasSize(1);
		assertThat(list.get("items").get(0).get("id").asString()).isEqualTo(w.invoiceAbel().toString());
		JsonNode invoice = get("/api/v1/me/fees/invoices/" + w.invoiceAbel(), w.mother());
		assertThat(invoice.get("totalMinor").asLong()).isEqualTo(90_000L);
		assertThat(invoice.get("discountMinor").asLong()).isEqualTo(10_000L);
		assertThat(invoice.get("balanceMinor").asLong()).isEqualTo(90_000L);
		assertThat(invoice.get("lines")).hasSize(1);
		// the discount is an amount; its reason and the run are nowhere in what a guardian reads
		String text = invoice.toString() + list + balances;
		assertThat(text).doesNotContain("HARDSHIP").doesNotContain("reason").doesNotContain("runId").doesNotContain("approvedBy");
		// not the other family's invoice: 404, the same as an unknown id
		assertThat(codeOf(HttpMethod.GET, "/api/v1/me/fees/invoices/" + w.invoiceBethlehem(), w.mother(), null, 404)).isEqualTo("fee.invoice_not_found");
		assertThat(codeOf(HttpMethod.GET, "/api/v1/me/fees/invoices/" + UUID.randomUUID(), w.mother(), null, 404)).isEqualTo("fee.invoice_not_found");
		assertThat(get("/api/v1/me/fees/invoices?studentId=" + w.bethlehem(), w.mother()).get("items")).isEmpty();
		// a guardian cannot reach the staff side of the school
		assertThat(statusOf(HttpMethod.GET, w.f().api() + "/invoices", w.mother(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, w.f().api() + "/invoices/" + w.invoiceAbel(), w.mother(), null)).isEqualTo(404);
	}

	@Test
	void nobodyWithoutAnActiveUnrestrictedLinkAndTheFlagSeesAnything() throws Exception {
		World w = world("fees-nobody");
		Persona restricted = this.personas.newUser("fees-restricted");
		this.personas.linkGuardian(w.abel(), restricted.userId(), "ACTIVE", true);
		Persona revoked = this.personas.newUser("fees-revoked");
		this.personas.linkGuardian(w.abel(), revoked.userId(), "REVOKED", false);
		Persona pending = this.personas.newUser("fees-pending");
		this.personas.linkGuardian(w.abel(), pending.userId(), "PENDING", false);
		Persona noFlag = this.personas.newUser("fees-noflag");
		UUID link = this.personas.linkGuardian(w.abel(), noFlag.userId(), "ACTIVE", false);
		this.jdbc.update("update student_guardians set can_view_fees = false where id = ?", link);
		Persona unrelated = this.personas.newUser("fees-unrelated");
		Persona otherFamily = guardian(w.bethlehem(), "fees-other-family");
		Persona student = this.personas.personaFor("abel", w.abel());
		UUID teacherId = this.personas.newTeacher(w.f().schoolId(), "fees-teacher");
		Persona teacher = this.personas.personaFor("fees-teacher", teacherId);
		for (Persona nobody : List.of(restricted, revoked, pending, noFlag, unrelated, student, teacher)) {
			assertThat(get("/api/v1/me/fees/balances", nobody)).as(nobody + " balances").isEmpty();
			assertThat(get("/api/v1/me/fees/invoices", nobody).get("items")).as(nobody + " invoices").isEmpty();
			assertThat(get("/api/v1/me/fees/invoices?studentId=" + w.abel(), nobody).get("items")).as(nobody + " one child").isEmpty();
			assertThat(statusOf(HttpMethod.GET, "/api/v1/me/fees/invoices/" + w.invoiceAbel(), nobody, null)).as(nobody + " invoice").isEqualTo(404);
		}
		// the other family sees only its own child
		assertThat(get("/api/v1/me/fees/invoices", otherFamily).get("items")).hasSize(1);
		assertThat(get("/api/v1/me/fees/invoices", otherFamily).get("items").get(0).get("studentId").asString()).isEqualTo(w.bethlehem().toString());
		// custody restriction set after the fact stops it at once; lifting the restriction brings it back
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).hasSize(1);
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", w.mother().userId());
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).isEmpty();
		assertThat(statusOf(HttpMethod.GET, "/api/v1/me/fees/invoices/" + w.invoiceAbel(), w.mother(), null)).isEqualTo(404);
		this.jdbc.update("update student_guardians set custody_restricted = false where guardian_id = ?", w.mother().userId());
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).hasSize(1);
		// can_pay_fees does not change what is seen
		this.jdbc.update("update student_guardians set can_pay_fees = false where guardian_id = ?", w.mother().userId());
		assertThat(get("/api/v1/me/fees/balances", w.mother()).get(0).get("canPay").asBoolean()).isFalse();
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).hasSize(1);
	}

	@Test
	void aSchoolWithoutTheFeatureShowsNothingToGuardiansAndDraftOrCancelledInvoicesAreHidden() throws Exception {
		World w = world("fees-hidden");
		UUID cancelled = this.jdbc.queryForObject("select id from invoices where id = ?", UUID.class, w.invoiceAbel());
		call(HttpMethod.POST, w.f().api() + "/invoices/" + cancelled + "/cancel", w.f().manager(), Map.of("reasonCode", "ERROR"), 200);
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).isEmpty();
		assertThat(get("/api/v1/me/fees/balances", w.mother())).isEmpty();
		assertThat(statusOf(HttpMethod.GET, "/api/v1/me/fees/invoices/" + cancelled, w.mother(), null)).isEqualTo(404);
		this.jdbc.update("update invoices set status = 'DRAFT', cancelled_at = null, cancelled_by = null, cancel_reason_code = null where id = ?", cancelled);
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).isEmpty();
		this.jdbc.update("update invoices set status = 'ISSUED' where id = ?", cancelled);
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).hasSize(1);
		setFeature(w.f().schoolId(), false);
		assertThat(get("/api/v1/me/fees/invoices", w.mother()).get("items")).isEmpty();
		assertThat(get("/api/v1/me/fees/balances", w.mother())).isEmpty();
		assertThat(statusOf(HttpMethod.GET, "/api/v1/me/fees/invoices/" + w.invoiceAbel(), w.mother(), null)).isEqualTo(404);
	}

	@Test
	void teachersAndStudentsAreRefusedEverywhereOnTheStaffSideAndAnotherSchoolSeesNothing() throws Exception {
		World w = world("fees-staffside");
		Fx other = fees("fees-staffside-other");
		UUID teacherId = this.personas.newTeacher(w.f().schoolId(), "fees-staffside-teacher");
		Persona teacher = this.personas.personaFor("t", teacherId);
		Persona student = this.personas.personaFor("abel", w.abel());
		for (String url : List.of("/invoices", "/invoices/" + w.invoiceAbel(), "/students/" + w.abel() + "/statement", "/runs", "/schedules",
				"/assignments", "/discounts", "/structures", "/items", "/payment-plans", "/roles")) {
			assertThat(statusOf(HttpMethod.GET, w.f().api() + url, teacher, null)).as("teacher " + url).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, w.f().api() + url, student, null)).as("student " + url).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, w.f().api() + url, other.admin(), null)).as("other school " + url).isEqualTo(404);
		}
		// the other school's own endpoint does not show this school's invoice or student either
		assertThat(statusOf(HttpMethod.GET, other.api() + "/invoices/" + w.invoiceAbel(), other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, other.api() + "/students/" + w.abel() + "/statement", other.admin(), null)).isEqualTo(404);
		assertThat(get(other.api() + "/invoices", other.admin()).get("items")).isEmpty();
		// the staff statement works for finance staff
		JsonNode statement = get(w.f().api() + "/students/" + w.abel() + "/statement", w.f().manager());
		assertThat(statement.get("totals").get("balanceMinor").asLong()).isEqualTo(90_000L);
		assertThat(statement.toString()).doesNotContain("HARDSHIP");
	}

}
