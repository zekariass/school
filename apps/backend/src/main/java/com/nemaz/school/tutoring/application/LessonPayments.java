package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;
import com.nemaz.school.payments.PaymentFailed;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutors.LessonOffers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A lesson as a payable of the payment core ({@code TUTORING_BOOKING}, payments README) and its settlement.
 * <ul>
 * <li><b>Who pays what:</b> only the booking adult, only a HELD booking whose hold has not run out, the snapshot price in the snapshot
 * currency, collected by the providers of the <b>tutor's</b> country; the money goes to the platform's merchant account (no school). For
 * anybody else, and an unknown id, the core gets "empty" (404). While a success is being settled, 409
 * {@code tutoring.payment_in_progress}; a paid booking 409 {@code tutoring.nothing_due}; a hold that ran out 409
 * {@code tutoring.hold_expired}; payments switched off in the country 409 {@code tutoring.payments_disabled}.</li>
 * <li><b>Settling</b> ({@link PaymentSucceeded}, idempotent by payment id: the booking's own payment or a refund record of the payment
 * means it was settled): HELD becomes CONFIRMED with the commission rate in force (copied, never read again). A success after the hold
 * ran out confirms the booking again when its slot is still free (the block is reactivated under a savepoint: the exclusion
 * constraints decide), the start is still ahead and still offered by the service (ACTIVE, inside the tutor's windows); otherwise the booking becomes REFUNDED with a refund record for finance. A second
 * success for a booking that is already paid is refunded on its own. <b>Never two lessons in one slot, never money lost.</b></li>
 * <li>{@link PaymentFailed} changes nothing (the hold runs out on its own; a late success may still follow); the family is told once.</li>
 * </ul>
 */
@Component
public class LessonPayments implements PayableSource {

	static final String PAYABLE_TYPE = "TUTORING_BOOKING";

	private static final Logger log = LoggerFactory.getLogger(LessonPayments.class);

	private final JdbcClient jdbc;

	private final BookingStore store;

	private final LessonLifecycle lifecycle;

	private final LessonSettings settings;

	private final LessonNotices notices;

	private final AuditLog audit;

	private final LessonBasis basis;

	private final LessonOffers offers;

	private final Clock clock;

	LessonPayments(JdbcClient jdbc, BookingStore store, LessonLifecycle lifecycle, LessonSettings settings, LessonNotices notices, AuditLog audit,
			LessonBasis basis, LessonOffers offers, Clock clock) {
		this.basis = basis;
		this.offers = offers;
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.settings = settings;
		this.notices = notices;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	public Set<String> payableTypes() {
		return Set.of(PAYABLE_TYPE);
	}

	/** A SUCCEEDED, verified payment of the booking that is neither its paying payment nor refunded yet: being settled. */
	static final String SETTLING = """
			exists (select 1 from payments p
			         where p.tutoring_booking_id = %1$s and p.status = 'SUCCEEDED' and p.verification_status = 'VERIFIED'
			           and p.id is distinct from (select x.payment_id from tutoring_bookings x where x.id = %1$s)
			           and not exists (select 1 from tutoring_refunds r where r.payment_id = p.id))""";

	@Override
	@Transactional(readOnly = true)
	public Optional<Payable> resolveForPayer(UUID payerId, String payableType, UUID payableId) {
		if (payerId == null || payableId == null || !PAYABLE_TYPE.equals(payableType)) {
			return Optional.empty();
		}
		Booking b = this.store.find(payableId, false).orElse(null);
		if (b == null || !payerId.equals(b.bookedBy())) {
			return Optional.empty();
		}
		boolean settling = this.jdbc.sql("select " + SETTLING.formatted(":id")).param("id", payableId).query(Boolean.class).single();
		if (settling) {
			throw ApiException.conflict("tutoring.payment_in_progress");
		}
		if (b.status() != BookingStatus.HELD) {
			throw ApiException.conflict((b.status() == BookingStatus.EXPIRED) ? "tutoring.hold_expired" : "tutoring.nothing_due");
		}
		if (!b.holdExpiresAt().isAfter(this.clock.instant())) {
			throw ApiException.conflict("tutoring.hold_expired");
		}
		if (!this.settings.enabled(b.countryCode()) || !this.settings.paymentsEnabled(b.countryCode())) {
			throw ApiException.conflict("tutoring.payments_disabled");
		}
		return Optional.of(new Payable(PAYABLE_TYPE, b.id(), null, b.countryCode(), b.priceMinor(), b.currencyCode()));
	}

	// --- settling ------------------------------------------------------------------------------------

	@ApplicationModuleListener
	void on(PaymentSucceeded event) {
		if (!PAYABLE_TYPE.equals(event.payableType())) {
			return;
		}
		settle(event.paymentId(), event.payableId(), event.amountMinor(), event.currencyCode());
	}

	/** One settlement (also what tests call): idempotent by payment id. */
	@Transactional
	public void settle(UUID paymentId, UUID bookingId, long amountMinor, String currencyCode) {
		Instant now = this.clock.instant();
		Booking b = this.store.find(bookingId, true).orElse(null);
		if (b == null) {
			log.warn("Tutoring: a succeeded payment {} names no booking", paymentId);
			return;
		}
		if (paymentId.equals(b.paymentId()) || this.store.refunded(paymentId)) {
			return; // settled before: a redelivery
		}
		if (amountMinor != b.priceMinor() || !b.currencyCode().equals(currencyCode)) {
			// the core verified the amount it was asked for, which is the snapshot: anything else is kept for a person to look at
			refundOnly(b, paymentId, amountMinor, currencyCode, "AMOUNT_MISMATCH", now);
			return;
		}
		if ((b.status() == BookingStatus.HELD || b.status() == BookingStatus.EXPIRED) && !this.basis.holds(b)) {
			// the tutor was suspended, the adult may no longer act for the learner, or the minors rule no longer holds while the money
			// was on its way: it goes back
			if (b.status() == BookingStatus.HELD) {
				this.store.move(b, BookingStatus.EXPIRED, now, null);
				this.store.releaseBlock(b.id(), now);
				b = this.store.find(b.id(), true).orElseThrow();
			}
			refundExpired(b, paymentId, "BASIS_GONE", now);
			return;
		}
		switch (b.status()) {
			case HELD -> this.lifecycle.confirm(b, paymentId, now);
			case EXPIRED -> lateSuccess(b, paymentId, now);
			default -> refundOnly(b, paymentId, amountMinor, currencyCode, "DUPLICATE_PAYMENT", now);
		}
	}

	private void refundExpired(Booking b, UUID paymentId, String reason, Instant now) {
		this.store.move(b, BookingStatus.REFUNDED, now, "payment_id = :p", "p", paymentId);
		this.store.insertRefund(b.id(), paymentId, b.priceMinor(), b.currencyCode(), reason, null, now);
		this.audit.record(AuditEntry.of("tutoring.booking.late_payment", AuditOutcome.SUCCESS).target("tutoring_booking", b.id()).metadata("outcome", reason));
	}

	/**
	 * The hold ran out before the money was confirmed. The slot is the family's again when nobody took it (the tutor's block and the
	 * learner's overlap rule are both the database's: a savepoint keeps this transaction usable when they refuse) and the lesson is still
	 * ahead; otherwise the booking is REFUNDED and finance returns the money.
	 */
	private void lateSuccess(Booking b, UUID paymentId, Instant now) {
		// the tutor may have paused the service or taken the time off meanwhile: never a lesson the tutor no longer offers
		if (!this.offers.offersStart(b.tutorId(), b.serviceId(), b.durationMinutes(), b.startsAt())) {
			refundExpired(b, paymentId, "LATE_PAYMENT_NOT_OFFERED", now);
			return;
		}
		if (b.startsAt().isAfter(now)) {
			this.jdbc.sql("savepoint tutoring_late_payment").update();
			try {
				this.store.reactivateBlock(b.id());
				this.lifecycle.confirm(b, paymentId, now);
				this.jdbc.sql("release savepoint tutoring_late_payment").update();
				this.audit.record(AuditEntry.of("tutoring.booking.late_payment", AuditOutcome.SUCCESS).target("tutoring_booking", b.id()).metadata("outcome", "CONFIRMED"));
				return;
			}
			catch (DataAccessException ex) {
				if (BookingStore.exclusionViolated(ex) == null) {
					throw ex;
				}
				// the slot was taken meanwhile (the tutor's time or the learner's): undo the attempt, keep the transaction
				this.jdbc.sql("rollback to savepoint tutoring_late_payment").update();
			}
		}
		refundExpired(this.store.find(b.id(), true).orElseThrow(), paymentId, "LATE_PAYMENT_SLOT_GONE", now);
	}

	/** A payment that cannot pay for the booking (a second success, a wrong amount): it is owed back on its own; the booking is untouched. */
	private void refundOnly(Booking b, UUID paymentId, long amountMinor, String currencyCode, String reason, Instant now) {
		if (amountMinor <= 0) {
			return;
		}
		this.store.insertRefund(b.id(), paymentId, amountMinor, currencyCode, reason, null, now);
		this.audit.record(AuditEntry.of("tutoring.payment.refund_only", AuditOutcome.SUCCESS).target("tutoring_booking", b.id()).metadata("reason", reason)
			.metadata("payment", paymentId.toString()));
	}

	@ApplicationModuleListener
	void on(PaymentFailed event) {
		if (!PAYABLE_TYPE.equals(event.payableType())) {
			return;
		}
		this.store.find(event.payableId(), false)
			.filter((b) -> b.status() == BookingStatus.HELD)
			.ifPresent((b) -> this.notices.paymentFailed(b, event.paymentId()));
	}

}
