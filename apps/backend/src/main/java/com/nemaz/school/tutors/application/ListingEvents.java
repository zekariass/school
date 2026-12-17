package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.util.UUID;

import com.nemaz.school.tutors.TutorListingChanged;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Publishes {@link TutorListingChanged} in the caller's transaction, with the answer of {@link TutorListingStatus} after the change. */
@Component
class ListingEvents {

	private final ApplicationEventPublisher events;

	private final TutorListingStatus status;

	private final Clock clock;

	ListingEvents(ApplicationEventPublisher events, TutorListingStatus status, Clock clock) {
		this.events = events;
		this.status = status;
		this.clock = clock;
	}

	void changed(UUID tutorId, Reason reason) {
		this.events.publishEvent(new TutorListingChanged(tutorId, reason, this.status.isContactable(tutorId), this.clock.instant()));
	}

}
