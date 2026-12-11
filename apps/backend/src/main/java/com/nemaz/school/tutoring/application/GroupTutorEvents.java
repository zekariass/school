package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.util.Map;

import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorListingChanged;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * When a tutor's verification changes (the file went back to review, a document the minors requirements need was withdrawn), the weekly
 * times they may no longer teach end before a session is missed (like M48's home requests): a tutor no longer in good standing loses every
 * live time; a tutor who no longer passes the checks for minors loses every live time for children (D64: a time is for children or for
 * adults, so every learner of it is affected). Each is cancelled with the sessions not held refunded and the families told once (generic).
 * A suspension or an erasure is handled with the lessons ({@link LessonCancellations}). Idempotent: the tutor's state is re-read and only
 * live times are touched; the listener never calls back into the publisher.
 */
@Component
class GroupTutorEvents {

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final TutorContacts tutors;

	private final TutorSafeguardingChecks safeguarding;

	private final Clock clock;

	GroupTutorEvents(GroupStore store, GroupLifecycle lifecycle, TutorContacts tutors, TutorSafeguardingChecks safeguarding, Clock clock) {
		this.store = store;
		this.lifecycle = lifecycle;
		this.tutors = tutors;
		this.safeguarding = safeguarding;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(TutorListingChanged event) {
		if (event.reason() == Reason.VERIFICATION_CHANGED) {
			endTimesTheTutorMayNoLongerTeach(event.tutorId());
		}
	}

	/** Answers how many weekly times were cancelled. */
	int endTimesTheTutorMayNoLongerTeach(java.util.UUID tutorId) {
		boolean standing = this.tutors.inGoodStanding(tutorId);
		boolean minors = standing && this.safeguarding.mayTeachMinors(tutorId);
		if (standing && minors) {
			return 0;
		}
		int cancelled = 0;
		for (Section listed : this.store.sections("where s.tutor_id = :t and s.status in ('OPEN', 'MIN_REACHED', 'FULL', 'RUNNING') order by s.id",
				Map.of("t", tutorId))) {
			Section s = this.store.findSection(listed.id(), true).orElse(null);
			if (s == null || !s.status().live() || (standing && !s.openToChildren())) {
				continue;
			}
			this.lifecycle.cancelSection(s, "PLATFORM", null, standing ? CancelReason.TUTOR_CHECKS_CHANGED : CancelReason.TUTOR_SUSPENDED,
					this.clock.instant(), true);
			cancelled++;
		}
		return cancelled;
	}

}
