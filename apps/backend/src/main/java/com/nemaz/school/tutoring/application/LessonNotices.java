package com.nemaz.school.tutoring.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tutoring.application.BookingStore.Booking;

import org.springframework.stereotype.Component;

/**
 * The notifications of individual lessons (docs section 9; types in {@code R__50_notification_types.sql}, texts in both bundles). The
 * texts are <b>generic</b>: never a child's name, a price, a tutor's name or anything typed; the path carries the booking id only. Each
 * is sent once per source ({@link NotificationService#alreadyNotified}), so listeners and jobs that run again send nothing new.
 */
@Component
class LessonNotices {

	static final String SOURCE = "tutoring_booking";

	static final String CONFIRMED = "TUTORING_BOOKING_CONFIRMED";

	static final String BOOKED = "TUTORING_LESSON_BOOKED";

	static final String PAYMENT_FAILED = "TUTORING_PAYMENT_FAILED";

	static final String CANCELLED = "TUTORING_LESSON_CANCELLED";

	static final String REFUND_RECORDED = "TUTORING_REFUND_RECORDED";

	static final String REMINDER = "TUTORING_LESSON_REMINDER";

	static final String RELEASED = "TUTORING_EARNINGS_RELEASED";

	static final String RESCHEDULED = "TUTORING_LESSON_RESCHEDULED";

	private final NotificationService notifications;

	LessonNotices(NotificationService notifications) {
		this.notifications = notifications;
	}

	static String familyPath(UUID bookingId) {
		return "/tutoring/bookings/" + bookingId;
	}

	static String tutorPath(UUID bookingId) {
		return "/tutoring/lessons/" + bookingId;
	}

	/** A deterministic source id for one of several notices of one booking (the two reminders). */
	static UUID sourceOf(UUID bookingId, String what) {
		return UUID.nameUUIDFromBytes((bookingId + ":" + what).getBytes(StandardCharsets.UTF_8));
	}

	private void send(String type, UUID recipient, String path, String sourceType, UUID sourceId) {
		if (recipient == null || this.notifications.alreadyNotified(recipient, type, sourceType, sourceId)) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(type, recipient).path(path).source(sourceType, sourceId).build());
	}

	void confirmed(Booking b) {
		send(CONFIRMED, b.bookedBy(), familyPath(b.id()), SOURCE, b.id());
		send(BOOKED, b.tutorId(), tutorPath(b.id()), SOURCE, b.id());
	}

	void paymentFailed(Booking b, UUID paymentId) {
		send(PAYMENT_FAILED, b.bookedBy(), familyPath(b.id()), "payment", paymentId);
	}

	/** To the side that did not cancel (both when the platform did). */
	void cancelled(Booking b, UUID actor) {
		if (!Objects.equals(actor, b.bookedBy())) {
			send(CANCELLED, b.bookedBy(), familyPath(b.id()), SOURCE, b.id());
		}
		if (!Objects.equals(actor, b.tutorId())) {
			send(CANCELLED, b.tutorId(), tutorPath(b.id()), SOURCE, b.id());
		}
	}

	void refundRecorded(UUID payerId, UUID bookingId, UUID refundId) {
		send(REFUND_RECORDED, payerId, familyPath(bookingId), "tutoring_refund", refundId);
	}

	/** One reminder of the given kind ({@code 24H} or {@code 15M}) to both sides; how many were new. */
	int reminder(Booking b, String kind) {
		// a lesson operations moved is reminded again for its new time (the count is part of the once-only key; a lesson never moved keeps its old key)
		UUID source = sourceOf(b.id(), "reminder-" + kind + (b.rescheduleCount() > 0 ? "-r" + b.rescheduleCount() : ""));
		List<UUID> sent = new ArrayList<>();
		for (UUID person : new UUID[] { b.bookedBy(), b.tutorId() }) {
			if (person != null && !this.notifications.alreadyNotified(person, REMINDER, SOURCE, source)) {
				this.notifications.notify(NotificationRequest.to(REMINDER, person)
					.path(person.equals(b.tutorId()) ? tutorPath(b.id()) : familyPath(b.id()))
					.source(SOURCE, source)
					.build());
				sent.add(person);
			}
		}
		return sent.size();
	}

	/** Operations moved the lesson to another start: both sides, once per move (the count of moves is part of the key); generic text, never the time. */
	void rescheduled(Booking b) {
		UUID source = sourceOf(b.id(), "rescheduled-" + b.rescheduleCount());
		send(RESCHEDULED, b.bookedBy(), familyPath(b.id()), SOURCE, source);
		send(RESCHEDULED, b.tutorId(), tutorPath(b.id()), SOURCE, source);
	}

	void released(Booking b) {
		send(RELEASED, b.tutorId(), "/tutoring/wallet", SOURCE, sourceOf(b.id(), "released"));
	}

}
