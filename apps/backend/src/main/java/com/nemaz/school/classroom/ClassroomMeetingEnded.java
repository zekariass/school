package com.nemaz.school.classroom;

import java.time.Instant;
import java.util.UUID;

/**
 * A verified provider notice says that the live session of a room ended (everybody left or it was ended); the usage of its seats
 * was computed in the same transaction. Ids only. Delivered at least once, and a room may end more than once (a new session started
 * by a later join in the lesson's window), so an owner's listener is idempotent.
 */
public record ClassroomMeetingEnded(String ownerType, UUID ownerId, UUID roomId, Instant endedAt) {
}
