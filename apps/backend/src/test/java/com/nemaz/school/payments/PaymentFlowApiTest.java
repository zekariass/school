package com.nemaz.school.payments;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.FakePayableSource;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The payer's side of the payment core (M22a): start, resume, read and confirm a payment; the rules that keep it off and
 * single; the success redirect without a webhook; a provider outage while opening a checkout.
 */
@IntegrationTest
class PaymentFlowApiTest extends PaymentTestSupport {

	@Test
	void aPaymentOpensACheckoutWithTheOwnersAmountAndOnlyTheProviderConfirmsIt() throws Exception {
		Persona payer = payer("flow-payer");
		UUID payable = payable(payer, 125_000);
		JsonNode created = initiate(payer, payable, 201);
		UUID id = UUID.fromString(created.get("id").asString());
		assertThat(created.get("status").asString()).isEqualTo("PENDING");
		assertThat(created.get("amountMinor").asLong()).isEqualTo(125_000);
		assertThat(created.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(created.get("providerCode").asString()).isEqualTo("SIMULATED");
		assertThat(created.get("checkoutUrl").asString()).startsWith("https://checkout.simulated.invalid/pay/");
		assertThat(created.get("needsReview").asBoolean()).isFalse();
		assertThat(count("select count(*) from audit_logs where action = 'payment.initiated' and target_id = ?", id)).isEqualTo(1);
		assertThat(count("select count(*) from payment_transactions where payment_id = ? and transaction_type = 'CHARGE'", id)).isEqualTo(1);

		// the payer comes back from checkout before the provider has the money: still pending, nothing invented
		JsonNode early = confirm(payer, id, 200);
		assertThat(early.get("status").asString()).isEqualTo("PENDING");
		assertThat(successes(id)).isZero();

		// the success redirect without any webhook: the server asks the provider and records the success itself
		this.provider.succeed(reference(id));
		JsonNode done = confirm(payer, id, 200);
		assertThat(done.get("status").asString()).isEqualTo("SUCCEEDED");
		assertThat(done.has("checkoutUrl")).isFalse();
		assertThat(done.get("completedAt")).isNotNull();
		assertThat(verification(id)).isEqualTo("VERIFIED");
		assertThat(successes(id)).isEqualTo(1);
		PaymentSucceeded event = this.events.of(PaymentSucceeded.class).stream().filter((e) -> e.paymentId().equals(id)).findFirst().orElseThrow();
		assertThat(event.payableType()).isEqualTo(FakePayableSource.TYPE);
		assertThat(event.payableId()).isEqualTo(payable);
		assertThat(event.payerId()).isEqualTo(payer.userId());
		assertThat(event.amountMinor()).isEqualTo(125_000);
		assertThat(count("select count(*) from audit_logs where action = 'payment.succeeded' and target_id = ?", id)).isEqualTo(1);

		// asking again changes nothing and does not ask the provider again
		int queries = this.provider.statusQueries();
		assertThat(confirm(payer, id, 200).get("status").asString()).isEqualTo("SUCCEEDED");
		assertThat(this.provider.statusQueries()).isEqualTo(queries);
		assertThat(successes(id)).isEqualTo(1);
		assertThat(view(payer, id, 200).get("status").asString()).isEqualTo("SUCCEEDED");
	}

	@Test
	void onlyThePayerSeesOrConfirmsAPayment() throws Exception {
		Persona payer = payer("owner-payer");
		Persona other = payer("other-person");
		UUID id = open(payer, 5_000);
		assertThat(view(other, id, 404).get("code").asString()).isEqualTo("payment.not_found");
		assertThat(confirm(other, id, 404).get("code").asString()).isEqualTo("payment.not_found");
		assertThat(view(other, UUID.randomUUID(), 404).get("code").asString()).isEqualTo("payment.not_found");
		// another person cannot start paying the same payable either: it does not exist for them
		UUID payable = this.jdbc.queryForObject("select payable_id from payments where id = ?", UUID.class, id);
		assertThat(initiate(other, payable, 404).get("code").asString()).isEqualTo("payment.payable_not_found");
		assertThat(perform(post("/api/v1/payments/" + id + "/confirm")).getResponse().getStatus()).isEqualTo(401);
	}

	@Test
	void oneLiveAttemptPerPayableIsResumedByItsPayerAndIdempotentPerKey() throws Exception {
		Persona payer = payer("resume-payer");
		UUID payable = payable(payer, 9_900);
		JsonNode first = initiate(payer, payable, "key-1", 201);
		JsonNode again = initiate(payer, payable, "key-1", 201);
		assertThat(again.get("id")).isEqualTo(first.get("id"));
		// a new attempt (new key) while the first is open resumes it instead of opening a second checkout
		JsonNode resumed = initiate(payer, payable, "key-2", 200);
		assertThat(resumed.get("id")).isEqualTo(first.get("id"));
		assertThat(resumed.get("checkoutUrl").asString()).isEqualTo(first.get("checkoutUrl").asString());
		assertThat(count("select count(*) from payments where payable_id = ?", payable)).isEqualTo(1);

		// once paid, the same payable cannot be started again through the core while the owner still offers it
		UUID id = UUID.fromString(first.get("id").asString());
		this.provider.succeed(reference(id));
		confirm(payer, id, 200);
		assertThat(initiate(payer, payable, "key-3", 201).get("status").asString()).isEqualTo("PENDING");
		// (the fake owner keeps answering the same amount: a real owner answers what is still due, M31b)
	}

	@Test
	void anAttemptThatSucceedsWhileTheOwnerIsAskedMakesTheNewAttemptAlreadyPaid() throws Exception {
		Persona payer = payer("stale-payer");
		UUID payable = payable(payer, 7_700);
		UUID id = UUID.fromString(initiate(payer, payable, "stale-1", 201).get("id").asString());
		this.provider.succeed(reference(id));
		// the provider's success is recorded (through the payer's own confirm, on another thread) after the core looked at the live
		// attempt and while the owner is being asked: the owner's answer still offers the amount, but it is already paid
		ExecutorService other = Executors.newSingleThreadExecutor();
		try {
			this.payables.onNextResolve(() -> {
				try {
					other.submit(() -> confirm(payer, id, 200)).get(30, TimeUnit.SECONDS);
				}
				catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			});
			assertThat(initiate(payer, payable, "stale-2", 409).get("code").asString()).isEqualTo("payment.already_paid");
		}
		finally {
			other.shutdownNow();
		}
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(count("select count(*) from payments where payable_id = ?", payable)).isEqualTo(1);
	}

	@Test
	void aSecondPayerIsRefusedWhileAnAttemptIsOpen() throws Exception {
		Persona first = payer("first-guardian");
		Persona second = payer("second-guardian");
		// one payable that two adults may pay (two guardians of one child)
		UUID shared = this.payables.payable(first.userId(), null, COUNTRY, 4_000, CURRENCY);
		this.payables.allow(shared, second.userId());
		UUID id = UUID.fromString(initiate(first, shared, 201).get("id").asString());
		// the live-attempt rule is per payable: no parallel checkout, so the child's fee cannot be paid twice at once
		assertThat(initiate(second, shared, 409).get("code").asString()).isEqualTo("payment.in_progress");
		assertThat(count("select count(*) from payments where payable_id = ?", shared)).isEqualTo(1);
		// once the first attempt ended unpaid, the second guardian may start one
		this.provider.fail(reference(id));
		confirm(first, id, 200);
		assertThat(status(id)).isEqualTo("FAILED");
		assertThat(initiate(second, shared, 201).get("status").asString()).isEqualTo("PENDING");
	}

	@Test
	void anExpiredUnpaidAttemptIsEndedBeforeANewOneOpens() throws Exception {
		Persona payer = payer("expired-payer");
		UUID payable = payable(payer, 3_000);
		UUID first = UUID.fromString(initiate(payer, payable, 201).get("id").asString());
		this.clock.advance(Duration.ofMinutes(31));
		JsonNode second = initiate(payer, payable, 201);
		assertThat(second.get("id").asString()).isNotEqualTo(first.toString());
		assertThat(status(first)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select failure_reason from payments where id = ?", String.class, first)).isEqualTo("EXPIRED");
		assertThat(this.events.of(PaymentFailed.class).stream().filter((e) -> e.paymentId().equals(first))).hasSize(1);
	}

	@Test
	void paymentsAreOffForASchoolUntilTheFeatureIsOnAndNeedAnEnabledProvider() throws Exception {
		Persona payer = payer("school-payer");
		UUID plain = this.personas.newSchool("Payments off school");
		UUID off = this.payables.payable(payer.userId(), plain, COUNTRY, 1_000, CURRENCY);
		assertThat(initiate(payer, off, 404).get("code").asString()).isEqualTo("payment.payable_not_found");
		assertThat(count("select count(*) from payments where payable_id = ?", off)).isZero();

		UUID school = schoolWithPayments("Payments on school");
		UUID on = this.payables.payable(payer.userId(), school, COUNTRY, 1_000, CURRENCY);
		JsonNode payment = initiate(payer, on, 201);
		assertThat(this.jdbc.queryForObject("select school_id from payments where id = ?", UUID.class,
				UUID.fromString(payment.get("id").asString()))).isEqualTo(school);

		// a country with no enabled provider: nothing can be paid online
		UUID kenya = this.payables.payable(payer.userId(), null, "KE", 1_000, "KES");
		assertThat(initiate(payer, kenya, 422).get("code").asString()).isEqualTo("payment.no_provider");
		// a provider switched off for the country by an operator
		this.jdbc.update("update country_payment_providers set is_enabled = false where country_code = ?", COUNTRY);
		assertThat(initiate(payer, payable(payer, 500), 422).get("code").asString()).isEqualTo("payment.no_provider");
	}

	@Test
	void theRequestNeverCarriesTheAmountAndUnknownTypesDoNotExist() throws Exception {
		Persona payer = payer("shape-payer");
		UUID payable = payable(payer, 7_700);
		// an amount in the request is not part of the contract: the owner's amount is used
		var result = perform(post("/api/v1/payments").with(payer.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"payableType\":\"TEST_CHARGE\",\"payableId\":\"" + payable + "\",\"amountMinor\":1,\"currencyCode\":\"USD\"}"));
		assertThat(result.getResponse().getStatus()).isEqualTo(201);
		JsonNode body = this.json.readTree(result.getResponse().getContentAsString());
		assertThat(body.get("amountMinor").asLong()).isEqualTo(7_700);
		assertThat(body.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(perform(post("/api/v1/payments").with(payer.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"payableType\":\"SCHOOL_INVOICE\",\"payableId\":\"" + payable + "\"}")).getResponse().getStatus()).isEqualTo(404);
		assertThat(perform(post("/api/v1/payments").with(payer.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"payableType\":\"bad type\",\"payableId\":\"" + payable + "\"}")).getResponse().getStatus()).isEqualTo(400);
	}

	@Test
	void aProviderOutageWhileOpeningACheckoutIsRetriedWithTheSameAttempt() throws Exception {
		Persona payer = payer("outage-payer");
		UUID payable = payable(payer, 2_500);
		this.provider.outage(true);
		assertThat(initiate(payer, payable, "outage-key", 503).get("code").asString()).isEqualTo("payment.provider_unavailable");
		assertThat(this.jdbc.queryForObject("select status from payments where payable_id = ?", String.class, payable)).isEqualTo("INITIATED");
		this.provider.outage(false);
		JsonNode retried = initiate(payer, payable, "outage-key", 200);
		assertThat(retried.get("status").asString()).isEqualTo("PENDING");
		assertThat(retried.get("checkoutUrl")).isNotNull();
		assertThat(count("select count(*) from payments where payable_id = ?", payable)).isEqualTo(1);
	}

	@Test
	void startingAndConfirmingFailClosedWithoutTheRateLimiter() throws Exception {
		Persona payer = payer("limiter-payer");
		UUID id = open(payer, 1_200);
		this.rateLimits.set(State.DOWN);
		try {
			assertThat(confirm(payer, id, 503).get("code").asString()).isEqualTo("rate_limit.unavailable");
			assertThat(initiate(payer, payable(payer, 100), 503).get("code").asString()).isEqualTo("rate_limit.unavailable");
		}
		finally {
			this.rateLimits.restore();
		}
	}

	@Test
	void paymentTransactionsAreAppendOnly() throws Exception {
		Persona payer = payer("ledger-payer");
		UUID id = open(payer, 800);
		UUID tx = this.jdbc.queryForObject("select id from payment_transactions where payment_id = ?", UUID.class, id);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update payment_transactions set amount_minor = 1 where id = ?", tx))
			.hasMessageContaining("payment_transactions is append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from payment_transactions where id = ?", tx))
			.hasMessageContaining("payment_transactions is append-only");
		assertThat(count("select count(*) from payment_transactions where id = ?", tx)).isEqualTo(1);
	}

	@Test
	void theDatabaseRefusesASuccessWithoutVerification() throws Exception {
		Persona payer = payer("check-payer");
		UUID id = open(payer, 600);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update payments set status = 'SUCCEEDED', completed_at = now() where id = ?", id))
			.hasMessageContaining("ck_payments_success_verified");
		assertThat(status(id)).isEqualTo("PENDING");
	}

}
