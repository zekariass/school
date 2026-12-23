package com.nemaz.school.tutors;

import java.sql.Connection;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M27 part B, the review of the money paths: an invoice with a payment going on is never replaced, the settlement and a platform
 * administrator's void lock the tutor first and the invoice second (the order every other path uses), the database guards what a paid
 * or voided invoice may become, and the grace notice is sent once per lapse of a run, not once per run.
 */
@IntegrationTest
class TutorListingGuardsTest extends TutorListingTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	JdbcTemplate template;

	@Test
	void anInvoiceWithAPaymentGoingOnIsNotReplacedWhenItIsAskedForAfterItsLastValidDay() throws Exception {
		price(100_000);
		Persona tutor = approved("stale-pay-tutor");
		UUID old = id(invoice(tutor, 201), "id");
		UUID payment = id(startPayment(tutor, old, 201), "id");
		this.clock.advance(Duration.ofDays(15));
		// the checkout is still open at the provider: the invoice stays, nothing is voided or issued, and the answer says why
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", tutor, null, 409))).isEqualTo("billing.payment_in_progress");
		assertThat(invoiceStatus(old)).isEqualTo("ISSUED");
		assertThat(count("select count(*) from platform_invoices where tutor_id = ?", tutor.userId())).isEqualTo(1);
		// the money arrives after all: the original invoice is the one that is paid
		this.provider.succeed(reference(payment));
		confirm(tutor, payment);
		awaitInvoice(old, "PAID");
		assertThat(state(tutor)).isEqualTo("ACTIVE");
	}

	@Test
	void aVoidAndASettlementLockTheTutorBeforeTheInvoiceSoTheyCannotWaitForEachOther() throws Exception {
		price(100_000);
		Persona tutor = approved("lock-tutor");
		UUID invoiceId = id(invoice(tutor, 201), "id");
		UUID payment = payInvoice(tutor, invoiceId);
		try (Connection held = this.template.getDataSource().getConnection()) {
			held.setAutoCommit(false);
			// somebody holds the tutor's profile (as an edit, a review or the lifecycle job does)
			held.createStatement().execute("select 1 from tutor_profiles where user_id = '" + tutor.userId() + "' for update");
			CompletableFuture<JsonNode> voided = CompletableFuture.supplyAsync(() -> {
				try {
					return call(HttpMethod.POST, BILLING + "/invoices/" + invoiceId + "/void", admin(), map("reasonCode", "MISTAKE"), 200);
				}
				catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			});
			// a second delivery of the payment's success, which also has to take the tutor first
			this.tx.executeWithoutResult((status) -> this.publisher.publishEvent(new PaymentSucceeded(payment, "PLATFORM_INVOICE", invoiceId, null, tutor.userId(),
					"SIMULATED", 100_000, CURRENCY, java.time.Instant.now())));
			Thread.sleep(2500);
			// both are waiting for the tutor and neither holds the invoice: taking the invoice's lock does not wait
			assertThat(voided.isDone()).isFalse();
			held.createStatement().execute("set lock_timeout = '1s'");
			held.createStatement().execute("select 1 from platform_invoices where id = '" + invoiceId + "' for update nowait");
			held.rollback();
			assertThat(voided.get(30, TimeUnit.SECONDS).get("status").asString()).isEqualTo("VOID");
		}
		assertThat(invoiceStatus(invoiceId)).isEqualTo("VOID");
	}

	@Test
	void theDatabaseOnlyLetsAnInvoiceBecomePaidFromOpenOrFromExpiredAndFreezesAPaidOne() throws Exception {
		price(100_000);
		Persona tutor = approved("guard-tutor");
		UUID paid = id(invoice(tutor, 201), "id");
		UUID payment = payInvoice(tutor, paid);
		// a paid invoice keeps its payment, its time and its period, and is not marked void without being voided
		for (String change : new String[] { "paid_at = now()", "period_end = period_end + 1", "period_start = period_start + 1", "paid_payment_id = null",
				"void_reason_code = 'EXPIRED', voided_at = now()" }) {
			assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update platform_invoices set " + change + " where id = ?", paid)).as(change).hasMessageContaining("append-only");
		}
		// an invoice the platform voided (not an expiry) is never paid again; one that expired can be
		UUID open = id(invoice(tutor, 201), "id");
		call(HttpMethod.POST, BILLING + "/invoices/" + open + "/void", admin(), map("reasonCode", "OTHER"), 200);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update platform_invoices set status = 'PAID', paid_at = now(), paid_payment_id = ? where id = ?", payment, open))
			.hasMessageContaining("cannot become");
		// and a paid one can only be voided
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update platform_invoices set status = 'ISSUED' where id = ?", paid)).hasMessageContaining("cannot become");
		call(HttpMethod.POST, BILLING + "/invoices/" + paid + "/void", admin(), map("reasonCode", "REFUNDED"), 200);
		assertThat(this.jdbc.queryForObject("select paid_payment_id from platform_invoices where id = ?", UUID.class, paid)).isEqualTo(payment);
		// the settlement ledger refuses edits and deletes
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update platform_invoice_payments set outcome = 'SURPLUS' where payment_id = ?", payment)).hasMessageContaining("append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from platform_invoice_payments where payment_id = ?", payment)).hasMessageContaining("append-only");
	}

	@Test
	void theGraceNoticeIsSentOncePerLapseNotOncePerRun() throws Exception {
		price(100_000);
		Persona tutor = approved("lapse-tutor");
		pay(tutor);
		java.time.Instant end = java.time.Instant.parse(subscription(tutor).get("periodEnd").asString());
		this.clock.moveTo(end.plus(Duration.ofHours(1)));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isEqualTo(1);
		// the tutor pays during the grace: the same run goes on, and when it lapses again the tutor is told again
		pay(tutor);
		JsonNode renewed = subscription(tutor);
		assertThat(renewed.get("state").asString()).isEqualTo("ACTIVE");
		this.clock.moveTo(java.time.Instant.parse(renewed.get("periodEnd").asString()).plus(Duration.ofHours(1)));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isEqualTo(2);
		assertThat(count("select count(*) from subscriptions where tutor_id = ?", tutor.userId())).isEqualTo(1);
	}

}
