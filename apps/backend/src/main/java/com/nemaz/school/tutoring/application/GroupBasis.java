package com.nemaz.school.tutoring.application;

import java.util.List;
import java.util.Optional;

import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.GroupClass;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.stereotype.Component;

/**
 * Whether an enrolment of a group class can still take place, read live on every use (a payment that settles, every join, the classroom
 * policy): the tutor is in good standing, the booking adult may still use the learner (a linked child through a live link that allows
 * booking and paying) and, <b>for a learner under 18, the minors rule</b> (D58): the tutor passes
 * {@link TutorSafeguardingChecks#mayTeachMinors} and the class admits children. The tutor may host a session only while every learner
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

	/** The minors rule for this learner and class: an adult needs a class open to adults; a child a class open to children and the tutor's checks. */
	boolean minorsRule(GroupClass c, LearnerView learner) {
		if (!learner.minor()) {
			return c.openToAdults();
		}
		return c.openToChildren() && this.safeguarding.mayTeachMinors(c.tutorId());
	}

	boolean learnerMayTakePart(Enrolment e, GroupClass c) {
		return learner(e).map((l) -> minorsRule(c, l)).orElse(false);
	}

	/** Everything an enrolment needs to happen: the tutor in good standing, the learner usable, the minors rule. */
	boolean holds(Enrolment e, GroupClass c) {
		return this.tutors.inGoodStanding(c.tutorId()) && learnerMayTakePart(e, c);
	}

	/** The tutor may host a session of these enrolments: in good standing and, when any learner is a child, the checks for minors. */
	boolean tutorMayHost(GroupClass c, List<Enrolment> enrolments) {
		if (!this.tutors.inGoodStanding(c.tutorId())) {
			return false;
		}
		boolean child = enrolments.stream().map(this::learner).flatMap(Optional::stream).anyMatch(LearnerView::minor);
		return !child || this.safeguarding.mayTeachMinors(c.tutorId());
	}

}
