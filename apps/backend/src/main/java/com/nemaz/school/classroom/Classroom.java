package com.nemaz.school.classroom;

import java.util.List;
import java.util.UUID;

/**
 * The classroom of an owner object (an individual lesson, a group session), for the module that owns it. The owner authorizes its
 * own HTTP call first; the classroom then asks the owner's {@link ClassroomOwnerPolicy} again and applies the join window, so a
 * caller is never trusted blindly. An owner type without a registered policy is refused.
 */
public interface Classroom {

	/**
	 * Lets {@code request.subjectUserId()} into the room of ({@code ownerType}, {@code ownerId}): creates the room (first join) and
	 * the person's seat (one per room, person and role) and mints a token that expires 15 minutes after {@code windowEnd}. Only
	 * inside {@code [windowStart - classroom.join_opens_minutes, windowEnd]}.
	 * <p>
	 * Refusals: 404 {@code classroom.not_found} (no policy, or the policy says no), 409 {@code classroom.join_not_open} /
	 * {@code classroom.join_closed} (outside the window), 409 {@code classroom.closed} (the owner ended or cancelled it), 409
	 * {@code classroom.seat_revoked}, 409 {@code classroom.media_mismatch}, 400 {@code classroom.invalid_request}, 429
	 * {@code classroom.rate_limited} / {@code classroom.too_many_joins}, 503 {@code classroom.unavailable} (no provider configured)
	 * and {@code classroom.provider_unavailable}.
	 */
	JoinTicket join(String ownerType, UUID ownerId, JoinRequest request);

	/**
	 * Cancellation (a refund, a suspension): every seat is revoked, the room can never be joined again, and the provider is asked to
	 * end the live session and disable the meeting (retried later when it cannot be reached). No room yet: nothing happens.
	 */
	void revokeAll(String ownerType, UUID ownerId);

	/** The lesson is over: the room can never be joined again and the provider ends the live session and disables the meeting. */
	void end(String ownerType, UUID ownerId);

	/** Per seat: present or not and for how long (from verified provider notices and the session report). Empty without a room. */
	List<SeatAttendance> attendance(String ownerType, UUID ownerId);

	/**
	 * Whether the room's presence was reconciled with the provider's session report by the nightly job (M46: an owner that decides money
	 * from {@link #attendance} waits for it, or for its own longer wait, because a provider notice we refused is not sent again). False
	 * without a room.
	 */
	boolean reconciled(String ownerType, UUID ownerId);

}
