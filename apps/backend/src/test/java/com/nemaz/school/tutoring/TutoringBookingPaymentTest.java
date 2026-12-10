package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;

/**
 * M46 money in: a hold is paid through the payment core and the simulated provider (success only from the server's verification), the
 * commission rate is copied when paid, a success is settled once however often it is delivered, a late success re-confirms a free slot or
 * is refunded when the slot was taken, a failure leaves the hold; cancellations inside and outside the free window; refunds are
 * recorded by finance with a second person above the threshold.
 */
@IntegrationTest
class TutoringBookingPaymentTest extends BookingTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	@Test
	void aHoldIsPaidThroughTheCoreConfirmedOnceWithTheCommissionCopiedAndBothSidesAreTold() throws Exception {
		Tutor tutor = tutor("pay-tutor");
		Persona family = adult("pay-family");
		UUID booking = held(family, learner(family, "Payer"), tutor, at(3, 10));
		// another adult cannot pay it (the core answers 404 for a payable this payer may not pay)
		Persona stranger = adult("pay-stranger");
		assertThat(code(startPayment(stranger, booking, 404))).isEqualTo("payment.payable_not_found");
		JsonNode started = startPayment(family, booking, 201);
		UUID payment = id(started);
		assertThat(started.get("amountMinor").asLong()).isEqualTo(35_000);
		assertThat(started.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(this.jdbc.queryForObject("select tutoring_booking_id from payments where id = ?", UUID.class, payment)).isEqualTo(booking);
		assertThat(this.jdbc.queryForObject("select school_id from payments where id = ?", UUID.class, payment)).isNull();
		// back from checkout before the provider has the money: nothing changes
		assertThat(call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200).get("status").asString()).isEqualTo("PENDING");
		assertThat(status(booking)).isEqualTo("HELD");
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		awaitStatus(booking, "CONFIRMED");
		assertThat(this.jdbc.queryForObject("select commission_bps from tutoring_bookings where id = ?", Integer.class, booking)).isEqualTo(1500);
		assertThat(this.jdbc.queryForObject("select payment_id from tutoring_bookings where id = ?", UUID.class, booking)).isEqualTo(payment);
		assertThat(this.jdbc.queryForObject("select expires_at from tutor_time_blocks where source_id = ?", Timestamp.class, booking)).isNull();
		assertThat(notices(family.userId(), "TUTORING_BOOKING_CONFIRMED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_LESSON_BOOKED")).isEqualTo(1);
		// a later change of the rate never touches a paid booking
		set("tutoring.commission_bps", 2000);
		assertThat(this.jdbc.queryForObject("select commission_bps from tutoring_bookings where id = ?", Integer.class, booking)).isEqualTo(1500);
		// a paid booking has nothing due; the tutor now sees the lesson with the learner's first name and age band only
		assertThat(code(startPayment(family, booking, 409))).isEqualTo("tutoring.nothing_due");
		JsonNode lesson = call(HttpMethod.GET, LESSONS + "/" + booking, tutor.persona(), null, 200);
		assertThat(lesson.get("learner").get("firstName").asString()).isEqualTo("Payer");
		assertThat(lesson.get("learner").get("ageBand").asString()).isEqualTo("AGE_10_TO_12");
		assertThat(lesson.toString()).doesNotContain(family.userId().toString());
		// the same success delivered again changes nothing (no second notice, no refund)
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new PaymentSucceeded(payment, "TUTORING_BOOKING", booking, null, family.userId(),
				"SIMULATED", 35_000, "ETB", Instant.now())));
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(15))
			.until(() -> notices(family.userId(), "TUTORING_BOOKING_CONFIRMED") == 1 && count("select count(*) from tutoring_refunds where booking_id = ?", booking) == 0);
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.booking.confirm' and target_id = ?", booking)).isEqualTo(1);
	}

	@Test
	void aSecondSuccessForAPaidBookingIsRefundedOnItsOwn() throws Exception {
		Tutor tutor = tutor("dup-tutor");
		Persona family = adult("dup-family");
		UUID booking = booked(family, learner(family, "Twice"), tutor, at(3, 10));
		UUID second = Ids.newId();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status, verification_status,
				                      merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TUTORING_BOOKING', ?, 'ET', ?, 'SIMULATED', 35000, 'ETB', 'SUCCEEDED', 'VERIFIED', ?, ?, now(), now() + interval '1 hour', now())""",
				second, booking, family.userId(), "dupref" + second.toString().replace("-", ""), "dup-" + second);
		this.payments.settle(second, booking, 35_000, "ETB");
		this.payments.settle(second, booking, 35_000, "ETB");
		assertThat(status(booking)).isEqualTo("CONFIRMED");
		assertThat(count("select count(*) from tutoring_refunds where payment_id = ? and reason_code = 'DUPLICATE_PAYMENT' and amount_minor = 35000", second))
			.isEqualTo(1);
		assertThat(count("select count(*) from tutoring_refunds where booking_id = ?", booking)).isEqualTo(1);
	}

	@Test
	void aFailedPaymentLeavesTheHoldAndALateSuccessConfirmsAFreeSlot() throws Exception {
		Tutor tutor = tutor("late-tutor");
		Persona family = adult("late-family");
		UUID booking = held(family, learner(family, "Late"), tutor, at(3, 10));
		UUID failed = id(startPayment(family, booking, 201));
		this.provider.fail(reference(failed));
		call(HttpMethod.POST, "/api/v1/payments/" + failed + "/confirm", family, null, 200);
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(family.userId(), "TUTORING_PAYMENT_FAILED") == 1);
		assertThat(status(booking)).isEqualTo("HELD");
		// a second attempt; the hold runs out before the provider confirms
		UUID payment = id(startPayment(family, booking, 201));
		this.clock.advance(Duration.ofMinutes(16));
		assertThat(this.jobs.expireHolds()).isGreaterThanOrEqualTo(1);
		assertThat(status(booking)).isEqualTo("EXPIRED");
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		// the slot is still free: the lesson is the family's again
		awaitStatus(booking, "CONFIRMED");
		assertThat(count("select count(*) from tutor_time_blocks where source_id = ? and active", booking)).isEqualTo(1);
		assertThat(count("select count(*) from tutoring_refunds where booking_id = ?", booking)).isZero();
	}

	@Test
	void aLateSuccessForASlotSomebodyTookIsRefundedNeverTwoLessonsInOneSlot() throws Exception {
		Tutor tutor = tutor("taken-tutor");
		Persona family = adult("taken-family");
		Instant start = at(3, 10);
		UUID booking = held(family, learner(family, "Slow"), tutor, start);
		UUID payment = id(startPayment(family, booking, 201));
		this.clock.advance(Duration.ofMinutes(16));
		Persona other = adult("taken-other");
		UUID otherBooking = held(other, learner(other, "Fast"), tutor, start);
		assertThat(status(booking)).isEqualTo("EXPIRED");
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		awaitStatus(booking, "REFUNDED");
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where payment_id = ?", String.class, payment)).isEqualTo("LATE_PAYMENT_SLOT_GONE");
		assertThat(this.jdbc.queryForObject("select status from tutoring_refunds where payment_id = ?", String.class, payment)).isEqualTo("REQUESTED");
		assertThat(status(otherBooking)).isEqualTo("HELD");
		assertThat(count("select count(*) from tutor_time_blocks where tutor_id = ? and active", tutor.id())).isEqualTo(1);
		JsonNode view = call(HttpMethod.GET, BOOKINGS + "/" + booking, family, null, 200);
		assertThat(view.get("refund").get("status").asString()).isEqualTo("REQUESTED");
		assertThat(view.get("refund").get("amountMinor").asLong()).isEqualTo(35_000);
	}

	@Test
	void theFamilyCancelsFreelyUntilTheWindowAndTheTutorAlwaysBothAFullRefund() throws Exception {
		Tutor tutor = tutor("cancel-tutor");
		Persona family = adult("cancel-family");
		UUID learner = learner(family, "Cancel");
		Instant start = at(3, 10);
		UUID booking = booked(family, learner, tutor, start);
		// a second earlier than 24 hours before is free; a second later is not
		this.clock.moveTo(start.minus(Duration.ofHours(24)).plusSeconds(1));
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "SCHEDULE_CHANGE"), 409)))
			.isEqualTo("tutoring.cancel_window_passed");
		this.clock.moveTo(start.minus(Duration.ofHours(24)).minusSeconds(5));
		JsonNode cancelled = call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "SCHEDULE_CHANGE"), 200);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.get("cancellation").get("byRole").asString()).isEqualTo("FAMILY");
		assertThat(cancelled.get("refund").get("status").asString()).isEqualTo("REQUESTED");
		assertThat(count("select count(*) from tutor_time_blocks where source_id = ? and active", booking)).isZero();
		assertThat(notices(tutor.id(), "TUTORING_LESSON_CANCELLED")).isEqualTo(1);
		assertThat(notices(family.userId(), "TUTORING_LESSON_CANCELLED")).isZero();
		// cancelling twice is refused
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "SCHEDULE_CHANGE"), 409);
		// the tutor cancels a lesson an hour away: allowed, a full refund, counted on the tutor
		this.clock.reset();
		UUID second = booked(family, learner, tutor, at(4, 10));
		this.clock.moveTo(at(4, 9));
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + second + "/cancel", family, map("reasonCode", "OTHER"), 409))).isEqualTo("tutoring.cancel_window_passed");
		JsonNode tutorView = call(HttpMethod.POST, LESSONS + "/" + second + "/cancel", tutor.persona(), map("reasonCode", "TUTOR_UNAVAILABLE"), 200);
		// the tutor gets the tutor's view: no payment, refund, dispute or booking adult
		assertThat(tutorView.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(tutorView.has("paymentId") || tutorView.has("refund") || tutorView.has("dispute")).isFalse();
		assertThat(tutorView.toString()).doesNotContain(family.userId().toString());
		// the tutor gives no family's code, a family no tutor's, nobody the system's
		assertThat(code(call(HttpMethod.POST, LESSONS + "/" + second + "/cancel", tutor.persona(), map("reasonCode", "SCHEDULE_CHANGE"), 400))).isEqualTo("tutoring.cancel_reason_invalid");
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + second + "/cancel", family, map("reasonCode", "ACCOUNT_ERASED"), 400))).isEqualTo("tutoring.cancel_reason_invalid");
		// the tutor cancels through the lesson, not the family's booking
		call(HttpMethod.POST, BOOKINGS + "/" + second + "/cancel", tutor.persona(), map("reasonCode", "OTHER"), 404);
		assertThat(status(second)).isEqualTo("CANCELLED");
		assertThat(notices(family.userId(), "TUTORING_LESSON_CANCELLED")).isEqualTo(1);
		JsonNode ops = call(HttpMethod.GET, PLATFORM + "/bookings/" + second, admin("cancel-ops"), null, 200);
		assertThat(ops.get("tutorCancellations").asLong()).isEqualTo(1);
		assertThat(ops.get("cancellation").get("byRole").asString()).isEqualTo("TUTOR");
		// another adult cannot cancel
		call(HttpMethod.POST, BOOKINGS + "/" + second + "/cancel", adult("cancel-stranger"), map("reasonCode", "OTHER"), 404);
	}

	@Test
	void financeApprovesAndRecordsARefundWithASecondPersonAboveTheThreshold() throws Exception {
		Tutor tutor = tutor("refund-tutor");
		Persona family = adult("refund-family");
		UUID booking = booked(family, learner(family, "Refund"), tutor, at(3, 10));
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "NO_LONGER_NEEDED"), 200);
		UUID refund = this.jdbc.queryForObject("select id from tutoring_refunds where booking_id = ?", UUID.class, booking);
		set("tutoring.refund_second_approval_minor", 10_000);
		Persona first = admin("refund-first");
		Persona second = admin("refund-second");
		JsonNode listed = call(HttpMethod.GET, PLATFORM + "/refunds?status=REQUESTED", first, null, 200);
		assertThat(listed.get("items").valueStream().map((r) -> r.get("id").asString())).contains(refund.toString());
		// recording before approval is refused; approving twice too
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", first, map("returnReference", "TRX-1"), 409)))
			.isEqualTo("tutoring.refund_invalid_state");
		JsonNode approved = call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/approve", first, null, 200);
		assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
		assertThat(approved.get("secondPersonRequired").asBoolean()).isTrue();
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/approve", first, null, 409);
		// above the threshold the approver does not record it
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", first, map("returnReference", "TRX-1"), 409)))
			.isEqualTo("tutoring.refund_second_person");
		// a reference of blanks is no reference
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", second, map("returnReference", "   "), 400)))
			.isEqualTo("tutoring.refund_reference_invalid");
		JsonNode recorded = call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", second, map("returnReference", "  TRX-1 "), 200);
		assertThat(recorded.get("status").asString()).isEqualTo("RECORDED");
		assertThat(recorded.get("returnReference").asString()).isEqualTo("TRX-1");
		assertThat(status(booking)).isEqualTo("REFUNDED");
		assertThat(notices(family.userId(), "TUTORING_REFUND_RECORDED")).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action in ('tutoring.refund.approve', 'tutoring.refund.record') and target_id = ?", refund))
			.isEqualTo(2);
		// under the threshold one person may do both; nobody decides a refund of their own lesson
		set("tutoring.refund_second_approval_minor", 1_000_000);
		Persona financeFamily = admin("refund-own-family");
		this.personas.setDateOfBirth(financeFamily.userId(), java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(40));
		acceptNotice(financeFamily);
		UUID other = booked(financeFamily, learner(financeFamily, "Again"), tutor, at(4, 10));
		call(HttpMethod.POST, LESSONS + "/" + other + "/cancel", tutor.persona(), map("reasonCode", "OTHER"), 200);
		UUID small = this.jdbc.queryForObject("select id from tutoring_refunds where booking_id = ?", UUID.class, other);
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/refunds/" + small + "/approve", financeFamily, null, 409))).isEqualTo("tutoring.refund_own");
		call(HttpMethod.POST, PLATFORM + "/refunds/" + small + "/approve", first, null, 200);
		call(HttpMethod.POST, PLATFORM + "/refunds/" + small + "/record", first, map("returnReference", "TRX-2"), 200);
		// everybody without the finance permission is refused
		call(HttpMethod.GET, PLATFORM + "/refunds", family, null, 403);
	}

}
