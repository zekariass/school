package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutors.TutorListingChanged;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Lessons the platform cancels because their basis went (docs 3: "Bookings already paid stay ... or refunded if the platform suspends
 * the tutor"). Each is a full refund, the other side is told and the classroom is revoked; a hold that was not paid simply ends. All of
 * it is idempotent (a lesson cancelled before is not touched again) and runs in the caller's transaction.
 * <ul>
 * <li>The tutor is <b>suspended</b> (a reviewer or a moderation case) or <b>erased</b> ({@link TutorListingChanged}).</li>
 * <li>A linked learner's <b>link ends</b> (revoked, rejected, the child left every school) or the learner is erased: the adult may no
 * longer act for the child, so the lesson cannot happen ({@code LearnerLinkEvents} and the erasure call {@link #forLearners}).</li>
 * <li>The booking adult or the tutor is <b>erased</b> ({@code TutoringDataSubject}).</li>
 * </ul>
 * A lapsed listing subscription or a paused service cancels nothing: the family's lesson is honoured.
 */
@Component
public class LessonCancellations {

	private final BookingStore store;

	private final LessonLifecycle lifecycle;

	private final Clock clock;

	LessonCancellations(BookingStore store, LessonLifecycle lifecycle, Clock clock) {
		this.store = store;
		this.lifecycle = lifecycle;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(TutorListingChanged event) {
		if (event.reason() == TutorListingChanged.Reason.SUSPENDED || event.reason() == TutorListingChanged.Reason.ERASED) {
			forTutor(event.tutorId(), CancelReason.TUTOR_SUSPENDED, true);
		}
	}

	/** Every lesson of the tutor that has not happened. */
	int forTutor(UUID tutorId, CancelReason reason, boolean notify) {
		return cancelAll(this.store.list("where b.tutor_id = :t and b.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') order by b.starts_at, b.id",
				Map.of("t", tutorId)), reason, notify);
	}

	/** Every lesson of these learners that has not happened. */
	int forLearners(Collection<UUID> learnerIds, CancelReason reason, boolean notify) {
		if (learnerIds.isEmpty()) {
			return 0;
		}
		return cancelAll(this.store.list("where b.learner_id = any(:l) and b.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') order by b.starts_at, b.id",
				Map.of("l", learnerIds.toArray(UUID[]::new))), reason, notify);
	}

	/** Every lesson the adult booked that has not happened. */
	int forBookingAdult(UUID userId, CancelReason reason, boolean notify) {
		return cancelAll(this.store.list("where b.booked_by = :u and b.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') order by b.starts_at, b.id",
				Map.of("u", userId)), reason, notify);
	}

	private int cancelAll(List<Booking> bookings, CancelReason reason, boolean notify) {
		int n = 0;
		for (Booking listed : bookings) {
			Booking b = this.store.find(listed.id(), true).orElse(null);
			if (b == null) {
				continue;
			}
			Instant now = this.clock.instant();
			if (b.status() == BookingStatus.HELD) {
				this.store.move(b, BookingStatus.EXPIRED, now, "hold_expires_at = least(hold_expires_at, :at)", "at", now);
				this.store.releaseBlock(b.id(), now);
				n++;
			}
			else if (b.status() == BookingStatus.CONFIRMED || b.status() == BookingStatus.IN_PROGRESS) {
				this.lifecycle.cancel(b, "PLATFORM", null, reason, now, notify);
				n++;
			}
		}
		return n;
	}

}
