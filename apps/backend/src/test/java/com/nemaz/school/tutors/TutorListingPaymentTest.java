package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.billing.application.BillingMaintenance;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * M27 part B: a tutor pays the platform's merchant account through the payment core. Success comes only from the server's own
 * verification with the provider; a payment is idempotent and double-click safe; a failed payment changes nothing; a late or duplicate
 * success is recorded and never applied twice; a price change never touches an invoice that was issued; a reversal takes the period back.
 */
@IntegrationTest
class TutorListingPaymentTest extends TutorListingTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	BillingMaintenance billing;

	@Test
	void aTutorPaysAnInvoiceAndOnlyTheServersVerificationWithTheProviderPaysIt() throws Exception {
		price(150_000);
		Persona tutor = approved("pay-tutor");
		JsonNode invoice = invoice(tutor, 201);
		UUID invoiceId = id(invoice, "id");
		assertThat(invoice.get("status").asString()).isEqualTo("ISSUED");
		assertThat(invoice.get("invoiceNo").asString()).matches("PI-\\d{4}-\\d{6}");
		assertThat(invoice.get("amountMinor").asLong()).isEqualTo(150_000);
		assertThat(invoice.get("standardAmountMinor").asLong()).isEqualTo(150_000);
		assertThat(invoice.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(invoice.get("planCode").asString()).isEqualTo(PLAN);
		assertThat(invoice.get("promotional").asBoolean()).isFalse();
		assertThat(invoice.get("subscriberId").asString()).isEqualTo(tutor.userId().toString());
		// asking again answers the open invoice (same number, same price), not a second one
		JsonNode again = invoice(tutor, 200);
		assertThat(again.get("id").asString()).isEqualTo(invoiceId.toString());

		// the payment takes its amount and currency from the invoice, never from the client
		JsonNode started = call(HttpMethod.POST, "/api/v1/payments", tutor,
				map("payableType", "PLATFORM_INVOICE", "payableId", invoiceId, "amountMinor", 1, "currencyCode", "USD"), 201);
		UUID payment = id(started, "id");
		assertThat(started.get("amountMinor").asLong()).isEqualTo(150_000);
		assertThat(started.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(this.jdbc.queryForObject("select school_id from payments where id = ?", UUID.class, payment)).isNull();
		assertThat(this.jdbc.queryForObject("select platform_invoice_id from payments where id = ?", UUID.class, payment)).isEqualTo(invoiceId);

		// the tutor is back from the checkout before the provider has the money: nothing is paid, the browser decides nothing
		assertThat(confirm(tutor, payment).get("status").asString()).isEqualTo("PENDING");
		assertThat(invoiceStatus(invoiceId)).isEqualTo("ISSUED");
		assertThat(state(tutor)).isEqualTo("NONE");

		this.provider.succeed(reference(payment));
		assertThat(confirm(tutor, payment).get("status").asString()).isEqualTo("SUCCEEDED");
		awaitInvoice(invoiceId, "PAID");
		JsonNode receipt = call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + invoiceId, tutor, null, 200);
		assertThat(receipt.get("status").asString()).isEqualTo("PAID");
		assertThat(receipt.get("paidAt").asString()).isNotBlank();
		assertThat(receipt.get("providerCode").asString()).isEqualTo("SIMULATED");
		assertThat(receipt.get("paymentId").asString()).isEqualTo(payment.toString());
		assertThat(receipt.get("subscriptionId").asString()).isNotBlank();
		JsonNode view = subscription(tutor);
		assertThat(view.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(view.has("openInvoice")).isFalse();
		assertThat(notices(tutor, "TUTOR_LISTING_PAID")).isEqualTo(1);
		// the console's list filters by the tutor and by the country (lower case is accepted); another tutor or country finds nothing
		String country = invoice.get("countryCode").asString();
		JsonNode byTutor = call(HttpMethod.GET, BILLING + "/invoices?subscriberId=" + tutor.userId() + "&countryCode=" + country.toLowerCase(), admin(), null, 200);
		assertThat(byTutor.get("items")).hasSize(1);
		assertThat(byTutor.get("items").get(0).get("id").asString()).isEqualTo(invoiceId.toString());
		assertThat(call(HttpMethod.GET, BILLING + "/invoices?subscriberId=" + UUID.randomUUID(), admin(), null, 200).get("items")).isEmpty();
		assertThat(call(HttpMethod.GET, BILLING + "/invoices?subscriberId=" + tutor.userId() + "&countryCode=ZZ", admin(), null, 200).get("items")).isEmpty();
		assertThat(count("select count(*) from audit_logs where action = 'billing.invoice.paid' and target_id = ?", invoiceId)).isEqualTo(1);
		assertThat(count("select count(*) from platform_invoice_payments where payment_id = ? and outcome = 'APPLIED'", payment)).isEqualTo(1);
		// the list holds it, newest first
		assertThat(call(HttpMethod.GET, SUBSCRIPTION + "/invoices", tutor, null, 200).get("items").get(0).get("id").asString()).isEqualTo(invoiceId.toString());
		// a paid invoice has nothing due
		assertThat(code(startPayment(tutor, invoiceId, 409))).isEqualTo("billing.nothing_due");
	}

	@Test
	void aSecondClickAndTheSameKeyAnswerTheSamePaymentAndTheSuccessIsAppliedOnce() throws Exception {
		price(100_000);
		Persona tutor = approved("double-tutor");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID first = id(startPayment(tutor, invoiceId, 201), "id");
		// a second click while the first checkout is open resumes it (200), it never opens a second checkout
		JsonNode second = startPayment(tutor, invoiceId, 200);
		assertThat(id(second, "id")).isEqualTo(first);
		assertThat(count("select count(*) from payments where platform_invoice_id = ?", invoiceId)).isEqualTo(1);

		this.provider.succeed(reference(first));
		confirm(tutor, first);
		awaitInvoice(invoiceId, "PAID");
		Instant end = Instant.parse(subscription(tutor).get("periodEnd").asString());
		// the success is delivered again (the outbox delivers at least once): nothing changes
		UUID p = first;
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new PaymentSucceeded(p, "PLATFORM_INVOICE", invoiceId, null, tutor.userId(),
				"SIMULATED", 100_000, CURRENCY, Instant.now())));
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(15)).until(() -> count("select count(*) from platform_invoice_payments where payment_id = ?", p) == 1);
		assertThat(Instant.parse(subscription(tutor).get("periodEnd").asString())).isEqualTo(end);
		assertThat(count("select count(*) from subscriptions where tutor_id = ?", tutor.userId())).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'billing.invoice.paid' and target_id = ?", invoiceId)).isEqualTo(1);
	}

	@Test
	void aFailedPaymentLeavesTheInvoiceAndTheSubscriptionAsTheyWereAndTheTutorCanTryAgain() throws Exception {
		price(100_000);
		Persona tutor = approved("failed-tutor");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID failed = id(startPayment(tutor, invoiceId, 201), "id");
		this.provider.fail(reference(failed));
		assertThat(confirm(tutor, failed).get("status").asString()).isEqualTo("FAILED");
		assertThat(invoiceStatus(invoiceId)).isEqualTo("ISSUED");
		assertThat(state(tutor)).isEqualTo("NONE");
		assertThat(count("select count(*) from platform_invoice_payments where invoice_id = ?", invoiceId)).isZero();

		// a second attempt on the same invoice succeeds
		UUID retry = id(startPayment(tutor, invoiceId, 201), "id");
		assertThat(retry).isNotEqualTo(failed);
		this.provider.succeed(reference(retry));
		confirm(tutor, retry);
		awaitInvoice(invoiceId, "PAID");
		assertThat(state(tutor)).isEqualTo("ACTIVE");
		Instant end = Instant.parse(subscription(tutor).get("periodEnd").asString());

		// the provider later reports the first attempt as paid too (money is never lost): recorded as a surplus, applied nowhere
		this.provider.succeed(reference(failed));
		assertThat(confirm(tutor, failed).get("status").asString()).isEqualTo("SUCCEEDED");
		await().atMost(Duration.ofSeconds(30)).until(() -> count("select count(*) from platform_invoice_payments where payment_id = ? and outcome = 'SURPLUS'", failed) == 1);
		assertThat(Instant.parse(subscription(tutor).get("periodEnd").asString())).isEqualTo(end);
		assertThat(count("select count(*) from subscriptions where tutor_id = ?", tutor.userId())).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'billing.invoice.surplus_payment' and target_id = ?", invoiceId)).isEqualTo(1);
		assertThat(invoiceStatus(invoiceId)).isEqualTo("PAID");
	}

	@Test
	void aPriceChangeNeverTouchesAnInvoiceThatWasIssuedOrAPeriodAlreadyPaid() throws Exception {
		price(100_000);
		Persona tutor = approved("change-tutor");
		UUID first = id(invoice(tutor, 201), "id");
		// the platform raises the price from now on
		JsonNode raised = call(HttpMethod.POST, BILLING + "/plans/" + PLAN + "/prices", admin(),
				map("countryCode", COUNTRY, "currencyCode", CURRENCY, "amountMinor", 180_000, "kind", "STANDARD",
						"effectiveFrom", this.clock.instant().plusSeconds(1).toString()),
				201);
		assertThat(raised.get("amountMinor").asLong()).isEqualTo(180_000);
		this.clock.advance(Duration.ofSeconds(5));
		// the open invoice stays at the price it was issued at, in the database as well
		assertThat(call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + first, tutor, null, 200).get("amountMinor").asLong()).isEqualTo(100_000);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update platform_invoices set amount_minor = 180000 where id = ?", first)).hasMessageContaining("append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update platform_invoices set price_id = (select id from plan_prices where amount_minor = 180000) where id = ?",
				first)).hasMessageContaining("append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from platform_invoices where id = ?", first)).hasMessageContaining("append-only");
		UUID payment = id(startPayment(tutor, first, 201), "id");
		assertThat(this.jdbc.queryForObject("select amount_minor from payments where id = ?", Long.class, payment)).isEqualTo(100_000);
		this.provider.succeed(reference(payment));
		confirm(tutor, payment);
		awaitInvoice(first, "PAID");
		// the next invoice is at the new price; the paid one is unchanged
		UUID second = id(invoice(tutor, 201), "id");
		assertThat(call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + second, tutor, null, 200).get("amountMinor").asLong()).isEqualTo(180_000);
		assertThat(call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + first, tutor, null, 200).get("amountMinor").asLong()).isEqualTo(100_000);
		assertThat(this.jdbc.queryForObject("select count(*) from plan_prices where plan_id = (select id from subscription_plans where code = 'TUTOR_PRO')",
				Integer.class)).isEqualTo(2);
	}

	@Test
	void anUnpaidInvoiceExpiresAndTheNextOneIsIssuedAtTheCurrentPriceWhileALatePaymentIsStillAccepted() throws Exception {
		price(100_000);
		Persona tutor = approved("expire-tutor");
		UUID old = id(invoice(tutor, 201), "id");
		call(HttpMethod.POST, BILLING + "/plans/" + PLAN + "/prices", admin(), map("countryCode", COUNTRY, "currencyCode", CURRENCY, "amountMinor", 130_000,
				"kind", "STANDARD", "effectiveFrom", this.clock.instant().plusSeconds(1).toString()), 201);
		this.clock.advance(Duration.ofDays(15).plusSeconds(5));
		// past its last valid day: it cannot be paid any more, then the job voids it
		assertThat(code(startPayment(tutor, old, 409))).isEqualTo("billing.invoice_expired");
		this.billing.expireInvoicesJob();
		assertThat(invoiceStatus(old)).isEqualTo("VOID");
		assertThat(this.jdbc.queryForObject("select void_reason_code from platform_invoices where id = ?", String.class, old)).isEqualTo("EXPIRED");
		assertThat(code(startPayment(tutor, old, 404))).isEqualTo("payment.payable_not_found");
		JsonNode fresh = invoice(tutor, 201);
		assertThat(fresh.get("amountMinor").asLong()).isEqualTo(130_000);
		assertThat(fresh.get("id").asString()).isNotEqualTo(old.toString());
	}

	@Test
	void askingAfterTheLastValidDayIssuesANewInvoiceWithoutWaitingForTheJob() throws Exception {
		price(100_000);
		Persona tutor = approved("stale-tutor");
		UUID old = id(invoice(tutor, 201), "id");
		this.clock.advance(Duration.ofDays(15));
		JsonNode fresh = invoice(tutor, 201);
		assertThat(fresh.get("id").asString()).isNotEqualTo(old.toString());
		assertThat(invoiceStatus(old)).isEqualTo("VOID");
		assertThat(count("select count(*) from platform_invoices where tutor_id = ? and status = 'ISSUED'", tutor.userId())).isEqualTo(1);
	}

	@Test
	void aLateVerifiedSuccessOfAnExpiredInvoiceIsStillAppliedBecauseMoneyIsNeverLost() throws Exception {
		price(100_000);
		Persona tutor = approved("late-tutor");
		Persona family = family("late-family");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID payment = id(startPayment(tutor, invoiceId, 201), "id");
		// the checkout is abandoned and ends unpaid, then the invoice expires and is voided by the job
		this.clock.advance(Duration.ofHours(1));
		assertThat(confirm(tutor, payment).get("status").asString()).isEqualTo("CANCELLED");
		this.clock.advance(Duration.ofDays(15));
		this.billing.expireInvoicesJob();
		assertThat(invoiceStatus(invoiceId)).isEqualTo("VOID");
		assertThat(visible(family, tutor)).isFalse();
		// the provider reports the money after all: it is applied to the invoice it was for
		this.provider.succeed(reference(payment));
		assertThat(confirm(tutor, payment).get("status").asString()).isEqualTo("SUCCEEDED");
		awaitInvoice(invoiceId, "PAID");
		assertThat(state(tutor)).isEqualTo("ACTIVE");
		assertThat(visible(family, tutor)).isTrue();
		assertThat(count("select count(*) from platform_invoice_payments where payment_id = ? and outcome = 'APPLIED'", payment)).isEqualTo(1);
	}

	@Test
	void aPaymentThatIsStillOpenKeepsItsInvoiceFromExpiring() throws Exception {
		price(100_000);
		Persona tutor = approved("open-tutor");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID payment = id(startPayment(tutor, invoiceId, 201), "id");
		this.clock.advance(Duration.ofDays(15));
		this.billing.expireInvoicesJob();
		assertThat(invoiceStatus(invoiceId)).isEqualTo("ISSUED");
		assertThat(payment).isNotNull();
	}

	@Test
	void aReversalTakesBackThePeriodItBoughtAndEndsAListingThatHasNothingPaidLeft() throws Exception {
		price(100_000);
		Persona tutor = approved("reverse-tutor");
		Persona family = family("reverse-family");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		payInvoice(tutor, invoiceId);
		assertThat(visible(family, tutor)).isTrue();
		// only a platform administrator reverses (a tutor and a plain account are refused)
		call(HttpMethod.POST, BILLING + "/invoices/" + invoiceId + "/void", tutor, map("reasonCode", "REFUNDED"), 403);
		call(HttpMethod.POST, BILLING + "/invoices/" + invoiceId + "/void", admin(), map("reasonCode", "REFUNDED"), 200);
		assertThat(invoiceStatus(invoiceId)).isEqualTo("VOID");
		assertThat(this.jdbc.queryForObject("select status from subscriptions where tutor_id = ?", String.class, tutor.userId())).isEqualTo("CANCELLED");
		assertThat(visible(family, tutor)).isFalse();
		assertThat(state(tutor)).isEqualTo("EXPIRED");
		assertThat(notices(tutor, "TUTOR_LISTING_EXPIRED")).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'billing.invoice.reverse' and target_id = ?", invoiceId)).isEqualTo(1);
		assertThat(code(call(HttpMethod.POST, BILLING + "/invoices/" + invoiceId + "/void", admin(), map("reasonCode", "REFUNDED"), 409))).isEqualTo("billing.invoice_void");
		// the tutor can subscribe again
		pay(tutor);
		assertThat(visible(family, tutor)).isTrue();
		// reversing a renewal shortens the run by one period and keeps the listing
		UUID renewal = id(invoice(tutor, 201), "id");
		payInvoice(tutor, renewal);
		Instant doubled = Instant.parse(subscription(tutor).get("periodEnd").asString());
		call(HttpMethod.POST, BILLING + "/invoices/" + renewal + "/void", admin(), map("reasonCode", "MISTAKE"), 200);
		JsonNode shortened = subscription(tutor);
		assertThat(Instant.parse(shortened.get("periodEnd").asString())).isBefore(doubled.minus(Duration.ofDays(27)));
		assertThat(shortened.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(visible(family, tutor)).isTrue();
		// voiding an open invoice just cancels it
		UUID open = id(invoice(tutor, 201), "id");
		call(HttpMethod.POST, BILLING + "/invoices/" + open + "/void", admin(), map("reasonCode", "OTHER"), 200);
		assertThat(code(startPayment(tutor, open, 404))).isEqualTo("payment.payable_not_found");
	}

	@Test
	void onlyTheTutorSeesAndPaysTheirOwnInvoices() throws Exception {
		price(100_000);
		Persona tutor = approved("own-tutor");
		Persona other = approved("own-other");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		// another tutor, a family, a school administrator and a student see nothing of it
		for (Persona stranger : new Persona[] { other, family("own-family"), this.personas.get(com.nemaz.school.support.Personas.Name.PLAIN_USER),
				this.personas.get(com.nemaz.school.support.Personas.Name.SCHOOL_ADMIN_A), this.personas.get(com.nemaz.school.support.Personas.Name.STUDENT_A1),
				this.personas.get(com.nemaz.school.support.Personas.Name.GUARDIAN_A1) }) {
			call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + invoiceId, stranger, null, 404);
			assertThat(code(startPayment(stranger, invoiceId, 404))).isEqualTo("payment.payable_not_found");
		}
		assertThat(call(HttpMethod.GET, SUBSCRIPTION + "/invoices", other, null, 200).get("items")).isEmpty();
		call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + invoiceId, null, null, 401);
		// the platform's list is for platform administrators only
		call(HttpMethod.GET, BILLING + "/invoices", tutor, null, 403);
		call(HttpMethod.GET, BILLING + "/invoices/" + invoiceId, tutor, null, 403);
		assertThat(call(HttpMethod.GET, BILLING + "/invoices?subscriberType=TUTOR&limit=5", admin(), null, 200).get("items").size()).isPositive();
		// a suspended tutor is not taken money from
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/suspend", reviewer("own-r"), map("reasonCode", "OTHER"), 204);
		assertThat(code(startPayment(tutor, invoiceId, 404))).isEqualTo("payment.payable_not_found");
	}

	@Test
	void tutorPaymentsGoToThePlatformNeverToASchoolAndTheRateLimitFailsClosed() throws Exception {
		price(100_000);
		Persona tutor = approved("platform-tutor");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID payment = id(startPayment(tutor, invoiceId, 201), "id");
		assertThat(this.jdbc.queryForObject("select school_id from payments where id = ?", UUID.class, payment)).isNull();
		assertThat(this.jdbc.queryForObject("select payable_type from payments where id = ?", String.class, payment)).isEqualTo("PLATFORM_INVOICE");
		// the provider is the one the tutor's country enables (data), not a school's
		assertThat(this.jdbc.queryForObject("select provider_code from payments where id = ?", String.class, payment)).isEqualTo("SIMULATED");
		this.rateLimits.set(com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State.DOWN);
		call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 503);
	}

}
