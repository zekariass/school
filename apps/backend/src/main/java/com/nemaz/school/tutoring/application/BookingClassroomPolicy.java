package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutors.TutorContacts;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Who may hold a seat in the classroom of an individual lesson ({@code TUTORING_BOOKING}), asked by the classroom again at every join and
 * read live: the booking is CONFIRMED or IN_PROGRESS; the learner may still take part ({@link LessonBasis}: usable by the booking adult
 * and, for a learner under 18, the tutor passes the checks for minors and the service admits children) <b>whoever joins</b>; a HOST is
 * its tutor, still in good standing (an ACTIVE, VERIFIED account whose listing no case suspended); a LEARNER or OBSERVER is its booking
 * adult, still a verified adult. Anything else, an unknown id included, is no. No side effects; never throws.
 */
@Component
class BookingClassroomPolicy implements ClassroomOwnerPolicy {

	private static final Logger log = LoggerFactory.getLogger(BookingClassroomPolicy.class);

	private final BookingStore store;

	private final LessonBasis basis;

	private final TutorContacts tutors;

	private final AdultConfirmation adults;

	BookingClassroomPolicy(BookingStore store, LessonBasis basis, TutorContacts tutors, AdultConfirmation adults) {
		this.store = store;
		this.basis = basis;
		this.tutors = tutors;
		this.adults = adults;
	}

	@Override
	public String ownerType() {
		return LessonLifecycle.OWNER_TYPE;
	}

	@Override
	public boolean mayJoin(UUID ownerId, UUID userId, SeatRole role, Instant now) {
		if (ownerId == null || userId == null || role == null) {
			return false;
		}
		try {
			Booking b = this.store.find(ownerId, false).orElse(null);
			if (b == null || (b.status() != BookingStatus.CONFIRMED && b.status() != BookingStatus.IN_PROGRESS)) {
				return false;
			}
			boolean person = switch (role) {
				case HOST -> userId.equals(b.tutorId()) && this.tutors.inGoodStanding(b.tutorId());
				case LEARNER, OBSERVER -> userId.equals(b.bookedBy()) && this.adults.isVerifiedAdult(userId);
			};
			return person && this.basis.learnerMayTakePart(b);
		}
		catch (RuntimeException ex) {
			log.warn("Tutoring: the classroom policy could not decide for booking {} ({})", ownerId, ex.getClass().getSimpleName());
			return false;
		}
	}

}
