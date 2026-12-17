package com.nemaz.school.fees;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** M31d: every figure comes from the ledgers, a campus sees its own students only, exports are audited and limited. */
@IntegrationTest
class FeeReportsTest extends FeePaymentsTestSupport {

	// --- helpers --------------------------------------------------------------------------------------

	private UUID cash(Px p, UUID student, UUID invoice, long amount, LocalDate on) throws Exception {
		return id(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", student, "invoiceId", invoice,
				"method", "CASH", "amountMinor", amount, "receivedOn", on.toString(), "allowCredit", true), 201));
	}

	private UUID verifiedCash(Px p, UUID student, UUID invoice, long amount) throws Exception {
		UUID payment = cash(p, student, invoice, amount, today(p.fx()));
		verify(p, p.manager(), payment, 200);
		return payment;
	}

	private JsonNode report(Px p, Persona as, String path) throws Exception {
		return get(p.api() + "/reports" + path, as);
	}

	private String csv(Px p, Persona as, String path) throws Exception {
		var response = perform(HttpMethod.GET, p.api() + "/reports" + path, as, null).andReturn().getResponse();
		assertThat(response.getStatus()).as(path + " " + response.getContentAsString()).isEqualTo(200);
		assertThat(response.getContentType()).startsWith("text/csv");
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		assertThat(response.getHeader("Content-Disposition")).startsWith("attachment");
		return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
	}

	private static List<JsonNode> list(JsonNode node) {
		List<JsonNode> all = new ArrayList<>();
		node.forEach(all::add);
		return all;
	}

	private static List<String> values(JsonNode rows, String field) {
		return list(rows).stream().map((r) -> r.get(field).asString()).toList();
	}

	/** An invoice with one line per category (the amounts add up to its total). */
	private UUID itemised(Px p, UUID student, Map<String, Long> categories) throws Exception {
		long total = categories.values().stream().mapToLong(Long::longValue).sum();
		UUID invoice = invoice(p, student, total);
		for (Map.Entry<String, Long> line : categories.entrySet()) {
			UUID item = item(p.fx(), line.getKey() + " " + Ids.newId().toString().substring(24), line.getKey(), line.getValue());
			this.jdbc.update("""
					insert into invoice_lines (id, invoice_id, school_id, fee_item_id, description, quantity, unit_amount_minor, total_minor)
					values (?, ?, ?, ?, 'Line', 1, ?, ?)""", Ids.newId(), invoice, p.schoolId(), item, line.getValue(), line.getValue());
		}
		return invoice;
	}

	/** Moves an invoice's dates back so that it is {@code days} past due. */
	private void pastDue(Px p, UUID invoice, int days) {
		LocalDate due = today(p.fx()).minusDays(days);
		this.jdbc.update("update invoices set issue_date = ?, due_date = ? where id = ?", java.sql.Date.valueOf(due.minusDays(10)),
				java.sql.Date.valueOf(due), invoice);
	}

	private UUID campus(Px p, String name, UUID... students) {
		UUID campus = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name) values (?, ?, ?)", campus, p.schoolId(), name);
		for (UUID student : students) {
			this.jdbc.update("update school_students set campus_id = ? where school_id = ? and student_id = ?", campus, p.schoolId(), student);
		}
		return campus;
	}

	private Persona campusAdmin(Px p, UUID campus, String label) {
		return this.personas.withRole(label, "CAMPUS_ADMIN", AccessScope.campus(p.schoolId(), campus));
	}

	// --- cash book ------------------------------------------------------------------------------------

	@Test
	void theCashBookIsTheVerifiedCashPerRecorderAndDay() throws Exception {
		Px p = payments("rep-cash");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 50_000);
		LocalDate today = today(p.fx());
		LocalDate yesterday = today.minusDays(1);

		UUID first = cash(p, abel, invoice, 1_000, yesterday);
		verify(p, p.manager(), first, 200);
		verifiedCash(p, abel, invoice, 2_500);
		UUID voided = verifiedCash(p, abel, invoice, 700);
		voidIt(p, p.manager(), voided, "ERROR", 200);
		cash(p, abel, invoice, 9_999, today); // waits for a second person: not cash of the book
		UUID rejected = cash(p, abel, invoice, 8_888, today);
		call(HttpMethod.POST, p.api() + "/manual-payments/" + rejected + "/reject", p.manager(), body("reasonCode", "NOT_RECEIVED"), 200);
		// a cheque is money but not cash
		UUID cheque = id(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel, "invoiceId", invoice,
				"method", "CHEQUE", "amountMinor", 4_000, "receivedOn", today.toString(), "reference", "CHQ-1"), 201));
		verify(p, p.manager(), cheque, 200);

		JsonNode book = report(p, p.manager(), "/cash-book?from=" + yesterday + "&to=" + today);
		long verifiedCash = this.jdbc.queryForObject(
				"select sum(amount_minor) from manual_payments where school_id = ? and method = 'CASH' and status = 'VERIFIED'", Long.class,
				p.schoolId());
		assertThat(verifiedCash).isEqualTo(3_500L);
		JsonNode totals = book.get("totals").get(0);
		assertThat(totals.get("currencyCode").asString()).isEqualTo(p.currency());
		assertThat(totals.get("receivedMinor").asLong()).isEqualTo(verifiedCash);
		assertThat(totals.get("voidedMinor").asLong()).isEqualTo(700L);
		assertThat(list(book.get("days")).stream().mapToLong((d) -> d.get("receivedMinor").asLong()).sum()).isEqualTo(verifiedCash);
		assertThat(values(book.get("days"), "date")).containsExactly(yesterday.toString(), today.toString());
		assertThat(values(book.get("days"), "recorderId")).containsOnly(p.bursar().userId().toString());
		assertThat(list(book.get("items"))).hasSize(3);
		assertThat(values(book.get("items"), "status")).containsExactlyInAnyOrder("VERIFIED", "VERIFIED", "VOIDED");

		// the same day and the same money as the collection summary's cash
		JsonNode collections = report(p, p.manager(), "/collections?from=" + yesterday + "&to=" + today);
		assertThat(list(collections.get("rows")).stream()
			.filter((r) -> r.get("method").asString().equals("CASH"))
			.mapToLong((r) -> r.get("collectedMinor").asLong())
			.sum()).isEqualTo(verifiedCash);

		// the pages of the entries put together are the whole list
		JsonNode page = report(p, p.manager(), "/cash-book?from=" + yesterday + "&to=" + today + "&limit=2");
		assertThat(list(page.get("items"))).hasSize(2);
		JsonNode rest = report(p, p.manager(),
				"/cash-book?from=" + yesterday + "&to=" + today + "&limit=2&cursor=" + page.get("nextCursor").asString());
		assertThat(list(rest.get("items"))).hasSize(1);
		// another recorder: nothing
		assertThat(list(report(p, p.manager(), "/cash-book?recorderId=" + p.manager().userId()).get("items"))).isEmpty();
	}

	@Test
	void theCashBookNamesTheSessionAndShowsItsDifferenceOnlySchoolWide() throws Exception {
		Px p = payments("rep-session");
		UUID north = student(p.fx(), "Northstudent");
		UUID south = student(p.fx(), "Southstudent");
		UUID northCampus = campus(p, "North", north);
		campus(p, "South", south);
		Persona northAdmin = campusAdmin(p, northCampus, "rep-session-north");
		verifiedCash(p, north, invoice(p, north, 10_000), 100); // before any session
		UUID session = id(call(HttpMethod.POST, p.api() + "/cash-sessions", p.bursar(), body("openingFloatMinor", 0), 201));
		verifiedCash(p, north, invoice(p, north, 10_000), 1_000);
		verifiedCash(p, south, invoice(p, south, 10_000), 2_000);

		assertSession(p, p.manager(), "OPEN", null);
		JsonNode closed = call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/close", p.bursar(),
				body("countedMinor", 2_300, "differenceReasonCode", "MISSING_CASH"), 200);
		assertSession(p, p.manager(), "CLOSED", -700L);
		assertSession(p, northAdmin, "CLOSED", null);
		UUID count = id(closed.get("counts").get(0));
		call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/reject", p.manager(),
				body("countId", count, "reasonCode", "RECOUNT_NEEDED"), 200);
		assertSession(p, p.manager(), "REJECTED", null);
		JsonNode recounted = call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/close", p.bursar(),
				body("countedMinor", 2_900, "differenceReasonCode", "WRONG_CHANGE"), 200);
		call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/sign-off", p.manager(),
				body("countId", id(recounted.get("counts").get(1))), 200);
		assertSession(p, p.manager(), "SIGNED_OFF", -100L);
		assertSession(p, northAdmin, "SIGNED_OFF", null);

		String whole = csv(p, p.manager(), "/cash-book.csv");
		assertThat(whole).contains("Session difference").contains("Signed off").contains(session.toString()).contains("-1.00");
		String campus = csv(p, northAdmin, "/cash-book.csv");
		assertThat(campus).contains("Signed off").doesNotContain("Session difference").doesNotContain("-1.00");
	}

	/** The one entry outside a session has none; those inside carry the session, and the difference only when expected. */
	private void assertSession(Px p, Persona as, String status, Long difference) throws Exception {
		List<JsonNode> items = list(report(p, as, "/cash-book").get("items"));
		List<JsonNode> inside = items.stream().filter((e) -> e.hasNonNull("session")).toList();
		assertThat(inside).hasSize(items.size() - 1).isNotEmpty();
		for (JsonNode entry : inside) {
			JsonNode session = entry.get("session");
			assertThat(session.get("status").asString()).isEqualTo(status);
			assertThat(session.get("singlePerson").asBoolean()).isFalse();
			if (difference == null) {
				assertThat(session.hasNonNull("differenceMinor")).isFalse();
			}
			else {
				assertThat(session.get("differenceMinor").asLong()).isEqualTo(difference);
			}
		}
	}

	// --- receipts register ----------------------------------------------------------------------------

	@Test
	void theRegisterHoldsEveryNumberWithoutAGapVoidsIncluded() throws Exception {
		Px p = payments("rep-register");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 50_000);
		verifiedCash(p, abel, invoice, 100);
		UUID voided = verifiedCash(p, abel, invoice, 200);
		verifiedCash(p, abel, invoice, 300);
		voidIt(p, p.manager(), voided, "DUPLICATE", 200);

		JsonNode register = report(p, p.manager(), "/receipt-register");
		assertThat(register.get("receipts").asLong()).isEqualTo(3L);
		assertThat(register.get("voidedReceipts").asLong()).isEqualTo(1L);
		assertThat(register.get("missingNumbers").asLong()).isZero();
		assertThat(list(register.get("items")).stream().map((r) -> r.get("sequence").asLong()).toList()).containsExactly(1L, 2L, 3L);
		assertThat(values(register.get("items"), "number")).isEqualTo(receiptNumbers(p.schoolId()));
		assertThat(values(register.get("items"), "status")).containsExactly("ISSUED", "VOIDED", "ISSUED");
		assertThat(register.get("items").get(1).get("voidReasonCode").asString()).isEqualTo("DUPLICATE");
		JsonNode totals = register.get("totals").get(0);
		assertThat(totals.get("issuedMinor").asLong()).isEqualTo(400L);
		assertThat(totals.get("voidedMinor").asLong()).isEqualTo(200L);

		JsonNode first = report(p, p.manager(), "/receipt-register?limit=2");
		JsonNode second = report(p, p.manager(), "/receipt-register?limit=2&cursor=" + first.get("nextCursor").asString());
		assertThat(second.get("items").get(0).get("sequence").asLong()).isEqualTo(3L);
		assertThat(second.get("nextCursor") == null || second.get("nextCursor").isNull()).isTrue();

		String file = csv(p, p.manager(), "/receipt-register.csv?year=" + register.get("year").asInt());
		assertThat(file.lines().count()).isEqualTo(4);
		for (String number : receiptNumbers(p.schoolId())) {
			assertThat(file).contains(number);
		}
		assertThat(file).contains("Voided").contains("Recorded twice");
	}

	// --- arrears, collection, statement ---------------------------------------------------------------

	@Test
	void arrearsCollectionsAndTheStatementReadTheLedgers() throws Exception {
		Px p = payments("rep-ledger");
		UUID abel = student(p.fx(), "Abel");
		Map<String, Long> both = new LinkedHashMap<>();
		both.put("TUITION", 8_000L);
		both.put("TRANSPORT", 2_000L);
		UUID mixed = itemised(p, abel, both);
		UUID tuition = itemised(p, abel, Map.of("TUITION", 5_000L));
		UUID cancelled = invoice(p, abel, 7_000);
		this.jdbc.update("update invoices set status = 'CANCELLED', cancelled_at = now() where id = ?", cancelled);
		pastDue(p, mixed, 45);

		verifiedCash(p, abel, mixed, 4_000);
		cash(p, abel, tuition, 1_000, today(p.fx())); // pending: never counted
		UUID wrong = verifiedCash(p, abel, tuition, 600);
		voidIt(p, p.manager(), wrong, "ERROR", 200);
		verifiedCash(p, abel, tuition, 5_500); // 500 more than is open: kept as credit

		JsonNode arrears = report(p, p.manager(), "/arrears");
		assertThat(list(arrears.get("items"))).hasSize(1);
		JsonNode row = arrears.get("items").get(0);
		assertThat(row.get("invoiceId").asString()).isEqualTo(mixed.toString());
		assertThat(row.get("paidMinor").asLong()).isEqualTo(4_000L);
		assertThat(row.get("openMinor").asLong()).isEqualTo(6_000L);
		assertThat(row.get("daysOverdue").asInt()).isEqualTo(45);
		assertThat(row.get("bucket").asString()).isEqualTo("DAYS_31_60");
		JsonNode totals = arrears.get("totals").get(0);
		assertThat(totals.get("outstandingMinor").asLong()).isEqualTo(6_000L);
		assertThat(totals.get("days31To60Minor").asLong()).isEqualTo(6_000L);
		assertThat(totals.get("notDueMinor").asLong()).isZero();

		JsonNode collections = report(p, p.manager(), "/collections");
		JsonNode sum = collections.get("totals").get(0);
		assertThat(sum.get("collectedMinor").asLong()).isEqualTo(9_500L);
		assertThat(sum.get("keptAsCreditMinor").asLong()).isEqualTo(500L);
		assertThat(sum.get("voidedMinor").asLong()).isEqualTo(600L);
		Map<String, Long> byType = new LinkedHashMap<>();
		for (JsonNode r : list(collections.get("rows"))) {
			String key = r.get("keptAsCredit").asBoolean() ? "CREDIT"
					: String.join("+", list(r.get("feeCategories")).stream().map(JsonNode::asString).toList());
			byType.merge(key, r.get("collectedMinor").asLong(), Long::sum);
		}
		// an invoice that bills two fee types is shown as both together: its money is never split by a rule of the report
		assertThat(byType).containsOnly(Map.entry("TRANSPORT+TUITION", 4_000L), Map.entry("TUITION", 5_000L), Map.entry("CREDIT", 500L));

		JsonNode statement = report(p, p.manager(), "/students/" + abel + "/statement");
		JsonNode s = statement.get("totals").get(0);
		assertThat(s.get("invoicedMinor").asLong()).isEqualTo(15_000L);
		assertThat(s.get("paidMinor").asLong()).isEqualTo(9_000L);
		assertThat(s.get("outstandingMinor").asLong()).isEqualTo(6_000L);
		assertThat(s.get("overdueMinor").asLong()).isEqualTo(6_000L);
		assertThat(s.get("receivedMinor").asLong()).isEqualTo(9_500L);
		assertThat(s.get("creditMinor").asLong()).isEqualTo(500L);
		assertThat(list(statement.get("invoices"))).hasSize(3);
		assertThat(list(statement.get("movements"))).hasSize(3);
		assertThat(list(statement.get("movements")).stream().filter((m) -> m.get("voided").asBoolean()).count()).isEqualTo(1L);

		String file = csv(p, p.manager(), "/arrears.csv");
		assertThat(file).startsWith("﻿Student,Invoice").contains("100.00,40.00,60.00,45,31 to 60 days");
		assertThat(csv(p, p.manager(), "/collections.csv")).contains("Transport + Tuition").contains("Kept as credit");
		assertThat(csv(p, p.manager(), "/students/" + abel + "/statement.csv")).contains("Cancelled").contains("Voided");

		assertThat(codeOf(HttpMethod.GET, p.api() + "/reports/collections?from=2026-02-01&to=2026-01-01", p.manager(), null, 400))
			.isEqualTo("fee.report_range_invalid");
		assertThat(codeOf(HttpMethod.GET, p.api() + "/reports/cash-book?from=2024-01-01&to=2026-01-01", p.manager(), null, 400))
			.isEqualTo("fee.report_range_invalid");
	}

	@Test
	void creditUsedAndReturnedIsNotCollectedTwiceAndCashGivenBackShows() throws Exception {
		Px p = payments("rep-credit");
		UUID abel = student(p.fx(), "Abel");
		UUID first = invoice(p, abel, 1_000);
		verifiedCash(p, abel, first, 4_000); // 3,000 kept as credit
		UUID later = invoice(p, abel, 2_000);
		UUID use = id(call(HttpMethod.POST, p.api() + "/credit-applications", p.bursar(),
				body("studentId", abel, "invoiceId", later, "amountMinor", 2_000), 201));
		call(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/approve", p.manager(), null, 200);
		UUID back = id(call(HttpMethod.POST, p.api() + "/credit-returns", p.bursar(),
				body("studentId", abel, "method", "CASH", "amountMinor", 800, "returnedOn", today(p.fx()).toString()), 201));
		call(HttpMethod.POST, p.api() + "/credit-returns/" + back + "/verify", p.manager(), null, 200);

		JsonNode totals = report(p, p.manager(), "/collections").get("totals").get(0);
		assertThat(totals.get("collectedMinor").asLong()).isEqualTo(4_000L);
		assertThat(totals.get("returnedMinor").asLong()).isEqualTo(800L);
		JsonNode cashBook = report(p, p.manager(), "/cash-book").get("totals").get(0);
		assertThat(cashBook.get("receivedMinor").asLong()).isEqualTo(4_000L);
		assertThat(cashBook.get("returnedMinor").asLong()).isEqualTo(800L);
		JsonNode statement = report(p, p.manager(), "/students/" + abel + "/statement");
		assertThat(statement.get("totals").get(0).get("creditMinor").asLong()).isEqualTo(200L);
		assertThat(statement.get("totals").get(0).get("outstandingMinor").asLong()).isZero();
		assertThat(values(statement.get("movements"), "kind")).containsExactlyInAnyOrder("PAYMENT", "CREDIT_USED", "CREDIT_RETURNED");
		assertThat(list(report(p, p.manager(), "/arrears").get("items"))).isEmpty();
	}

	// --- campus ---------------------------------------------------------------------------------------

	@Test
	void aCampusAdministratorSeesOnlyTheStudentsOfTheirCampus() throws Exception {
		Px p = payments("rep-campus");
		UUID north = student(p.fx(), "Northstudent");
		UUID south = student(p.fx(), "Southstudent");
		UUID nowhere = student(p.fx(), "Nowherestudent");
		UUID northCampus = campus(p, "North", north);
		campus(p, "South", south);
		Persona northAdmin = campusAdmin(p, northCampus, "rep-campus-north");
		for (UUID student : List.of(north, south, nowhere)) {
			verifiedCash(p, student, invoice(p, student, 10_000), 1_000);
		}

		JsonNode access = report(p, northAdmin, "");
		assertThat(access.get("scope").asString()).isEqualTo("CAMPUS");
		assertThat(values(access.get("campuses"), "name")).containsExactly("North");
		assertThat(report(p, p.manager(), "").get("scope").asString()).isEqualTo("SCHOOL");

		JsonNode arrears = report(p, northAdmin, "/arrears");
		assertThat(values(arrears.get("items"), "studentId")).containsExactly(north.toString());
		assertThat(arrears.get("totals").get(0).get("outstandingMinor").asLong()).isEqualTo(9_000L);
		assertThat(report(p, northAdmin, "/collections").get("totals").get(0).get("collectedMinor").asLong()).isEqualTo(1_000L);
		JsonNode book = report(p, northAdmin, "/cash-book");
		assertThat(values(book.get("items"), "studentId")).containsExactly(north.toString());
		assertThat(book.get("totals").get(0).get("receivedMinor").asLong()).isEqualTo(1_000L);
		assertThat(book.get("days").get(0).get("receivedMinor").asLong()).isEqualTo(1_000L);
		JsonNode register = report(p, northAdmin, "/receipt-register");
		assertThat(values(register.get("items"), "studentId")).containsExactly(north.toString());
		assertThat(register.get("receipts").asLong()).isEqualTo(1L);
		assertThat(register.get("missingNumbers") == null || register.get("missingNumbers").isNull()).isTrue();
		// the school's counter has also run in an earlier year: the school sees that year, a campus only its own receipts' years
		this.jdbc.update("insert into receipt_sequences (school_id, receipt_year, last_no) values (?, 2019, 1)", p.schoolId());
		assertThat(list(report(p, p.manager(), "/receipt-register").get("years")).stream().map(JsonNode::asInt).toList()).contains(2019);
		assertThat(list(report(p, northAdmin, "/receipt-register").get("years")).stream().map(JsonNode::asInt).toList()).doesNotContain(2019);
		report(p, northAdmin, "/students/" + north + "/statement");
		for (UUID other : List.of(south, nowhere)) {
			for (String file : List.of("/statement", "/statement.csv")) {
				assertThat(codeOf(HttpMethod.GET, p.api() + "/reports/students/" + other + file, northAdmin, null, 404))
					.isEqualTo("fee.student_not_found");
			}
		}
		for (String export : List.of("/arrears.csv", "/collections.csv", "/cash-book.csv", "/receipt-register.csv")) {
			assertThat(csv(p, northAdmin, export)).doesNotContain("Southstudent").doesNotContain("Nowherestudent");
		}
		// the report permission at a campus opens no other fee endpoint
		assertThat(statusOf(HttpMethod.GET, p.api() + "/invoices", northAdmin, null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, p.api() + "/receipts", northAdmin, null)).isEqualTo(403);

		// a campus administrator of another school sees nothing of this one
		Px other = payments("rep-campus-other");
		Persona foreign = campusAdmin(other, campus(other, "North"), "rep-campus-foreign");
		assertThat(statusOf(HttpMethod.GET, p.api() + "/reports/arrears", foreign, null)).isEqualTo(404);
	}

	// --- who may, and the exports ---------------------------------------------------------------------

	@Test
	void teachersBursarsFamiliesAndOtherSchoolsGetNoReport() throws Exception {
		Px p = payments("rep-who");
		UUID abel = student(p.fx(), "Abel");
		invoice(p, abel, 10_000);
		Persona teacher = this.personas.personaFor("rep-who-teacher", this.personas.newStaff(p.schoolId(), "rep-who-teacher", "TEACHER"));
		Persona mother = guardian(abel, "rep-who-mother");
		Persona child = this.personas.personaFor("rep-who-student", abel);
		Px other = payments("rep-who-other");
		List<String> paths = List.of("", "/arrears", "/arrears.csv", "/collections", "/collections.csv", "/cash-book", "/cash-book.csv",
				"/receipt-register", "/receipt-register.csv", "/students/" + abel + "/statement", "/students/" + abel + "/statement.csv");
		for (String path : paths) {
			String url = p.api() + "/reports" + path;
			assertThat(statusOf(HttpMethod.GET, url, teacher, null)).as("teacher " + path).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, url, p.bursar(), null)).as("bursar " + path).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, url, child, null)).as("student " + path).isIn(403, 404);
			assertThat(statusOf(HttpMethod.GET, url, mother, null)).as("guardian " + path).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, url, other.manager(), null)).as("other school " + path).isEqualTo(404);
			assertThat(statusOf(HttpMethod.GET, url, p.fx().admin(), null)).as("administrator " + path).isEqualTo(200);
		}
		// a student of another school is not this school's
		UUID stranger = student(other.fx(), "Stranger");
		assertThat(codeOf(HttpMethod.GET, p.api() + "/reports/students/" + stranger + "/statement", p.manager(), null, 404))
			.isEqualTo("fee.student_not_found");
		setFeature(p.schoolId(), false);
		assertThat(codeOf(HttpMethod.GET, p.api() + "/reports/arrears", p.manager(), null, 403)).isEqualTo("fee.feature_disabled");
	}

	@Test
	void exportsNeutralizeFormulasAreAuditedAndRateLimited() throws Exception {
		Px p = payments("rep-export");
		UUID evil = student(p.fx(), "=HYPERLINK(\"http://x.example\")");
		UUID invoice = invoice(p, evil, 987_654);
		verifiedCash(p, evil, invoice, 1_234);
		Persona manager = p.manager();

		for (String export : List.of("/arrears.csv", "/cash-book.csv", "/receipt-register.csv", "/students/" + evil + "/statement.csv")) {
			assertThat(csv(p, manager, export)).as(export).contains("'=HYPERLINK").doesNotContain(",=HYPERLINK").doesNotContain("\"=HYPERLINK");
		}
		csv(p, manager, "/collections.csv");
		List<String> audited = this.jdbc.queryForList("select metadata ->> 'report' from audit_logs where school_id = ? and action = "
				+ "'fees.report.export' order by 1", String.class, p.schoolId());
		assertThat(audited).containsExactly("arrears", "cash-book", "collections", "receipt-register", "student-statement");
		String metadata = String.join(" ", this.jdbc.queryForList("select metadata::text from audit_logs where school_id = ? and action = "
				+ "'fees.report.export'", String.class, p.schoolId()));
		assertThat(metadata).doesNotContain("HYPERLINK").doesNotContain("987654").doesNotContain("1234");

		// ten exports in ten minutes, then 429; reading on screen goes on
		for (int i = 0; i < 5; i++) {
			csv(p, manager, "/arrears.csv");
		}
		assertThat(codeOf(HttpMethod.GET, p.api() + "/reports/arrears.csv", manager, null, 429)).isEqualTo("fee.rate_limited");
		report(p, manager, "/arrears");
		// and without the counter store nothing is exported
		this.rateLimits.set(ControllableRateLimitStore.State.DOWN);
		try {
			assertThat(statusOf(HttpMethod.GET, p.api() + "/reports/arrears.csv", p.fx().admin(), null)).isEqualTo(503);
		}
		finally {
			this.rateLimits.restore();
		}
	}

}
