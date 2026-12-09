package com.nemaz.school.fees;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.support.RandomIds;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnMethod;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnRequest;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The canary of a credit in use (D47): a child's name, the amounts, the reference of a return and the invoice's number never reach
 * the application log, the fee audit rows, the notifications (title, body, data) or the stored events of the fees module, whatever
 * happened to the credit (applied, voided, returned, voided). Amounts are matched as values, never as digits inside an id or a
 * time.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class FeeCreditNoTextLeakTest extends FeePaymentsTestSupport {

	private static final String NAME = "Quintillafeecanary";

	private static final String REFERENCE = "MMCANARY4471";

	/** True when {@code number} appears as a value: not inside a hexadecimal id, a time or a longer number. */
	private static boolean hasNumber(String text, long number) {
		String digits = Long.toString(number);
		String grouped = String.format(java.util.Locale.ROOT, "%,d", number);
		return Pattern.compile("(?<![0-9A-Fa-f.:\\-])(" + Pattern.quote(digits) + "|" + Pattern.quote(grouped) + ")(?![0-9A-Fa-f])")
			.matcher(text)
			.find();
	}

	@Test
	void namesAmountsReferencesAndInvoiceNumbersStayOutOfLogsAuditNotificationsAndEvents(CapturedOutput output) throws Exception {
		Px p = payments("fee-credit-leak");
		UUID child = student(p.fx(), NAME);
		Persona mother = guardian(child, "fee-credit-leak-mother");
		UUID first = invoice(p, child, 1_000);
		UUID cash = id(record(p, p.bursar(), child, first, 1_000 + 765_432, true, 201));
		verify(p, p.manager(), cash, 200);
		UUID later = invoice(p, child, 600_000);
		String invoiceNumber = this.jdbc.queryForObject("select invoice_number from invoices where id = ?", String.class, later);

		UUID use = id(call(HttpMethod.POST, p.api() + "/credit-applications", p.bursar(),
				body("studentId", child, "invoiceId", later, "amountMinor", 543_219), 201));
		call(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/approve", p.manager(), null, 200);
		call(HttpMethod.POST, p.api() + "/credit-applications/" + use + "/void", p.manager2(), body("reasonCode", "ERROR"), 200);
		call(HttpMethod.POST, p.api() + "/credit-applications/" + id(call(HttpMethod.POST, p.api() + "/credit-applications", p.bursar(),
				body("studentId", child, "invoiceId", later, "amountMinor", 543_219), 201)) + "/approve", p.manager(), null, 200);
		UUID ret = id(call(HttpMethod.POST, p.api() + "/credit-returns", p.bursar(), body("studentId", child, "method", "MOBILE_MONEY",
				"amountMinor", 212_213, "returnedOn", today(p.fx()).toString(), "reference", REFERENCE), 201));
		call(HttpMethod.POST, p.api() + "/credit-returns/" + ret + "/verify", p.manager(), null, 200);
		call(HttpMethod.POST, p.api() + "/credit-returns/" + ret + "/void", p.manager2(), body("reasonCode", "TRANSFER_FAILED"), 200);
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "FEE_CREDIT_RETURNED") == 1);
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%");

		String audit = String.join("\n", this.jdbc.queryForList("""
				select coalesce(metadata::text, '') || ' ' || coalesce(changes::text, '') from audit_logs
				where action like 'fees.%' and school_id = ?""", String.class, p.schoolId()));
		assertThat(audit).contains("approvalMode").contains("verificationMode").contains("voidMode");
		String notices = String.join("\n", this.jdbc.queryForList("""
				select title || ' ' || body || ' ' || coalesce(data::text, '') from notifications where user_id = ? and type_code like 'FEE_CREDIT%'""",
				String.class, mother.userId()));
		assertThat(notices).isNotBlank();
		String events = String.join("\n", this.jdbc.queryForList("""
				select serialized_event::text from event_publication where event_type like '%.fees.%' and publication_date > now() - interval '1 hour'""",
				String.class));
		String log = output.getAll();
		for (String text : List.of(NAME, REFERENCE, invoiceNumber)) {
			assertThat(log).as("log: " + text).doesNotContain(text);
			assertThat(audit).as("audit: " + text).doesNotContain(text);
			assertThat(notices).as("notifications: " + text).doesNotContain(text);
			assertThat(events).as("events: " + text).doesNotContain(text);
		}
		for (long amount : List.of(543_219L, 212_213L, 765_432L, 766_432L)) {
			assertThat(hasNumber(log, amount)).as("log: " + amount).isFalse();
			assertThat(hasNumber(audit, amount)).as("audit: " + amount).isFalse();
			assertThat(hasNumber(notices, amount)).as("notifications: " + amount).isFalse();
			assertThat(hasNumber(events, amount)).as("events: " + amount).isFalse();
		}
		// the matcher itself finds a value and ignores digits inside an id
		assertThat(hasNumber("{\"amount\": 543219}", 543_219L)).isTrue();
		assertThat(hasNumber("0190a1b2-5432-7e19-8000-a543219cdef0", 543_219L)).isFalse();
		// the request records redact themselves
		assertThat(RandomIds.removed(new CreditReturnRequest(child, CreditReturnMethod.MOBILE_MONEY, 212_213L, today(p.fx()), REFERENCE)))
			.doesNotContain(REFERENCE).doesNotContain("212213");
		assertThat(RandomIds.removed(new CreditApplicationRequest(child, later, 543_219L))).doesNotContain("543219");
	}

}
