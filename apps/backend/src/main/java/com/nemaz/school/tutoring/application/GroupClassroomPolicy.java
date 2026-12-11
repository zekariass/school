package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.identity.AdultConfirmation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Who may hold a seat in the classroom of a group session ({@code GROUP_SESSION}), asked by the classroom again at every join and read
 * live ({@link GroupEnrolmentService#participation}): the session is SCHEDULED and its weekly time MIN_REACHED, FULL or RUNNING; a HOST is
 * the time's tutor, in good standing and allowed to teach every learner of the session (the minors rule); a LEARNER or OBSERVER is the
 * booking adult of an enrolment that paid for the session, still a verified adult, with at least one learner who may still take part.
 * Anything else, an unknown id included, is no. No side effects; never throws.
 */
@Component
class GroupClassroomPolicy implements ClassroomOwnerPolicy {

	private static final Logger log = LoggerFactory.getLogger(GroupClassroomPolicy.class);

	private final GroupParticipation participation;

	private final AdultConfirmation adults;

	GroupClassroomPolicy(GroupParticipation participation, AdultConfirmation adults) {
		this.participation = participation;
		this.adults = adults;
	}

	@Override
	public String ownerType() {
		return GroupLifecycle.OWNER_TYPE;
	}

	/** Several families share a room: learners and observers see and hear only the tutor (the group presets). */
	@Override
	public boolean hostCentred() {
		return true;
	}

	@Override
	public boolean mayJoin(UUID ownerId, UUID userId, SeatRole role, Instant now) {
		if (ownerId == null || userId == null || role == null) {
			return false;
		}
		try {
			GroupParticipation.Participation p = this.participation.of(userId, ownerId);
			if (p == null) {
				return false;
			}
			return switch (role) {
				case HOST -> p.tutor() && p.tutorMayHost();
				case LEARNER, OBSERVER -> !p.tutor() && !p.learnerNames().isEmpty() && this.adults.isVerifiedAdult(userId);
			};
		}
		catch (RuntimeException ex) {
			log.warn("Tutoring: the classroom policy could not decide for group session {} ({})", ownerId, ex.getClass().getSimpleName());
			return false;
		}
	}

}
