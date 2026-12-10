package com.nemaz.school.tutoring.application;

import com.nemaz.school.tutors.TutorListingChanged;
import com.nemaz.school.tutors.TutorListingChanged.Reason;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * When a tutor loses standing the arrangements they were part of end (M48): a suspension, the erasure of the profile, or a change of verification
 * (the tutor's file went back to review, or a document that the minors requirements need was withdrawn) cancels the home requests that the tutor may no
 * longer take part in ({@link HomeRequestService#endRequestsOfTutor}: the family gets one generic notice, the address is erased). The listener is
 * idempotent (it re-reads the tutor's state and touches only live requests) and never calls back into the publisher.
 */
@Component
class HomeRequestTutorEvents {

	private final HomeRequestService requests;

	HomeRequestTutorEvents(HomeRequestService requests) {
		this.requests = requests;
	}

	@ApplicationModuleListener
	void on(TutorListingChanged event) {
		if (event.reason() == Reason.SUSPENDED || event.reason() == Reason.ERASED || event.reason() == Reason.VERIFICATION_CHANGED) {
			this.requests.endRequestsOfTutor(event.tutorId());
		}
	}

}
