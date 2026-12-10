package com.nemaz.school.classroom;

import java.time.Instant;
import java.util.UUID;

/**
 * A verified provider notice says that a seat joined (published in the notice's transaction; delivered at least once). Ids only:
 * never a name, a token or a provider body. An owner uses it, for example, to move a booking to IN_PROGRESS.
 *
 * @param subjectUserId null after the person's data was erased
 */
public record ClassroomParticipantJoined(String ownerType, UUID ownerId, UUID roomId, UUID seatId, SeatRole role, UUID subjectUserId,
		Instant joinedAt) {
}
