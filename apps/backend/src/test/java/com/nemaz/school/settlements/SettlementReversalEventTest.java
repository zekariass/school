package com.nemaz.school.settlements;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.payments.PaymentReversed;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * M29: the school settlement ledger writes a reversal the moment the payment core publishes {@link PaymentReversed} (the sweep stays the
 * safety net): once however often the event is delivered, in either order with the credit, and a payout prepared before the reversal can no
 * longer be approved for money that went back.
 */
@IntegrationTest
class SettlementReversalEventTest extends SettlementTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	private void publishReversed(Sx s, UUID payment) {
		PaymentReversed event = new PaymentReversed(payment, "TEST_CHARGE", Ids.newId(), s.schoolId(), Ids.newId(), "CHARGEBACK", Instant.now());
		this.tx.executeWithoutResult((status) -> this.publisher.publishEvent(event));
	}

	private int entries(UUID payment, String type) {
		return count("select count(*) from school_settlement_entries where payment_id = ? and entry_type = ?", payment, type);
	}

	private long sum(UUID payment) {
		return this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from school_settlement_entries where payment_id = ?", Long.class, payment);
	}

	@Test
	void theEventWritesTheReversalOnceHoweverOftenItIsDelivered() {
		Sx s = school("Settle event school");
		UUID payment = available(s, 20_000);
		markReversed(payment);
		publishReversed(s, payment);
		publishReversed(s, payment);
		await().atMost(Duration.ofSeconds(30)).until(() -> entries(payment, "REVERSAL") == 1);
		await().pollDelay(Duration.ofMillis(500)).atMost(Duration.ofSeconds(10)).until(() -> sum(payment) == 0L);
		assertThat(entries(payment, "REVERSAL")).isEqualTo(1);
		// the sweep finds nothing left to do
		this.ledger.sweep();
		assertThat(entries(payment, "REVERSAL")).isEqualTo(1);
	}

	@Test
	void aReversalBeforeTheCreditNetsToZero() {
		Sx s = school("Settle early reversal school");
		// verified, never credited (its success event is still on its way), then reversed
		UUID payment = payment(s, 7_000, this.clock.instant().minus(Duration.ofDays(1)));
		markReversed(payment);
		publishReversed(s, payment);
		await().atMost(Duration.ofSeconds(30)).until(() -> entries(payment, "REVERSAL") == 1);
		assertThat(entries(payment, "PAYMENT")).isEqualTo(1);
		assertThat(sum(payment)).isZero();
		// the success arriving late credits nothing more
		assertThat(this.ledger.credit(payment)).isFalse();
		this.ledger.sweep();
		assertThat(sum(payment)).isZero();
	}

	@Test
	void aPayoutPreparedBeforeTheReversalCannotBeApprovedForTheMoneyThatWentBack() throws Exception {
		Sx s = school("Settle payout reversal school");
		verifiedAccount(s);
		UUID payment = available(s, 15_000);
		Persona creator = finance("settle-rev-creator");
		UUID payout = uuid(call(HttpMethod.POST, PLATFORM + "/payouts", creator, java.util.Map.of("schoolId", s.schoolId()), 201), "id");
		markReversed(payment);
		publishReversed(s, payment);
		await().atMost(Duration.ofSeconds(30)).until(() -> entries(payment, "REVERSAL") == 1);
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", finance("settle-rev-approver"), null, 409)))
			.isEqualTo("settlement.payout_exceeds_balance");
	}

}
