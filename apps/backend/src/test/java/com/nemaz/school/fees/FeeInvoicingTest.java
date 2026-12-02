package com.nemaz.school.fees;

import java.time.LocalDate;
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
import com.nemaz.school.fees.application.FeeModels.RunStatus;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Automatic invoicing: the job {@code fees.schedule-run} bills the period of an active schedule once per student whatever happens
 * (a rerun, two instances at once, a run that stopped halfway), with the right lines, discounts, instalments and exceptions.
 */
@IntegrationTest
class FeeInvoicingTest extends FeesTestSupport {

	private static final long TUITION = 100_000;

	private static final long TRANSPORT = 20_000;

	private static final long REGISTRATION = 50_000;

	/** A school with an ACTIVE structure (monthly tuition and optional transport, yearly registration) and an ACTIVE monthly schedule. */
	private record Scene(Fx f, UUID structure, UUID schedule, UUID tuition, UUID transport, UUID registration, List<UUID> students,
			LocalDate issueDate) {
	}

	private Scene monthly(String label, int students) throws Exception {
		Fx f = fees(label);
		UUID tuition = item(f, "Tuition", "TUITION", TUITION);
		UUID transport = item(f, "Transport", "TRANSPORT", TRANSPORT);
		UUID registration = item(f, "Registration", "REGISTRATION", REGISTRATION);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false), line(transport, "MONTHLY", true),
				line(registration, "YEARLY", false)));
		List<UUID> ids = new ArrayList<>();
		for (int i = 0; i < students; i++) {
			UUID s = student(f, "Student" + i);
			assign(f, s, structure);
			ids.add(s);
		}
		LocalDate today = today(f);
		UUID schedule = activeSchedule(f, structure, "MONTHLY", 1, today);
		LocalDate issue = (today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1);
		return new Scene(f, structure, schedule, tuition, transport, registration, ids, issue);
	}

	@Test
	void theJobBillsAnActiveSchedulesPeriodOncePerStudentAndARerunCreatesNothing() throws Exception {
		Scene s = monthly("fees-job", 5);
		Fx f = s.f();
		JsonNode schedule = get(f.api() + "/schedules/" + s.schedule(), f.admin());
		assertThat(schedule.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(schedule.get("nextRunOn").asString()).isEqualTo(s.issueDate().toString());
		// nothing is due before the day
		if (s.issueDate().isAfter(today(f))) {
			assertThat(runSchedules(f)).isZero();
			assertThat(invoices(f.schoolId())).isZero();
		}
		moveTo(s.issueDate());
		// the real job (it works on every school of the shared database): this school's invoices appear
		this.maintenance.runSchedules();
		assertThat(invoices(f.schoolId())).isEqualTo(5);
		// the monthly period bills the monthly item only: not the yearly registration, not the optional transport nobody took
		assertThat(count("select count(*) from invoice_lines where school_id = ?", f.schoolId())).isEqualTo(5);
		assertThat(count("select count(*) from invoices where school_id = ? and total_minor = ? and status = 'ISSUED' and run_id is not null",
				f.schoolId(), TUITION)).isEqualTo(5);
		assertThat(this.jdbc.queryForObject("select distinct billing_key from invoices where school_id = ?", String.class, f.schoolId()))
			.isEqualTo("MONTH|" + java.time.YearMonth.from(s.issueDate()));
		// numbers are per school and year
		List<String> numbers = this.jdbc.queryForList("select invoice_number from invoices where school_id = ? order by invoice_number", String.class,
				f.schoolId());
		assertThat(numbers).hasSize(5).doesNotHaveDuplicates();
		assertThat(numbers.getFirst()).isEqualTo("INV-" + s.issueDate().getYear() + "-000001");
		// the run is recorded and the schedule moved on
		JsonNode runs = get(f.api() + "/runs?trigger=SCHEDULE", f.admin());
		assertThat(runs.get("items")).hasSize(1);
		JsonNode run = runs.get("items").get(0);
		assertThat(run.get("status").asString()).isEqualTo("DONE");
		assertThat(run.get("invoicesCreated").asInt()).isEqualTo(5);
		assertThat(run.get("studentsConsidered").asInt()).isEqualTo(5);
		assertThat(run.get("billingCycle").asString()).isEqualTo("MONTHLY");
		assertThat(run.has("approvedBy")).isFalse();
		assertThat(get(f.api() + "/schedules/" + s.schedule(), f.admin()).get("nextRunOn").asString())
			.isEqualTo(s.issueDate().plusMonths(1).toString());
		// reruns, the same day and later the same day, create nothing
		assertThat(runSchedules(f)).isZero();
		assertThat(runSchedules(f)).isZero();
		assertThat(invoices(f.schoolId())).isEqualTo(5);
		assertThat(count("select count(*) from invoice_runs where school_id = ?", f.schoolId())).isEqualTo(1);
		// even a run claimed again by hand (a lost lock, a retry) bills nobody twice
		UUID runId = UUID.fromString(run.get("id").asString());
		this.jdbc.update("update invoice_runs set status = 'QUEUED', finished_at = null where id = ?", runId);
		assertThat(this.runs.execute(runId).status()).isEqualTo(RunStatus.DONE);
		assertThat(invoices(f.schoolId())).isEqualTo(5);
		assertThat(count("select count(distinct student_id) from invoices where school_id = ?", f.schoolId())).isEqualTo(5);
		// the invoice list and one invoice, as finance staff see them
		JsonNode list = get(f.api() + "/invoices?runId=" + runId, f.manager());
		assertThat(list.get("items")).hasSize(5);
		UUID first = UUID.fromString(list.get("items").get(0).get("id").asString());
		JsonNode invoice = get(f.api() + "/invoices/" + first, f.manager());
		assertThat(invoice.get("lines")).hasSize(1);
		assertThat(invoice.get("totalMinor").asLong()).isEqualTo(TUITION);
		assertThat(invoice.get("balanceMinor").asLong()).isEqualTo(TUITION);
		assertThat(invoice.get("lines").get(0).get("description").asString()).isEqualTo("Tuition");
	}

	@Test
	void twoInstancesAtOnceNeverBillAStudentTwice() throws Exception {
		Scene s = monthly("fees-parallel", 40);
		Fx f = s.f();
		moveTo(s.issueDate());
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				Callable<Integer> job = () -> {
					start.await();
					return this.maintenance.runSchedules();
				};
				results.add(pool.submit(job));
			}
			start.countDown();
			int created = 0;
			for (Future<Integer> r : results) {
				created += r.get();
			}
			assertThat(created).isGreaterThanOrEqualTo(40);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(invoices(f.schoolId())).isEqualTo(40);
		assertThat(count("select count(distinct student_id) from invoices where school_id = ?", f.schoolId())).isEqualTo(40);
		assertThat(count("select count(distinct invoice_number) from invoices where school_id = ?", f.schoolId())).isEqualTo(40);
		assertThat(count("select count(*) from invoice_runs where school_id = ? and not dry_run", f.schoolId())).isEqualTo(1);
		// the same run executed by several instances at the same moment: one claims it, the others leave it alone, nothing is doubled
		UUID runId = this.jdbc.queryForObject("select id from invoice_runs where school_id = ?", UUID.class, f.schoolId());
		this.jdbc.update("update invoice_runs set status = 'FAILED' where id = ?", runId);
		this.jdbc.update("delete from invoices where run_id = ? and id in (select id from invoices where run_id = ? order by id limit 10)", runId, runId);
		ExecutorService racers = Executors.newFixedThreadPool(4);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<RunStatus>> out = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				out.add(racers.submit(() -> {
					go.await();
					return this.runs.execute(runId).status();
				}));
			}
			go.countDown();
			for (Future<RunStatus> r : out) {
				r.get();
			}
		}
		finally {
			racers.shutdownNow();
		}
		assertThat(invoices(f.schoolId())).isEqualTo(40);
		assertThat(count("select count(distinct student_id) from invoices where school_id = ?", f.schoolId())).isEqualTo(40);
	}

	@Test
	void aRunThatStoppedHalfwayIsResumedAndBillsOnlyTheRest() throws Exception {
		Scene s = monthly("fees-resume", 12);
		Fx f = s.f();
		moveTo(s.issueDate());
		assertThat(runSchedules(f)).isEqualTo(12);
		UUID runId = this.jdbc.queryForObject("select id from invoice_runs where school_id = ?", UUID.class, f.schoolId());
		// the instance died after 7 invoices: the run is RUNNING with a lease that has run out
		this.jdbc.update("delete from invoices where run_id = ? and id in (select id from invoices where run_id = ? order by id limit 5)", runId, runId);
		this.jdbc.update("update invoice_runs set status = 'RUNNING', lease_until = now() - interval '1 minute', finished_at = null where id = ?", runId);
		assertThat(invoices(f.schoolId())).isEqualTo(7);
		assertThat(this.runs.execute(runId).created()).isEqualTo(12);
		assertThat(invoices(f.schoolId())).isEqualTo(12);
		assertThat(count("select count(distinct student_id) from invoices where school_id = ?", f.schoolId())).isEqualTo(12);
		// a run whose lease is still valid is another instance's: left alone
		this.jdbc.update("update invoice_runs set status = 'RUNNING', lease_until = now() + interval '400 days' where id = ?", runId);
		this.jdbc.update("delete from invoices where run_id = ? and id in (select id from invoices where run_id = ? order by id limit 3)", runId, runId);
		assertThat(this.runs.execute(runId).status()).isEqualTo(RunStatus.RUNNING);
		assertThat(invoices(f.schoolId())).isEqualTo(9);
	}

	@Test
	void discountsInstalmentsAndOptionalItemsShapeTheInvoice() throws Exception {
		Fx f = fees("fees-shape");
		UUID tuition = item(f, "Tuition", "TUITION", TUITION);
		UUID transport = item(f, "Transport", "TRANSPORT", TRANSPORT);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false), line(transport, "MONTHLY", true)));
		UUID plain = student(f, "Plain");
		UUID percent = student(f, "Percent");
		UUID fixed = student(f, "Fixed");
		UUID full = student(f, "Full");
		UUID planned = student(f, "Planned");
		UUID bus = student(f, "Bus");
		UUID endedDiscount = student(f, "EndedDiscount");
		UUID plan = id(call(HttpMethod.POST, f.api() + "/payment-plans", f.manager(), Map.of("name", "Thirds", "installments",
				List.of(Map.of("shareBps", 3_333, "dueOffsetDays", 0), Map.of("shareBps", 3_333, "dueOffsetDays", 30),
						Map.of("shareBps", 3_334, "dueOffsetDays", 60))), 201));
		for (UUID st : List.of(plain, percent, fixed, full, bus, endedDiscount)) {
			assign(f, st, structure);
		}
		JsonNode plannedAssignment = call(HttpMethod.POST, f.api() + "/assignments", f.manager(),
				Map.of("studentId", planned, "feeStructureId", structure, "paymentPlanId", plan), 201);
		assertThat(plannedAssignment.get("paymentPlanId").asString()).isEqualTo(plan.toString());
		// transport for one student
		JsonNode structureView = get(f.api() + "/structures/" + structure, f.admin());
		UUID transportLine = null;
		for (JsonNode l : structureView.get("items")) {
			if (l.get("optional").asBoolean()) {
				transportLine = UUID.fromString(l.get("id").asString());
			}
		}
		UUID busAssignment = UUID.fromString(get(f.api() + "/assignments?studentId=" + bus, f.admin()).get("items").get(0).get("id").asString());
		call(HttpMethod.PUT, f.api() + "/assignments/" + busAssignment + "/optional-items", f.manager(), Map.of("optionalItemIds", List.of(transportLine)), 200);
		// discounts: 10% of tuition, a fixed amount, a full scholarship (nothing left to bill), one that has ended
		call(HttpMethod.POST, f.api() + "/discounts", f.manager(), Map.of("studentId", percent, "feeItemId", tuition, "type", "PERCENT", "valueBps", 1_000,
				"reasonCode", "SIBLING", "validFrom", f.yearStart().toString()), 201);
		call(HttpMethod.POST, f.api() + "/discounts", f.manager(), Map.of("studentId", fixed, "type", "FIXED", "amountMinor", 30_000,
				"reasonCode", "HARDSHIP", "validFrom", f.yearStart().toString()), 201);
		call(HttpMethod.POST, f.api() + "/discounts", f.manager(), Map.of("studentId", full, "type", "PERCENT", "valueBps", 10_000,
				"reasonCode", "SCHOLARSHIP", "validFrom", f.yearStart().toString()), 201);
		UUID gone = id(call(HttpMethod.POST, f.api() + "/discounts", f.manager(), Map.of("studentId", endedDiscount, "type", "PERCENT", "valueBps", 5_000,
				"reasonCode", "STAFF_CHILD", "validFrom", f.yearStart().toString()), 201));
		call(HttpMethod.POST, f.api() + "/discounts/" + gone + "/end", f.manager(), null, 200);
		LocalDate today = today(f);
		UUID schedule = activeSchedule(f, structure, "MONTHLY", 1, today);
		LocalDate issue = (today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1);
		moveTo(issue);
		assertThat(schedule).isNotNull();
		// 7 students, one of them (a full scholarship) has nothing to pay and gets no invoice
		assertThat(runSchedules(f)).isEqualTo(6);
		assertThat(totalOf(plain)).isEqualTo(TUITION);
		assertThat(totalOf(percent)).isEqualTo(TUITION - 10_000);
		assertThat(totalOf(fixed)).isEqualTo(TUITION - 30_000);
		assertThat(totalOf(endedDiscount)).isEqualTo(TUITION);
		assertThat(totalOf(bus)).isEqualTo(TUITION + TRANSPORT);
		assertThat(count("select count(*) from invoices where student_id = ?", full)).isZero();
		JsonNode run = get(f.api() + "/runs?trigger=SCHEDULE", f.admin()).get("items").get(0);
		assertThat(run.get("studentsConsidered").asInt()).isEqualTo(7);
		assertThat(run.get("invoicesCreated").asInt()).isEqualTo(6);
		assertThat(run.get("invoicesSkipped").asInt()).isEqualTo(1);
		// the discount shows as an amount on the line, and the invoice equals subtotal less discount
		Map<String, Object> percentInvoice = this.jdbc.queryForMap("select subtotal_minor, discount_minor, total_minor from invoices where student_id = ?", percent);
		assertThat(percentInvoice).containsEntry("subtotal_minor", TUITION).containsEntry("discount_minor", 10_000L).containsEntry("total_minor", TUITION - 10_000);
		// instalments add up to the total exactly, the remainder on the last, the due date is the last instalment's
		List<Map<String, Object>> instalments = this.jdbc.queryForList("""
				select ii.installment_no, ii.amount_minor, ii.due_date from invoice_installments ii join invoices i on i.id = ii.invoice_id
				where i.student_id = ? order by ii.installment_no""", planned);
		assertThat(instalments).hasSize(3);
		assertThat(instalments.stream().mapToLong((m) -> (Long) m.get("amount_minor")).sum()).isEqualTo(TUITION);
		assertThat(instalments.get(0).get("amount_minor")).isEqualTo(33_330L);
		assertThat(instalments.get(2).get("amount_minor")).isEqualTo(33_340L);
		assertThat(this.jdbc.queryForObject("select due_date from invoices where student_id = ?", java.sql.Date.class, planned).toLocalDate())
			.isEqualTo(issue.plusDays(60));
		// a plain invoice is due after the schedule's days to pay, and has no instalments
		assertThat(this.jdbc.queryForObject("select due_date from invoices where student_id = ?", java.sql.Date.class, plain).toLocalDate())
			.isEqualTo(issue.plusDays(10));
		assertThat(count("select count(*) from invoice_installments ii join invoices i on i.id = ii.invoice_id where i.student_id = ?", plain)).isZero();
	}

	private long totalOf(UUID student) {
		return this.jdbc.queryForObject("select total_minor from invoices where student_id = ?", Long.class, student);
	}

	@Test
	void onlyActiveAssignmentsOfActiveStudentsAreBilledAndOldInvoicesKeepTheirAmounts() throws Exception {
		Fx f = fees("fees-who");
		UUID tuition = item(f, "Tuition", "TUITION", TUITION);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID active = student(f, "Active");
		UUID ended = student(f, "Ended");
		UUID later = student(f, "Later");
		UUID left = student(f, "Left");
		assign(f, active, structure);
		UUID endedAssignment = id(assign(f, ended, structure));
		call(HttpMethod.POST, f.api() + "/assignments/" + endedAssignment + "/end", f.manager(), null, 200);
		LocalDate today = today(f);
		LocalDate issue = (today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1);
		call(HttpMethod.POST, f.api() + "/assignments", f.manager(),
				Map.of("studentId", later, "feeStructureId", structure, "effectiveOn", issue.plusDays(1).toString()), 201);
		assign(f, left, structure);
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where student_id = ?", left);
		activeSchedule(f, structure, "MONTHLY", 1, today);
		moveTo(issue);
		assertThat(runSchedules(f)).isEqualTo(1);
		assertThat(this.jdbc.queryForList("select student_id from invoices where school_id = ?", UUID.class, f.schoolId())).containsExactly(active);
		// the price rises: the invoice already issued keeps its amount, the next month's uses the new one
		call(HttpMethod.PATCH, f.api() + "/items/" + tuition, f.manager(), Map.of("amountMinor", 150_000), 200);
		assertThat(totalOf(active)).isEqualTo(TUITION);
		moveTo(issue.plusMonths(1));
		assertThat(runSchedules(f)).isEqualTo(2);
		assertThat(this.jdbc.queryForList("select total_minor from invoices where student_id = ? order by issue_date", Long.class, active))
			.containsExactly(TUITION, 150_000L);
		assertThat(totalOf(later)).isEqualTo(150_000L);
		assertThat(count("select count(*) from invoices where school_id = ?", f.schoolId())).isEqualTo(3);
	}

	@Test
	void aDryRunCountsWhatWouldHappenWritesNoInvoiceAndListsTheStudentsWithoutAnAssignment() throws Exception {
		Fx f = fees("fees-dry");
		UUID tuition = item(f, "Tuition", "TUITION", TUITION);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID a = student(f, "Abel");
		UUID b = student(f, "Bethlehem");
		UUID unassigned = student(f, "Unassigned");
		assign(f, a, structure);
		assign(f, b, structure);
		LocalDate today = today(f);
		JsonNode dry = call(HttpMethod.POST, f.api() + "/runs", f.manager(),
				Map.of("feeStructureId", structure, "billingCycle", "MONTHLY", "periodDate", today.toString(), "dryRun", true), 201);
		assertThat(dry.get("dryRun").asBoolean()).isTrue();
		assertThat(dry.get("status").asString()).isEqualTo("DONE");
		assertThat(dry.get("invoicesCreated").asInt()).isEqualTo(2);
		assertThat(dry.get("studentsConsidered").asInt()).isEqualTo(2);
		assertThat(dry.get("exceptionsCount").asInt()).isEqualTo(1);
		assertThat(invoices(f.schoolId())).isZero();
		JsonNode exceptions = get(f.api() + "/runs/" + id(dry) + "/exceptions", f.manager());
		assertThat(exceptions.get("items")).hasSize(1);
		assertThat(exceptions.get("items").get(0).get("studentId").asString()).isEqualTo(unassigned.toString());
		assertThat(exceptions.get("items").get(0).get("reasonCode").asString()).isEqualTo("NO_ASSIGNMENT");
		// a period outside the structure's academic year is refused
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", f.yearStart().minusYears(3).toString(), "dryRun", true), 400)).isEqualTo("fee.run_period_invalid");
		// the schedule job bills the same two students and lists the same exception, and the exception reaches no notification
		activeSchedule(f, structure, "MONTHLY", 1, today);
		LocalDate issue = (today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1);
		moveTo(issue);
		assertThat(runSchedules(f)).isEqualTo(2);
		UUID run = UUID.fromString(get(f.api() + "/runs?trigger=SCHEDULE", f.admin()).get("items").get(0).get("id").asString());
		assertThat(get(f.api() + "/runs/" + run + "/exceptions", f.admin()).get("items")).hasSize(1);
		assertThat(get(f.api() + "/runs/" + run, f.admin()).get("exceptionsCount").asInt()).isEqualTo(1);
	}

	@Test
	void aYearlyScheduleBillsTheYearlyItemsOnceForTheAcademicYear() throws Exception {
		Scene s = monthly("fees-yearly", 3);
		Fx f = s.f();
		// the monthly schedule must not fire today (on the first of a month it would)
		call(HttpMethod.POST, f.api() + "/schedules/" + s.schedule() + "/pause", f.admin(), null, 200);
		UUID yearly = activeSchedule(f, s.structure(), "YEARLY", 1, today(f));
		assertThat(get(f.api() + "/schedules/" + yearly, f.admin()).get("nextRunOn").asString()).isEqualTo(today(f).toString());
		assertThat(runSchedules(f)).isEqualTo(3);
		assertThat(this.jdbc.queryForList("select distinct total_minor from invoices where school_id = ?", Long.class, f.schoolId())).containsExactly(REGISTRATION);
		assertThat(this.jdbc.queryForObject("select distinct billing_key from invoices where school_id = ?", String.class, f.schoolId()))
			.isEqualTo("YEAR|" + f.yearId());
		// a once-only schedule ends after its run; the monthly one is untouched
		assertThat(get(f.api() + "/schedules/" + yearly, f.admin()).get("status").asString()).isEqualTo("ENDED");
		assertThat(get(f.api() + "/schedules/" + s.schedule(), f.admin()).get("status").asString()).isEqualTo("PAUSED");
		assertThat(runSchedules(f)).isZero();
	}

	@Test
	void anInvoiceCanBeCancelledOnlyWhileNothingIsPaidAndItsPeriodStaysUsed() throws Exception {
		Scene s = monthly("fees-cancel", 2);
		Fx f = s.f();
		moveTo(s.issueDate());
		assertThat(runSchedules(f)).isEqualTo(2);
		UUID invoice = this.jdbc.queryForObject("select id from invoices where school_id = ? order by id limit 1", UUID.class, f.schoolId());
		UUID student = this.jdbc.queryForObject("select student_id from invoices where id = ?", UUID.class, invoice);
		JsonNode cancelled = call(HttpMethod.POST, f.api() + "/invoices/" + invoice + "/cancel", f.manager(), Map.of("reasonCode", "ERROR"), 200);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.get("balanceMinor").asLong()).isZero();
		assertThat(codeOf(HttpMethod.POST, f.api() + "/invoices/" + invoice + "/cancel", f.manager(), Map.of("reasonCode", "ERROR"), 409))
			.isEqualTo("fee.invoice_not_cancellable");
		assertThat(statusOf(HttpMethod.POST, f.api() + "/invoices/" + invoice + "/cancel", f.manager(), Map.of("reasonCode", "BOGUS"))).isEqualTo(400);
		// the period stays used: a rerun bills nobody again, not even the student whose invoice was cancelled
		UUID runId = this.jdbc.queryForObject("select id from invoice_runs where school_id = ?", UUID.class, f.schoolId());
		this.jdbc.update("update invoice_runs set status = 'QUEUED' where id = ?", runId);
		assertThat(this.runs.execute(runId).status()).isEqualTo(RunStatus.DONE);
		assertThat(count("select count(*) from invoices where student_id = ?", student)).isEqualTo(1);
		// an invoice with a payment cannot be cancelled
		UUID paid = this.jdbc.queryForObject("select id from invoices where school_id = ? and status = 'ISSUED'", UUID.class, f.schoolId());
		this.jdbc.update("update invoices set amount_paid_minor = 10, status = 'PARTIALLY_PAID' where id = ?", paid);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/invoices/" + paid + "/cancel", f.manager(), Map.of("reasonCode", "ERROR"), 409))
			.isEqualTo("fee.invoice_not_cancellable");
		// the student statement lists every invoice and the totals of the open ones
		JsonNode statement = get(f.api() + "/students/" + student + "/statement", f.manager());
		assertThat(statement.get("invoices")).hasSize(1);
		assertThat(statement.get("totals").get("totalMinor").asLong()).isZero();
	}

}
