package com.nemaz.school.fees;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.RandomIds;
import com.nemaz.school.IntegrationTest;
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
 * The canary of the fee payment side (M31b): a child's name, an amount, a cheque number and a receipt number never reach the
 * application log, the fee audit rows, the notifications (title, body, data) or the stored events of the fees module, whatever
 * path the money took (in the app, cash verified, voided).
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class FeePaymentNoTextLeakTest extends FeePaymentsTestSupport {

	private static final String NAME = "Zebulonfeecanary";

	private static final String REFERENCE = "CHQCANARY7781";

	@Test
	void namesAmountsReferencesAndNumbersStayOutOfLogsAuditNotificationsAndEvents(CapturedOutput output) throws Exception {
		Px p = payments("fee-leak");
		UUID child = student(p.fx(), NAME);
		Persona mother = guardian(child, "fee-leak-mother");
		Persona father = guardian(child, "fee-leak-father");

		UUID online = invoice(p, child, 987_654);
		UUID payment = payAndSettle(mother, "SCHOOL_INVOICE", online);
		UUID cashInvoice = invoice(p, child, 876_543);
		UUID cheque = id(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", child, "invoiceId", cashInvoice,
				"method", "CHEQUE", "amountMinor", 876_543, "receivedOn", today(p.fx()).toString(), "reference", REFERENCE), 201));
		verify(p, p.manager(), cheque, 200);
		voidIt(p, p.manager2(), cheque, "BOUNCED", 200);
		await().atMost(Duration.ofSeconds(20)).until(() -> notices(mother.userId(), "FEE_PAYMENT_RECEIVED") == 1);
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%");

		List<String> numbers = receiptNumbers(p.schoolId());
		assertThat(numbers).hasSize(2);
		List<String> secrets = new java.util.ArrayList<>(List.of(NAME, REFERENCE, "987654", "987,654", "876543", "876,543"));
		secrets.addAll(numbers);

		String audit = String.join("\n", this.jdbc.queryForList("""
				select coalesce(metadata::text, '') || ' ' || coalesce(changes::text, '') from audit_logs
				where action like 'fees.%' and (school_id = ? or target_id in (?, ?))""", String.class, p.schoolId(), payment, cheque));
		assertThat(audit).contains("verificationMode").contains("voidMode");
		String notices = String.join("\n", this.jdbc.queryForList("""
				select title || ' ' || body || ' ' || coalesce(data::text, '') from notifications where user_id in (?, ?)""", String.class,
				mother.userId(), father.userId()));
		assertThat(notices).isNotBlank();
		String events = String.join("\n", this.jdbc.queryForList("""
				select serialized_event::text from event_publication where event_type like '%.fees.%' and publication_date > now() - interval '1 hour'""",
				String.class));
		for (String secret : secrets) {
			assertThat(output.getAll()).as("log: " + secret).doesNotContain(secret);
			assertThat(audit).as("audit: " + secret).doesNotContain(secret);
			assertThat(notices).as("notifications: " + secret).doesNotContain(secret);
			assertThat(events).as("events: " + secret).doesNotContain(secret);
		}
		// the request records redact themselves
		Map<String, Object> view = Map.of("view", get(p.api() + "/manual-payments/" + cheque, p.manager()).toString());
		assertThat(view.toString()).contains(REFERENCE);
		assertThat(RandomIds.removed(new com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentRequest(child, null,
				com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentMethod.CHEQUE, 876_543L, today(p.fx()), REFERENCE, null)))
			.doesNotContain(REFERENCE).doesNotContain("876543");
	}

}
