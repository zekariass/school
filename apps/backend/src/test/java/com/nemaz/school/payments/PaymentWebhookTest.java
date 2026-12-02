package com.nemaz.school.payments;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The webhook endpoint and the success rule of D30 (M22 step 5): public by design, so the signature comes first and nothing is
 * stored before it; a webhook is only a doorbell (its claimed status and amount are never read); replays and parallel duplicates
 * apply an outcome once; a correct signature with the wrong amount, currency or reference never succeeds; a provider outage and a
 * late webhook are handled. This class is the named test of the endpoint's entry in {@code MatrixAllowList}.
 */
@IntegrationTest
class PaymentWebhookTest extends PaymentTestSupport {

	@Test
	void aCorrectlySignedWebhookMakesTheServerAskTheProviderAndSucceedOnce() throws Exception {
		Persona payer = payer("webhook-payer");
		UUID id = open(payer, 40_000);
		this.provider.succeed(reference(id));
		String event = newEventId();
		assertThat(signedWebhook(event, id)).isEqualTo(200);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(successes(id)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from payment_webhook_events where provider_event_id = ?", String.class, event))
			.isEqualTo("PROCESSED");
		assertThat(this.jdbc.queryForObject("select verified_amount_minor from payment_webhook_events where provider_event_id = ?",
				Long.class, event)).isEqualTo(40_000L);
	}

	@Test
	void aForgedWebhookIsRefusedBeforeAnythingIsStored() throws Exception {
		Persona payer = payer("forged-payer");
		UUID id = open(payer, 10_000);
		this.provider.succeed(reference(id));
		String event = newEventId();
		String body = this.provider.webhookBody(event, reference(id), "SUCCEEDED", 10_000);
		int queries = this.provider.statusQueries();
		// no signature, a garbage one, one made with another key, one for another body
		assertThat(webhook(body, null)).isEqualTo(401);
		assertThat(webhook(body, "t=1,v1=abc")).isEqualTo(401);
		assertThat(webhook(body, "t=" + this.clock.instant().getEpochSecond() + ",v1=" + "0".repeat(64))).isEqualTo(401);
		String other = this.provider.webhookBody(newEventId(), reference(id), "SUCCEEDED", 10_000);
		assertThat(webhook(body, this.provider.signature(other))).isEqualTo(401);
		// nothing was stored and the provider was not even asked
		assertThat(count("select count(*) from payment_webhook_events where provider_event_id = ?", event)).isZero();
		assertThat(this.provider.statusQueries()).isEqualTo(queries);
		assertThat(status(id)).isEqualTo("PENDING");
		assertThat(successes(id)).isZero();
	}

	@Test
	void aReplayedWebhookChangesNothingAndAnOldSignatureIsRefused() throws Exception {
		Persona payer = payer("replay-payer");
		UUID id = open(payer, 12_000);
		this.provider.succeed(reference(id));
		String event = newEventId();
		String body = this.provider.webhookBody(event, reference(id), "SUCCEEDED", 12_000);
		String signature = this.provider.signature(body);
		assertThat(webhook(body, signature)).isEqualTo(200);
		int queries = this.provider.statusQueries();
		int transactions = count("select count(*) from payment_transactions where payment_id = ?", id);
		// the same event again: answered 200 (so the provider stops), no second check, no second outcome
		assertThat(webhook(body, signature)).isEqualTo(200);
		assertThat(this.provider.statusQueries()).isEqualTo(queries);
		assertThat(count("select count(*) from payment_transactions where payment_id = ?", id)).isEqualTo(transactions);
		assertThat(count("select count(*) from payment_webhook_events where provider_event_id = ?", event)).isEqualTo(1);
		assertThat(successes(id)).isEqualTo(1);
		// a captured notice replayed after the tolerance: refused at the signature step
		this.clock.advance(Duration.ofMinutes(6));
		assertThat(webhook(body, signature)).isEqualTo(401);
		// one signed for the future is refused too
		String later = this.provider.webhookBody(newEventId(), reference(id), "SUCCEEDED", 12_000);
		assertThat(webhook(later, this.provider.signature(later, this.clock.instant().plus(Duration.ofMinutes(10))))).isEqualTo(401);
	}

	@Test
	void theWebhookBodyIsNeverBelievedOnlyTheProvidersOwnAnswer() throws Exception {
		Persona payer = payer("doorbell-payer");
		UUID id = open(payer, 20_000);
		// the webhook claims success with the right amount, the provider's status query says it is still pending
		String body = this.provider.webhookBody(newEventId(), reference(id), "SUCCEEDED", 20_000);
		assertThat(webhook(body, this.provider.signature(body))).isEqualTo(200);
		assertThat(status(id)).isEqualTo("PENDING");
		assertThat(successes(id)).isZero();
		// the provider says it failed: the claimed success does not matter
		this.provider.fail(reference(id));
		assertThat(signedWebhook(newEventId(), id)).isEqualTo(200);
		assertThat(status(id)).isEqualTo("FAILED");
		assertThat(this.events.of(PaymentFailed.class).stream().filter((e) -> e.paymentId().equals(id))).hasSize(1);
	}

	@Test
	void theWrongAmountCurrencyOrReferenceNeverSucceeds() throws Exception {
		Persona payer = payer("mismatch-payer");
		assertMismatch(payer, "AMOUNT_MISMATCH", (ref) -> this.provider.report(ref, 19_999L, null));
		assertMismatch(payer, "AMOUNT_MISMATCH", (ref) -> this.provider.report(ref, 20_001L, null));
		assertMismatch(payer, "CURRENCY_MISMATCH", (ref) -> this.provider.report(ref, null, "USD"));
		assertMismatch(payer, "REFERENCE_MISMATCH", (ref) -> this.provider.reportReference(ref, "pSomebodyElsesPayment0001"));
	}

	private void assertMismatch(Persona payer, String reason, java.util.function.Consumer<String> report) throws Exception {
		UUID id = open(payer, 20_000);
		String ref = reference(id);
		this.provider.succeed(ref);
		report.accept(ref);
		assertThat(signedWebhook(newEventId(), id)).isEqualTo(200);
		assertThat(status(id)).as(reason).isEqualTo("PENDING");
		assertThat(verification(id)).isEqualTo("MISMATCH");
		assertThat(this.jdbc.queryForObject("select failure_reason from payments where id = ?", String.class, id)).isEqualTo(reason);
		assertThat(successes(id)).isZero();
		assertThat(count("select count(*) from audit_logs where action = 'payment.mismatch' and target_id = ?", id)).isEqualTo(1);
		// the payer sees that a person checks it; no checkout link any more; the poller leaves it alone
		var view = view(payer, id, 200);
		assertThat(view.get("needsReview").asBoolean()).isTrue();
		assertThat(view.has("checkoutUrl")).isFalse();
		// sticky: a later correct answer does not lift it automatically (a person decides, M29)
		this.provider.report(ref, null, null);
		this.provider.reportReference(ref, null);
		assertThat(signedWebhook(newEventId(), id)).isEqualTo(200);
		confirm(payer, id, 200);
		assertThat(status(id)).isEqualTo("PENDING");
		assertThat(successes(id)).isZero();
	}

	@Test
	void parallelDuplicatesApplyTheOutcomeOnce() throws Exception {
		Persona payer = payer("parallel-payer");
		UUID id = open(payer, 33_000);
		this.provider.succeed(reference(id));
		String event = newEventId();
		String body = this.provider.webhookBody(event, reference(id), "SUCCEEDED", 33_000);
		String signature = this.provider.signature(body);
		String other = this.provider.webhookBody(newEventId(), reference(id), "SUCCEEDED", 33_000);
		String otherSignature = this.provider.signature(other);
		int threads = 8;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> results = new ArrayList<>();
		try {
			for (int i = 0; i < threads; i++) {
				// the same event delivered many times, another event about the same payment, and the payer's confirm, at once
				boolean same = i % 2 == 0;
				Callable<Integer> call = () -> {
					start.await();
					return webhook(same ? body : other, same ? signature : otherSignature);
				};
				results.add(pool.submit(call));
			}
			results.add(pool.submit(() -> {
				start.await();
				return perform(post("/api/v1/payments/" + id + "/confirm").with(payer.bearer())).getResponse().getStatus();
			}));
			start.countDown();
			for (Future<Integer> result : results) {
				assertThat(result.get()).isEqualTo(200);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(successes(id)).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'payment.succeeded' and target_id = ?", id)).isEqualTo(1);
		assertThat(count("select count(*) from payment_transactions where payment_id = ? and outcome = 'SUCCEEDED'", id)).isEqualTo(1);
		assertThat(count("select count(*) from payment_webhook_events where provider_event_id = ?", event)).isEqualTo(1);
	}

	@Test
	void aProviderOutageLeavesTheEventToBeRetriedAndTheRetrySucceeds() throws Exception {
		Persona payer = payer("outage-webhook-payer");
		UUID id = open(payer, 15_000);
		this.provider.succeed(reference(id));
		String event = newEventId();
		String body = this.provider.webhookBody(event, reference(id), "SUCCEEDED", 15_000);
		this.provider.outage(true);
		// 503 so the provider retries; the event is kept as FAILED, the payment unchanged
		assertThat(webhook(body, this.provider.signature(body))).isEqualTo(503);
		assertThat(this.jdbc.queryForObject("select status from payment_webhook_events where provider_event_id = ?", String.class, event))
			.isEqualTo("FAILED");
		assertThat(status(id)).isEqualTo("PENDING");
		// the payer's return meanwhile: the provider cannot be asked, nothing is concluded
		assertThat(confirm(payer, id, 503).get("code").asString()).isEqualTo("payment.provider_unavailable");
		this.provider.outage(false);
		// the provider's retry of the same event is processed this time
		assertThat(webhook(body, this.provider.signature(body))).isEqualTo(200);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(this.jdbc.queryForObject("select status from payment_webhook_events where provider_event_id = ?", String.class, event))
			.isEqualTo("PROCESSED");
		assertThat(successes(id)).isEqualTo(1);
	}

	@Test
	void aLateWebhookAfterThePollerAlreadyConfirmedChangesNothing() throws Exception {
		Persona payer = payer("late-payer");
		UUID id = open(payer, 9_000);
		this.provider.succeed(reference(id));
		this.clock.advance(Duration.ofMinutes(3));
		pollUntilChanged(id);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(signedWebhook(newEventId(), id)).isEqualTo(200);
		assertThat(successes(id)).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'payment.succeeded' and target_id = ?", id)).isEqualTo(1);
	}

	@Test
	void aLateSuccessAfterTheCheckoutExpiredIsStillRecorded() throws Exception {
		Persona payer = payer("late-success-payer");
		UUID id = open(payer, 6_000);
		// the payer never finishes in time: the poller ends the attempt after the checkout time and the grace
		this.clock.advance(Duration.ofMinutes(46));
		pollUntilChanged(id);
		assertThat(status(id)).isEqualTo("CANCELLED");
		// the provider took the money after all and says so: the money is recorded, never lost
		this.provider.succeed(reference(id));
		assertThat(signedWebhook(newEventId(), id)).isEqualTo(200);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(successes(id)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select metadata->>'late' from audit_logs where action = 'payment.succeeded' and target_id = ?",
				String.class, id)).isEqualTo("CANCELLED");
	}

	@Test
	void webhooksForUnknownPaymentsProvidersOrOversizedBodiesAreRefused() throws Exception {
		// a correctly signed notice about a payment this platform never opened: kept as IGNORED, answered 200
		String event = newEventId();
		String body = this.provider.webhookBody(event, "pNeverOpenedByThisPlatform01", "SUCCEEDED", 1);
		assertThat(webhook(body, this.provider.signature(body))).isEqualTo(200);
		assertThat(this.jdbc.queryForObject("select status from payment_webhook_events where provider_event_id = ?", String.class, event))
			.isEqualTo("IGNORED");
		// a provider without an adapter
		assertThat(perform(post("/api/v1/payments/webhooks/NOPE").with(ClientAddress.fromRandom())
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)).getResponse().getStatus()).isEqualTo(404);
		// a body over the limit is refused before its signature is even computed
		String big = "{\"eventId\":\"" + newEventId() + "\",\"pad\":\"" + "x".repeat(70_000) + "\"}";
		assertThat(webhook(big, this.provider.signature(big))).isEqualTo(413);
		// signed, but not a notice we understand
		String odd = "{\"hello\":\"world\"}";
		assertThat(webhook(odd, this.provider.signature(odd))).isEqualTo(401);
		String broken = "{not json";
		assertThat(webhook(broken, this.provider.signature(broken))).isEqualTo(401);
	}

	@Test
	void aBearerTokenIsIgnoredAndTheWebhookFailsClosedWithoutTheRateLimiter() throws Exception {
		Persona payer = payer("bearer-payer");
		UUID id = open(payer, 1_000);
		this.provider.succeed(reference(id));
		String body = this.provider.webhookBody(newEventId(), reference(id), "SUCCEEDED", 1_000);
		// a bearer token neither helps nor hurts: the signature is the only credential
		assertThat(perform(post(WEBHOOK).with(payer.bearer())
			.with(ClientAddress.fromRandom())
			.header("X-Simulated-Signature", "t=1,v1=" + "a".repeat(64))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)).getResponse().getStatus()).isEqualTo(401);
		this.rateLimits.set(State.DOWN);
		try {
			assertThat(webhook(body, this.provider.signature(body))).isEqualTo(503);
			assertThat(status(id)).isEqualTo("PENDING");
		}
		finally {
			this.rateLimits.restore();
		}
		assertThat(webhook(body, this.provider.signature(body))).isEqualTo(200);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
	}

}
