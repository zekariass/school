package com.nemaz.school.classroom;

import java.time.Instant;
import java.util.UUID;

/**
 * The SPI of a module that owns classrooms (like {@code media.MediaPurposePolicy}): one bean per owner type. The classroom asks it
 * again at every join, maps rooms back to their owner with it when provider notices arrive (rooms of an owner type without a policy
 * are ignored), and publishes {@link ClassroomParticipantJoined} and {@link ClassroomMeetingEnded} for the owner to act on in its
 * own idempotent listener.
 */
public interface ClassroomOwnerPolicy {

	/** The upper-case owner type this policy answers for (e.g. {@code TUTORING_BOOKING}); stored on the room. */
	String ownerType();

	/**
	 * Whether {@code userId} may hold a {@code role} seat in the classroom of {@code ownerId} at {@code now}, read live from the
	 * owner's own rules (the booking is confirmed, the person is its tutor or its booking adult, the tutor is not suspended...).
	 * False for an owner object that does not exist. Must not throw for an unknown id and must not have side effects.
	 */
	boolean mayJoin(UUID ownerId, UUID userId, SeatRole role, Instant now);

}
