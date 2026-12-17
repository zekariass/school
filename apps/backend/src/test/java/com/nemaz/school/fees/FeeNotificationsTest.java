package com.nemaz.school.fees;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.RandomIds;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Invoice notices carry the school name and the due date only (never an amount or a child's name) and reach only guardians who may
 * see fees; the run summary reaches finance users with counts only; reminders are idempotent and never shame.
 */
@IntegrationTest
class FeeNotificationsTest extends FeesTestSupport {

	private int notices(UUID user, String type) {
		return count("select count(*) from notifications where user_id = ? and type_code = ?", user, type);
	}

	@Test
	void invoiceNoticesGoToGuardiansWhoMaySeeFeesWithGenericTextAndNeverToAStudent() throws Exception {
		Fx f = fees("fees-notify");
		UUID tuition = item(f, "Tuition", "TUITION", 123_456);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID abel = student(f, "Abelxyz");
		assign(f, abel, structure);
		student(f, "Unassigned");
		Persona mother = guardian(abel, "fees-notify-mother");
		Persona father = guardian(abel, "fees-notify-father");
		Persona noFlag = this.personas.newUser("fees-notify-noflag");
		UUID noFlagLink = this.personas.linkGuardian(abel, noFlag.userId(), "ACTIVE", false);
		this.jdbc.update("update student_guardians set can_view_fees = false where id = ?", noFlagLink);
		Persona quiet = this.personas.newUser("fees-notify-quiet");
		UUID quietLink = this.personas.linkGuardian(abel, quiet.userId(), "ACTIVE", false);
		this.jdbc.update("update student_guardians set can_receive_notifications = false where id = ?", quietLink);
		Persona restricted = this.personas.newUser("fees-notify-restricted");
		this.personas.linkGuardian(abel, restricted.userId(), "ACTIVE", true);
		Persona student = this.personas.personaFor("abel", abel);
		UUID teacher = this.personas.newTeacher(f.schoolId(), "fees-notify-teacher");
		LocalDate today = today(f);
		activeSchedule(f, structure, "MONTHLY", 1, today);
		moveTo((today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1));
		assertThat(runSchedules(f)).isEqualTo(1);
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "INVOICE_ISSUED") == 1 && notices(father.userId(), "INVOICE_ISSUED") == 1);
		NotificationFanoutSupport.awaitFanout(this.jdbc, f.schoolId(), "%");
		for (UUID nobody : List.of(noFlag.userId(), quiet.userId(), restricted.userId(), student.userId(), teacher, f.manager().userId())) {
			assertThat(notices(nobody, "INVOICE_ISSUED")).isZero();
		}
		Map<String, Object> notice = this.jdbc.queryForMap("select title, body, data::text as data from notifications where user_id = ? and type_code = 'INVOICE_ISSUED'",
				mother.userId());
		String text = notice.get("title") + " " + notice.get("body") + " " + notice.get("data");
		assertThat(text).contains(this.jdbc.queryForObject("select name from schools where id = ?", String.class, f.schoolId()));
		assertThat(RandomIds.removed(text)).doesNotContain("123456").doesNotContain("1,234").doesNotContain("Abelxyz").doesNotContain("Tuition");
		// at least once delivery: handling the event again notifies nobody a second time
		UUID invoice = this.jdbc.queryForObject("select id from invoices where student_id = ?", UUID.class, abel);
		this.tx.executeWithoutResult((st) -> this.publisher.publishEvent(new InvoiceIssued(invoice, f.schoolId(), abel, null)));
		await().atMost(Duration.ofSeconds(20)).until(() -> count("select count(*) from event_publication where completion_date is null "
				+ "and event_type like '%InvoiceIssued' and position(? in serialized_event::text) > 0", invoice.toString()) == 0);
		assertThat(notices(mother.userId(), "INVOICE_ISSUED")).isEqualTo(1);
		// the run summary goes to the finance users of the school with counts only; the unassigned student is an exception, never named
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(f.admin().userId(), "FEE_RUN_COMPLETED") == 1 && notices(f.manager().userId(), "FEE_RUN_COMPLETED") == 1);
		Map<String, Object> summary = this.jdbc.queryForMap("select title, body, data::text as data from notifications where user_id = ? and type_code = 'FEE_RUN_COMPLETED'",
				f.admin().userId());
		assertThat(summary.get("body").toString()).contains("1 invoices").contains("1 students need your attention");
		assertThat(summary.toString()).doesNotContain("Unassigned").doesNotContain("Abelxyz");
		assertThat(notices(mother.userId(), "FEE_RUN_COMPLETED")).isZero();
		assertThat(notices(teacher, "FEE_RUN_COMPLETED")).isZero();
		assertThat(notices(student.userId(), "FEE_RUN_COMPLETED")).isZero();
	}

	@org.springframework.beans.factory.annotation.Autowired
	private org.springframework.context.ApplicationEventPublisher publisher;

	@Test
	void aDueSoonNoticeAndAnOverdueNoticeAreSentOnceEachAndTheInvoiceBecomesOverdue() throws Exception {
		Fx f = fees("fees-remind");
		UUID tuition = item(f, "Tuition", "TUITION", 50_000);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID abel = student(f, "Abel");
		assign(f, abel, structure);
		Persona mother = guardian(abel, "fees-remind-mother");
		LocalDate today = today(f);
		activeSchedule(f, structure, "MONTHLY", 1, today);
		LocalDate issue = (today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1);
		moveTo(issue);
		assertThat(runSchedules(f)).isEqualTo(1);
		UUID invoice = this.jdbc.queryForObject("select id from invoices where student_id = ?", UUID.class, abel);
		LocalDate due = issue.plusDays(10);
		assertThat(this.jdbc.queryForObject("select due_date from invoices where id = ?", java.sql.Date.class, invoice).toLocalDate()).isEqualTo(due);
		// nothing yet: due in 10 days, the reminder window is 3
		this.maintenance.sendReminders();
		assertThat(notices(mother.userId(), "INVOICE_DUE")).isZero();
		moveTo(due.minusDays(2));
		this.maintenance.sendReminders();
		this.maintenance.sendReminders();
		assertThat(notices(mother.userId(), "INVOICE_DUE")).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from invoices where id = ?", String.class, invoice)).isEqualTo("ISSUED");
		// past the due date: the invoice is overdue and the guardian hears once
		moveTo(due.plusDays(2));
		this.maintenance.sendReminders();
		this.maintenance.sendReminders();
		assertThat(this.jdbc.queryForObject("select status from invoices where id = ?", String.class, invoice)).isEqualTo("OVERDUE");
		assertThat(notices(mother.userId(), "INVOICE_OVERDUE")).isEqualTo(1);
		assertThat(notices(mother.userId(), "INVOICE_DUE")).isEqualTo(1);
		String body = this.jdbc.queryForObject("select title || ' ' || body from notifications where user_id = ? and type_code = 'INVOICE_OVERDUE'", String.class,
				mother.userId());
		assertThat(RandomIds.removed(body)).doesNotContain("50000").doesNotContain("500").doesNotContain("Abel").doesNotContain("fail").doesNotContain("late fee");
		assertThat(get("/api/v1/me/fees/balances", mother).get(0).get("overdueMinor").asLong()).isEqualTo(50_000L);
		// the child never hears of it
		assertThat(notices(abel, "INVOICE_OVERDUE")).isZero();
		assertThat(notices(abel, "INVOICE_DUE")).isZero();
	}

	@Test
	void remindersAreOffForASchoolWithoutTheFeatureAndCanBeSwitchedOff() throws Exception {
		Fx f = fees("fees-remind-off");
		UUID tuition = item(f, "Tuition", "TUITION", 50_000);
		UUID structure = structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
		UUID abel = student(f, "Abel");
		assign(f, abel, structure);
		Persona mother = guardian(abel, "fees-remind-off-mother");
		LocalDate today = today(f);
		activeSchedule(f, structure, "MONTHLY", 1, today);
		LocalDate issue = (today.getDayOfMonth() == 1) ? today : today.withDayOfMonth(1).plusMonths(1);
		moveTo(issue);
		assertThat(runSchedules(f)).isEqualTo(1);
		setting(f.schoolId(), "fees.reminders.due_days_before", 0);
		moveTo(issue.plusDays(9));
		this.maintenance.sendReminders();
		assertThat(notices(mother.userId(), "INVOICE_DUE")).isZero();
		// without the feature nothing moves at all
		setFeature(f.schoolId(), false);
		moveTo(issue.plusDays(30));
		this.maintenance.sendReminders();
		assertThat(this.jdbc.queryForObject("select status from invoices where student_id = ?", String.class, abel)).isEqualTo("ISSUED");
		assertThat(notices(mother.userId(), "INVOICE_OVERDUE")).isZero();
	}

}
