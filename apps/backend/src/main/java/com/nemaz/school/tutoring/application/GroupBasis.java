package com.nemaz.school.tutoring.application;

import java.util.List;
import java.util.Optional;

import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.stereotype.Component;

/**
 * Whether an enrolment of a group class can still take place, read live on every use (a payment that settles, every join, the classroom
 * policy): the tutor is in good standing, the booking adult may still use the learner (a linked child through a live link that allows
 * booking and paying) and, <b>for a learner under 18, the minors rule</b> (D58): the tutor passes
 * {@link TutorSafeguardingChecks#mayTeachMinors} and the weekly time admits children (its age groups, copied from the class when it was
 * published: a later edit of the class never changes who may take part in a time families paid for; D64: a time is either for children or
 * for adults). The tutor may host a session only while every learner
 * of it may still be taught by them: a tutor who lost the checks for minors cannot join a session with a child in it, so the session is
 * settled as the tutor's absence and refunded.
 */
@Component
class GroupBasis {

	private final LearnerService learners;

	private final TutorContacts tutors;

	private final TutorSafeguardingChecks safeguarding;

	GroupBasis(LearnerService learners, TutorContacts tutors, TutorSafeguardingChecks safeguarding) {
		this.learners = learners;
		this.tutors = tutors;
		this.safeguarding = safeguarding;
	}

	/** The learner as the booking adult may use them now; empty when the learner or the adult is gone or the link no longer allows it. */
	Optional<LearnerView> learner(Enrolment e) {
		return (e.bookedBy() == null) ? Optional.empty() : this.learners.usable(e.bookedBy(), e.learnerId());
	}

	/** The minors rule for this learner and time: an adult needs a time for adults; a child a time for children and the tutor's checks. */
	boolean minorsRule(Section s, LearnerView learner) {
		if (!learner.minor()) {
			return s.openToAdults();
		}
		return s.openToChildren() && this.safeguarding.mayTeachMinors(s.tutorId());
	}

	boolean learnerMayTakePart(Enrolment e, Section s) {
		return learner(e).map((l) -> minorsRule(s, l)).orElse(false);
	}

	/** Everything an enrolment needs to happen: the tutor in good standing, the learner usable, the minors rule. */
	boolean holds(Enrolment e, Section s) {
		return this.tutors.inGoodStanding(s.tutorId()) && learnerMayTakePart(e, s);
	}

	/**
	 * The tutor may host a session of these enrolments: in good standing and, for a time for children (or any child among the learners),
	 * the checks for minors.
	 */
	boolean tutorMayHost(Section s, List<Enrolment> enrolments) {
		if (!this.tutors.inGoodStanding(s.tutorId())) {
			return false;
		}
		boolean child = s.openToChildren() || enrolments.stream().map(this::learner).flatMap(Optional::stream).anyMatch(LearnerView::minor);
		return !child || this.safeguarding.mayTeachMinors(s.tutorId());
	}

}
