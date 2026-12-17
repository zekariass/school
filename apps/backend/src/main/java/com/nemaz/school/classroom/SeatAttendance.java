package com.nemaz.school.classroom;

import java.util.UUID;

/**
 * Whether a seat was present and for how long (the union of its verified presence intervals, in seconds). A seat whose interval
 * is still open counts until now (or until the room ended).
 *
 * @param subjectUserId null after the person's data was erased
 */
public record SeatAttendance(UUID seatId, SeatRole role, UUID subjectUserId, boolean present, long seconds) {
}
