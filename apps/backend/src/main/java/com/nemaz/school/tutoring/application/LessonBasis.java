package com.nemaz.school.tutoring.application;

import java.util.Optional;

import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.LessonOffers;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.stereotype.Component;

/**
 * Whether a paid lesson can still take place, read live on every use (a join, the classroom policy, a late payment): the tutor is in
 * good standing, the booking adult may still use the learner (a linked child through a live link that allows booking and paying) and,
 * <b>for a learner under 18, the minors rule</b> (D58): the tutor passes {@link TutorSafeguardingChecks#mayTeachMinors} and the
 * service still admits children. A tutor who cannot join is settled as absent, so the family is refunded.
 */
@Component
class LessonBasis {

	private final LearnerService learners;

	private final TutorContacts tutors;

	private final TutorSafeguardingChecks safeguarding;

	private final LessonOffers offers;

	LessonBasis(LearnerService learners, TutorContacts tutors, TutorSafeguardingChecks safeguarding, LessonOffers offers) {
		this.learners = learners;
		this.tutors = tutors;
		this.safeguarding = safeguarding;
		this.offers = offers;
	}

	/** The learner as the booking adult may use them now; empty when the learner or the adult is gone or the link no longer allows it. */
	Optional<LearnerView> learner(Booking b) {
		return (b.bookedBy() == null) ? Optional.empty() : this.learners.usable(b.bookedBy(), b.learnerId());
	}

	/** The minors rule for this learner: an adult passes; a child needs the tutor's checks for minors and a service open to children. */
	boolean minorsRule(Booking b, LearnerView learner) {
		return !learner.minor() || (this.safeguarding.mayTeachMinors(b.tutorId()) && this.offers.openToChildren(b.serviceId()));
	}

	/** The learner is usable and the minors rule holds. */
	boolean learnerMayTakePart(Booking b) {
		return learner(b).map((l) -> minorsRule(b, l)).orElse(false);
	}

	/** Everything a lesson needs to happen: the tutor in good standing, the learner usable, the minors rule. */
	boolean holds(Booking b) {
		return this.tutors.inGoodStanding(b.tutorId()) && learnerMayTakePart(b);
	}

}
