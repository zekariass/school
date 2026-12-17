package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21b hooks of fees, payments and timetable: the money records are kept (they name nobody once the accounts are anonymized) and the
 * answer says so; what is not the ledger (discounts with a family reason, a guardian's link on an invoice, a fee assignment) goes
 * or ends; the export holds only the person's own invoices and payments; a timetable names a teacher but never a child.
 */
@IntegrationTest
class FinanceTimetableHooksTest extends HookTestSupport {

	private record World(UUID school, UUID admin, UUID guardian, UUID abel, UUID bethlehem, UUID abelInvoice, UUID bethInvoice) {
	}

	private UUID invoice(UUID school, UUID student, UUID guardian, String number, String line) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into invoices (id, school_id, invoice_number, student_id, bill_to_guardian_id, currency_code, issue_date, due_date, subtotal_minor,
				                      total_minor, status, issued_at)
				values (?, ?, ?, ?, ?, 'ETB', current_date, current_date + 30, 100000, 100000, 'ISSUED', now())""", id, school, number, student, guardian);
		this.jdbc.update("insert into invoice_lines (id, invoice_id, school_id, description, quantity, unit_amount_minor, total_minor) values (?, ?, ?, ?, 1, 100000, 100000)",
				Ids.newId(), id, school, line);
		return id;
	}

	private World world(String label) {
		UUID school = this.personas.newSchool(label);
		UUID admin = this.personas.newStaff(school, label + "-bursar", "ADMINISTRATOR");
		UUID abel = this.personas.newStudent(school, "Abel");
		UUID bethlehem = this.personas.newStudent(school, "Bethlehem");
		UUID guardian = this.personas.newUser(label + "-guardian").userId();
		this.personas.linkGuardian(abel, guardian, "ACTIVE", false);
		UUID abelInvoice = invoice(school, abel, guardian, label + "-A", "Tuition term 1 (Abel)");
		UUID bethInvoice = invoice(school, bethlehem, null, label + "-B", "Tuition term 1 (Bethlehem)");
		this.jdbc.update("""
				insert into fee_discounts (id, school_id, student_id, discount_type, value_bps, reason_code, valid_from, approved_by)
				values (?, ?, ?, 'PERCENT', 2500, 'HARDSHIP', current_date, ?), (?, ?, ?, 'PERCENT', 1000, 'SIBLING', current_date, ?)""", Ids.newId(), school, abel,
				admin, Ids.newId(), school, bethlehem, admin);
		this.jdbc.update("""
				insert into manual_payments (id, school_id, student_id, invoice_id, method, amount_minor, currency_code, received_on, reference, recorded_by,
				                             recorded_at)
				values (?, ?, ?, ?, 'CASH', 50000, 'ETB', current_date, 'SLIP-77', ?, now())""", Ids.newId(), school, abel, abelInvoice, admin);
		return new World(school, admin, guardian, abel, bethlehem, abelInvoice, bethInvoice);
	}

	@Test
	void feesExportsOnlyThePersonsOwnMoneyRecordsAndErasureKeepsTheLedgerButRemovesTheFamilyReasonAndTheGuardianLink() {
		World w = world("m21b-fees");
		String child = exportJson("fees", w.abel());
		assertThat(child).contains("Tuition term 1 (Abel)", "HARDSHIP", "SLIP-77", "m21b-fees-A").doesNotContain("Bethlehem", w.bethlehem().toString(), "m21b-fees-B");
		String guardian = exportJson("fees", w.guardian());
		assertThat(guardian).contains("m21b-fees-A", "invoicesBilledToYou").doesNotContain(w.abel().toString(), "HARDSHIP", "Tuition term 1 (Bethlehem)");

		ErasureResult guardianResult = erase("fees", w.guardian());
		assertThat(guardianResult.retained()).isEmpty();
		assertThat(this.jdbc.queryForObject("select bill_to_guardian_id from invoices where id = ?", UUID.class, w.abelInvoice())).isNull();
		assertThat(count("select count(*) from invoices where id = ?", w.abelInvoice())).isEqualTo(1);

		ErasureResult result = erase("fees", w.abel());
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from fee_discounts where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from fee_discounts where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from invoices where student_id = ?", w.abel())).isEqualTo(1);
		assertThat(count("select count(*) from manual_payments where student_id = ?", w.abel())).isEqualTo(1);
		assertThat(erase("fees", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
		// the bursar who recorded the payment keeps the record too
		assertThat(erase("fees", w.admin()).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
	}

	@Test
	void aHeldSchoolKeepsTheDiscounts() {
		World w = world("m21b-fees-hold");
		ErasureResult result = erase("fees", w.abel(), Set.of(w.school()));
		assertThat(result.retained()).contains(RetainedReason.LEGAL_HOLD, RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from fee_discounts where student_id = ?", w.abel())).isEqualTo(1);
	}

	@Test
	void paymentsExportsTheOwnPaymentsAndKeepsThemAsFinancialRecords() {
		UUID payer = this.personas.newUser("m21b-payer").userId();
		UUID other = this.personas.newUser("m21b-payer-other").userId();
		UUID payment = Ids.newId();
		String reference = "MREF" + Ids.newId().toString().replace("-", "").substring(0, 20);
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status, merchant_reference,
				                      idempotency_key, initiated_at, expires_at, checkout_url)
				values (?, 'TEST', ?, 'ET', ?, 'SIMULATED', 5000, 'ETB', 'FAILED', ?, ?, now() - interval '1 hour', now() - interval '30 minutes',
				        'https://pay.example/session/1')""", payment, Ids.newId(), payer, reference, "idem-" + Ids.newId());
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status, merchant_reference,
				                      idempotency_key, initiated_at, expires_at)
				values (?, 'TEST', ?, 'ET', ?, 'SIMULATED', 7000, 'ETB', 'FAILED', ?, ?, now() - interval '1 hour', now() - interval '30 minutes')""", Ids.newId(),
				Ids.newId(), other, "MREF" + Ids.newId().toString().replace("-", "").substring(0, 20), "idem-" + Ids.newId());
		String json = exportJson("payments", payer);
		assertThat(json).contains(reference, "5000").doesNotContain("7000", other.toString(), "pay.example");
		assertThat(erase("payments", payer).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from payments where payer_id = ?", payer)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select checkout_url from payments where id = ?", String.class, payment)).isNull();
		assertThat(erase("payments", this.personas.newUser("m21b-payer-none").userId()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void timetableExportsTheTeachersLessonsAndKeepsTheSchoolsScheduleWithoutAnyChild() {
		UUID school = this.personas.newSchool("m21b-timetable");
		UUID teacher = this.personas.newTeacher(school, "m21b-tt-teacher");
		UUID other = this.personas.newTeacher(school, "m21b-tt-other");
		UUID child = this.personas.newStudent(school, "Abel");
		UUID classId = this.personas.newClass(school, "1A");
		UUID subject = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, 'Maths', 'M')", subject, school);
		UUID year = this.personas.currentYear(school);
		UUID schedule = Ids.newId();
		this.jdbc.update("insert into bell_schedules (id, school_id, name) values (?, ?, 'Standard')", schedule, school);
		UUID period = Ids.newId();
		this.jdbc.update("insert into bell_periods (id, school_id, bell_schedule_id, period_no, starts_at, ends_at) values (?, ?, ?, 1, '08:00', '08:45')",
				period, school, schedule);
		UUID version = Ids.newId();
		this.jdbc.update("""
				insert into timetable_versions (id, school_id, academic_year_id, bell_schedule_id, version_no, name, status)
				values (?, ?, ?, ?, 1, 'Draft', 'DRAFT')""", version, school, year, schedule);
		UUID entry = Ids.newId();
		this.jdbc.update("""
				insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, weekday, period_id)
				values (?, ?, ?, ?, ?, 1, ?)""", entry, version, school, classId, subject, period);
		this.jdbc.update("""
				insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
				values (?, ?, ?, ?, 1, ?, 'LEAD')""", entry, school, version, teacher, period);
		String json = exportJson("timetable", teacher);
		assertThat(json).contains("lessonsYouTeach", classId.toString(), subject.toString(), "LEAD").doesNotContain(child.toString(), other.toString());
		assertThat(export("timetable", child).isEmpty()).isTrue();
		assertThat(export("timetable", other).isEmpty()).isTrue();
		assertThat(erase("timetable", teacher).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from timetable_entry_teachers where teacher_id = ?", teacher)).isEqualTo(1);
		assertThat(erase("timetable", child).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void timetableErasesTheTeachersOwnUnavailablePeriodsAndClearsTheirIdOnAColleaguesPeriod() {
		UUID school = this.personas.newSchool("m21b-unavailable");
		UUID teacher = this.personas.newTeacher(school, "m21b-un-teacher");
		UUID colleague = this.personas.newTeacher(school, "m21b-un-colleague");
		this.jdbc.update("insert into teacher_unavailability (school_id, teacher_id, weekday, period_no, created_by) values (?, ?, 2, 3, ?)",
				school, teacher, teacher);
		this.jdbc.update("insert into teacher_unavailability (school_id, teacher_id, weekday, period_no, created_by) values (?, ?, 4, null, ?)",
				school, colleague, teacher);
		assertThat(exportJson("timetable", teacher)).contains("unavailablePeriods").doesNotContain(colleague.toString());
		assertThat(erase("timetable", teacher).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from teacher_unavailability where teacher_id = ?", teacher)).isEqualTo(0);
		// the colleague's period stays (it is theirs), without the erased person's id
		assertThat(count("select count(*) from teacher_unavailability where teacher_id = ? and created_by is null", colleague)).isEqualTo(1);
		assertThat(erase("timetable", teacher).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

}
