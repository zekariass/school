package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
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
 * <li>A linked learner's <b>link ends</b> (revoked, rejected, the child left every school), the link <b>no longer allows</b> booking (a
 * custody restriction, the flag switched off) or the learner is erased: the adult may no longer act for the child, so the lesson cannot
 * happen ({@code LearnerLinkEvents} and the erasure call {@link #forLearners}).</li>
 * <li>The booking adult or the tutor is <b>erased</b> ({@code TutoringDataSubject}): quietly in the hook, which publishes
 * {@link TutoringLessonsErased}; this module's listener then tells the remaining person.</li>
 * </ul>
 * A lapsed listing subscription or a paused service cancels nothing: the family's lesson is honoured.
 */
@Component
public class LessonCancellations {

	private final BookingStore store;

	private final LessonLifecycle lifecycle;

	private final LessonNotices notices;

	private final Clock clock;

	/** M47: the group classes of the same people go with the lessons (enrolments and weekly times; ids are the group module's own). */
	private final GroupCancellations groups;

	LessonCancellations(BookingStore store, LessonLifecycle lifecycle, LessonNotices notices, Clock clock, GroupCancellations groups) {
		this.groups = groups;
		this.store = store;
		this.lifecycle = lifecycle;
		this.notices = notices;
		this.clock = clock;
	}

	/**
	 * Lessons an erasure cancelled (ids only). {@code erasedUserId} is the person erased: everybody else of each lesson (the tutor or the
	 * booking adult) is told with the generic cancellation notice, once.
	 */
	public record TutoringLessonsErased(List<UUID> bookingIds, UUID erasedUserId) {

		public TutoringLessonsErased {
			bookingIds = List.copyOf(bookingIds);
		}

	}

	@ApplicationModuleListener
	void on(TutorListingChanged event) {
		if (event.reason() == TutorListingChanged.Reason.SUSPENDED || event.reason() == TutorListingChanged.Reason.ERASED) {
			forTutor(event.tutorId(), CancelReason.TUTOR_SUSPENDED, true);
		}
	}

	/** After an erasure: the generic notice to the person of each lesson who was not erased (idempotent per person and lesson). */
	@ApplicationModuleListener
	void on(TutoringLessonsErased event) {
		for (UUID id : event.bookingIds()) {
			this.store.find(id, false).ifPresent((b) -> this.notices.cancelled(b, event.erasedUserId()));
		}
	}

	/** Every lesson of the tutor that has not happened; the paid ones cancelled (and, M47, the tutor's group classes). Answers the bookings. */
	List<UUID> forTutor(UUID tutorId, CancelReason reason, boolean notify) {
		this.groups.forTutor(tutorId, reason, notify);
		return cancelAll(this.store.list("where b.tutor_id = :t and b.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') order by b.starts_at, b.id",
				Map.of("t", tutorId)), reason, notify);
	}

	/** Every lesson of these learners that has not happened; the paid ones cancelled (and, M47, their group enrolments). */
	List<UUID> forLearners(Collection<UUID> learnerIds, CancelReason reason, boolean notify) {
		if (learnerIds.isEmpty()) {
			return List.of();
		}
		this.groups.forLearners(learnerIds, reason, notify);
		return cancelAll(this.store.list("where b.learner_id = any(:l) and b.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') order by b.starts_at, b.id",
				Map.of("l", learnerIds.toArray(UUID[]::new))), reason, notify);
	}

	/** Every lesson the adult booked that has not happened; the paid ones cancelled (and, M47, their group enrolments). */
	List<UUID> forBookingAdult(UUID userId, CancelReason reason, boolean notify) {
		this.groups.forBookingAdult(userId, reason, notify);
		return cancelAll(this.store.list("where b.booked_by = :u and b.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') order by b.starts_at, b.id",
				Map.of("u", userId)), reason, notify);
	}

	/** Holds end; paid lessons are cancelled (a full refund). Answers the ids of the paid lessons cancelled. */
	private List<UUID> cancelAll(List<Booking> bookings, CancelReason reason, boolean notify) {
		List<UUID> cancelled = new ArrayList<>();
		for (Booking listed : bookings) {
			Booking b = this.store.find(listed.id(), true).orElse(null);
			if (b == null) {
				continue;
			}
			Instant now = this.clock.instant();
			if (b.status() == BookingStatus.HELD) {
				this.store.move(b, BookingStatus.EXPIRED, now, "hold_expires_at = least(hold_expires_at, :at)", "at", now);
				this.store.releaseBlock(b.id(), now);
			}
			else if (b.status() == BookingStatus.CONFIRMED || b.status() == BookingStatus.IN_PROGRESS) {
				this.lifecycle.cancel(b, "PLATFORM", null, reason, now, notify);
				cancelled.add(b.id());
			}
		}
		return cancelled;
	}

}
