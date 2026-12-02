package com.nemaz.school.payments;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The status-polling fallback (M22 step 2): a provider that never sends a webhook, a provider outage during polling, a payment
 * the provider failed, and an unpaid checkout that expires.
 */
@IntegrationTest
class PaymentPollingTest extends PaymentTestSupport {

	@Test
	void thePollerConfirmsAPaymentWhoseWebhookNeverCame() throws Exception {
		Persona payer = payer("poll-payer");
		UUID id = open(payer, 18_000);
		this.provider.succeed(reference(id));
		// not due yet: the first check is two minutes after the start
		Integer checked = this.poller.poll();
		assertThat(checked).isNotNull();
		assertThat(status(id)).isEqualTo("PENDING");
		this.clock.advance(Duration.ofMinutes(3));
		pollUntilChanged(id);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(successes(id)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select triggered_by from payment_transactions where payment_id = ? and outcome = 'SUCCEEDED'",
				String.class, id)).isEqualTo("POLL");
	}

	@Test
	void aProviderOutageDuringPollingChangesNothingAndIsRetriedLater() throws Exception {
		Persona payer = payer("poll-outage-payer");
		UUID id = open(payer, 4_400);
		this.provider.succeed(reference(id));
		this.provider.outage(true);
		this.clock.advance(Duration.ofMinutes(3));
		for (int i = 0; i < 40 && nextCheck(id).before(Timestamp.from(this.clock.instant())); i++) {
			this.poller.poll();
		}
		assertThat(status(id)).isEqualTo("PENDING");
		// leased ahead, so the next run does not hammer the provider
		assertThat(nextCheck(id)).isAfter(Timestamp.from(this.clock.instant()));
		this.provider.outage(false);
		this.clock.advance(Duration.ofMinutes(6));
		pollUntilChanged(id);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
	}

	@Test
	void aFailedPaymentEndsAndAnUnpaidOneExpires() throws Exception {
		Persona payer = payer("poll-end-payer");
		UUID failed = open(payer, 700);
		UUID unpaid = open(payer, 900);
		this.provider.fail(reference(failed));
		this.clock.advance(Duration.ofMinutes(3));
		pollUntilChanged(failed);
		assertThat(status(failed)).isEqualTo("FAILED");
		assertThat(status(unpaid)).isEqualTo("PENDING");
		// still pending after the checkout time but within the grace: asked again later, not ended
		this.clock.advance(Duration.ofMinutes(30));
		this.jdbc.update("update payments set next_check_at = ? where id = ?", Timestamp.from(this.clock.instant()), unpaid);
		this.poller.poll();
		assertThat(status(unpaid)).isEqualTo("PENDING");
		this.clock.advance(Duration.ofMinutes(15));
		this.jdbc.update("update payments set next_check_at = ? where id = ?", Timestamp.from(this.clock.instant()), unpaid);
		pollUntilChanged(unpaid);
		assertThat(status(unpaid)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select failure_reason from payments where id = ?", String.class, unpaid)).isEqualTo("EXPIRED");
		assertThat(this.events.of(PaymentFailed.class).stream().filter((e) -> e.paymentId().equals(unpaid))).hasSize(1);
	}

	private Timestamp nextCheck(UUID id) {
		return this.jdbc.queryForObject("select next_check_at from payments where id = ?", Timestamp.class, id);
	}

}
