package com.nemaz.school.tutoring;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M29: a lesson payment is marked reversed only after tutoring's own refund steps gave the whole payment back (REQUESTED, APPROVED, RECORDED,
 * which apply the wallet's reversal rules); before that the reversal is refused with tutoring.reversal_refund_first, and afterwards it changes
 * nothing in tutoring (no second wallet reversal, no booking change, no notice).
 */
@IntegrationTest
class TutoringPaymentReversalTest extends BookingTestSupport {

	static final String API = "/api/v1/platform/payments";

	@AfterEach
	void reconciliationOff() {
		try {
			this.settings.clear("payments.reconciliation.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
		// the lessons' wipe deletes the payment rows, so their reversal rows go first (in the test's own transaction, as the README allows)
		this.tx.executeWithoutResult((s) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from payment_discrepancies where payment_id in (select id from payments where payable_type = 'TUTORING_BOOKING')");
			this.jdbc.update("delete from payment_reversals where payable_type = 'TUTORING_BOOKING'");
		});
	}

	@Test
	void aLessonPaymentIsReversedOnlyAfterTutoringRecordedItsWholeRefund() throws Exception {
		this.settings.set("payments.reconciliation.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		Tutor tutor = tutor("m29-rev-tutor");
		Persona family = adult("m29-rev-family");
		UUID booking = booked(family, learner(family, "Revlearner"), tutor, at(3, 10));
		UUID payment = this.jdbc.queryForObject("select id from payments where tutoring_booking_id = ? and status = 'SUCCEEDED'", UUID.class, booking);
		Persona finance = admin("m29-rev-finance");
		var reverse = map("reasonCode", "CHARGEBACK", "providerReference", "CB-77");

		assertThat(call(HttpMethod.GET, API + "/" + payment + "/reversal", finance, null, 200).get("refusalCode").asString())
			.isEqualTo("tutoring.reversal_refund_first");
		assertThat(code(call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, reverse, 409))).isEqualTo("tutoring.reversal_refund_first");
		assertThat(status(booking)).isEqualTo("CONFIRMED");

		// tutoring's own steps: the family cancels (a full refund REQUESTED), finance approves and records it with the return's reference
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "NO_LONGER_NEEDED"), 200);
		UUID refund = this.jdbc.queryForObject("select id from tutoring_refunds where booking_id = ?", UUID.class, booking);
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/approve", finance, null, 200);
		// approved but not recorded: still refused
		assertThat(code(call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, reverse, 409))).isEqualTo("tutoring.reversal_refund_first");
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", admin("m29-rev-finance-2"), map("returnReference", "CB-77"), 200);
		assertThat(status(booking)).isEqualTo("REFUNDED");
		int wallet = count("select count(*) from tutor_wallet_entries where booking_id = ?", booking);
		int notified = count("select count(*) from notifications where user_id in (?, ?)", family.userId(), tutor.id());

		JsonNode preview = call(HttpMethod.GET, API + "/" + payment + "/reversal", finance, null, 200);
		assertThat(preview.get("allowed").asBoolean()).isTrue();
		assertThat(preview.get("effects").toString()).contains("TUTORING_ALREADY_REFUNDED").doesNotContain("SCHOOL_SETTLEMENT_REVERSED");
		call(HttpMethod.POST, API + "/" + payment + "/reversal", finance, reverse, 201);
		assertThat(this.jdbc.queryForObject("select status from payments where id = ?", String.class, payment)).isEqualTo("REVERSED");
		// nothing more in tutoring
		assertThat(status(booking)).isEqualTo("REFUNDED");
		assertThat(count("select count(*) from tutor_wallet_entries where booking_id = ?", booking)).isEqualTo(wallet);
		assertThat(count("select count(*) from notifications where user_id in (?, ?)", family.userId(), tutor.id())).isEqualTo(notified);
		// the family's receipt keeps answering for a reversed payment
		call(HttpMethod.GET, BOOKINGS + "/" + booking + "/receipt", family, null, 200);
	}

}
