package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingStore.Booking;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The moves of a booking that change money or the classroom, in one place (docs 5, 6.3, 6.4): every caller has locked the booking row
 * first and decided that the actor may act. Each move writes its refund record and ledger rows in the same transaction; the classroom is
 * closed afterwards through {@link TutoringRoomClosing} (delivered at least once; {@link Classroom#revokeAll} and {@link Classroom#end}
 * are idempotent), so a provider call never runs inside a money transaction.
 */
@Component
public class LessonLifecycle {

	/** The classroom owner type of an individual lesson. */
	public static final String OWNER_TYPE = "TUTORING_BOOKING";

	private final BookingStore store;

	private final TutorWallet wallet;

	private final LessonNotices notices;

	private final LessonSettings settings;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Classroom classroom;

	LessonLifecycle(BookingStore store, TutorWallet wallet, LessonNotices notices, LessonSettings settings, AuditLog audit,
			ApplicationEventPublisher events, Classroom classroom) {
		this.store = store;
		this.wallet = wallet;
		this.notices = notices;
		this.settings = settings;
		this.audit = audit;
		this.events = events;
		this.classroom = classroom;
	}

	/**
	 * The classroom of a booking must close (ids only): {@code revoke} for a cancellation or refund (every seat revoked), else the lesson
	 * is over. Published in the transaction that decided it.
	 */
	public record TutoringRoomClosing(UUID bookingId, boolean revoke) {
	}

	private static AuditEntry entry(String action, Booking b) {
		return AuditEntry.of(action, AuditOutcome.SUCCESS).target("tutoring_booking", b.id()).metadata("tutor", b.tutorId().toString());
	}

	/** HELD (or EXPIRED, when the slot is still free) to CONFIRMED with the payment and the commission rate in force now. */
	void confirm(Booking b, UUID paymentId, Instant now) {
		int bps = this.settings.commissionBps(b.countryCode());
		this.store.move(b, BookingStatus.CONFIRMED, now, "payment_id = :p, commission_bps = :bps, confirmed_at = :now2, free_cancel_until = :fcu", "p", paymentId, "bps", bps, "now2", now,
				"fcu", LessonMoney.cancelFreeUntil(b.startsAt(), this.settings.cancelFreeHours(b.countryCode())));
		this.store.keepBlock(b.id());
		this.audit.record(entry("tutoring.booking.confirm", b).metadata("payment", paymentId.toString()).metadata("commissionBps", bps));
		this.notices.confirmed(b);
	}

	/**
	 * CONFIRMED or IN_PROGRESS to CANCELLED: the slot is freed, the whole price is owed back (a refund record for finance), the other side
	 * is told and the classroom is revoked.
	 */
	void cancel(Booking b, String role, UUID actor, CancelReason reason, Instant now) {
		cancel(b, role, actor, reason, now, true);
	}

	/** The same, without telling anybody when {@code notify} is false (an erasure: a data-subject hook sends no notification). */
	void cancel(Booking b, String role, UUID actor, CancelReason reason, Instant now, boolean notify) {
		this.store.move(b, BookingStatus.CANCELLED, now, "cancelled_at = :at, cancelled_by = :by, cancelled_by_role = :role, cancel_reason = :reason", "at", now,
				"by", actor, "role", role, "reason", reason.name());
		this.store.releaseBlock(b.id(), now);
		this.store.insertRefund(b.id(), b.paymentId(), b.priceMinor(), b.currencyCode(), "CANCELLED_BY_" + role, actor, now);
		this.audit.record(entry("tutoring.booking.cancel", b).metadata("role", role).metadata("reason", reason.name()));
		if (notify) {
			this.notices.cancelled(b, actor);
		}
		this.events.publishEvent(new TutoringRoomClosing(b.id(), true));
	}

	/**
	 * A paid lesson is refunded in full: the tutor did not come (settlement), a dispute was decided for the family, or the platform refunded
	 * it. The earning and commission already written are reversed; the classroom is revoked.
	 */
	void refund(Booking b, String reason, UUID actor, String settlement, Instant now) {
		this.store.move(b, BookingStatus.REFUNDED, now, (settlement == null) ? "" : "settlement = :settlement", "settlement", settlement);
		this.store.releaseBlock(b.id(), now);
		this.store.insertRefund(b.id(), b.paymentId(), b.priceMinor(), b.currencyCode(), reason, actor, now);
		this.wallet.reverse(b, now);
		this.audit.record(entry("tutoring.booking.refund", b).metadata("reason", reason));
		this.events.publishEvent(new TutoringRoomClosing(b.id(), true));
	}

	/** The lesson took place (the tutor was there): COMPLETED, the earning is pending for the dispute window, the room is ended. */
	void complete(Booking b, Instant now) {
		this.store.move(b, BookingStatus.COMPLETED, now, "completed_at = :at, settlement = 'TUTOR_PRESENT'", "at", now);
		Booking completed = this.store.find(b.id(), false).orElseThrow();
		this.wallet.earned(completed, now);
		this.audit.record(entry("tutoring.booking.complete", b));
		this.events.publishEvent(new TutoringRoomClosing(b.id(), false));
	}

	/**
	 * After the commit, asynchronously and <b>outside any transaction</b>: the classroom locks the room and confirms the provider's end in a
	 * transaction of its own, which would wait for a listener transaction holding the same row. Recorded in the event publication registry
	 * like every transactional listener, so an incomplete one is visible and republished; the classroom's nightly job retries the
	 * provider's end.
	 */
	@Async
	@TransactionalEventListener
	void on(TutoringRoomClosing event) {
		if (event.revoke()) {
			this.classroom.revokeAll(OWNER_TYPE, event.bookingId());
		}
		else {
			this.classroom.end(OWNER_TYPE, event.bookingId());
		}
	}

}
