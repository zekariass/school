package com.nemaz.school.notifications;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What other modules use to notify people. Joins the caller's transaction. */
public interface NotificationService {

	/**
	 * Writes one inbox row per recipient (title and body rendered in the recipient's language) and
	 * publishes {@link NotificationsCreated}. Duplicate and unknown recipients are ignored.
	 *
	 * @return the ids of the notifications created
	 * @throws IllegalArgumentException when the type is unknown or the request is malformed (a
	 * programming error, not a user error)
	 */
	List<UUID> notify(NotificationRequest request);

	/** True when {@code userId} already has a notification of this type for this source (for idempotent listeners). */
	boolean alreadyNotified(UUID userId, String typeCode, String sourceType, UUID sourceId);

	/**
	 * True when {@code userId} has a notification of this type for this source that they have not read (or archived) yet:
	 * lets chatty sources (a conversation) keep one open notification instead of one per event.
	 */
	boolean hasUnread(UUID userId, String typeCode, String sourceType, UUID sourceId);

	/**
	 * Marks the user's unread notifications of the given types for this source as read (opening a conversation reads its
	 * message notifications), and tells the user's other open apps. Returns how many were marked.
	 */
	int markReadForSource(UUID userId, java.util.Collection<String> typeCodes, String sourceType, UUID sourceId);

	/**
	 * For each of the users who is inside their own quiet hours right now, when those end. Users not in quiet hours (or
	 * without quiet hours) are absent. Lets other channels (email, SMS) follow the same policy as push.
	 */
	Map<UUID, Instant> quietHoursEnds(Collection<UUID> userIds);

	/**
	 * Cancels the pushes of this source that are held back for quiet hours and not sent yet (a withdrawn announcement must
	 * not ring a phone later). Returns how many were cancelled.
	 */
	int cancelHeldBackPushes(String sourceType, UUID sourceId);

	/**
	 * Takes the inbox rows of this source out of everybody's inbox (archives them): content that a moderation case took down
	 * must not stay in a list as a title. Nothing is deleted and nobody is told; a later restore does not bring the rows back.
	 * Returns how many were archived.
	 */
	int archiveForSource(String sourceType, UUID sourceId);

}
