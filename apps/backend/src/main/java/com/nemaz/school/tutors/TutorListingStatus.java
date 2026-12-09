package com.nemaz.school.tutors;

import java.util.UUID;

/**
 * <b>Is this tutor's listing live?</b> VERIFIED, LISTED (approved, not suspended, paused or expired) and with a live listing
 * subscription (TRIALING or ACTIVE, or PAST_DUE within the 7-day grace; D35), with an ACTIVE, plain account. The one question the
 * tutor inquiry (M27a, Messaging_Rules R14.3) asks of the listing before anybody may contact the tutor; it is answered from the
 * same SQL the directory uses ({@code TutorDirectoryAccess.VISIBLE}), so what can be contacted is exactly what can be found.
 * <p>
 * The listing subscription (M27 item 2) is built in the tutors and billing code: it adds the subscription to that one fragment (or
 * replaces the provisional bean of this port). Read live on every call; never cached.
 */
public interface TutorListingStatus {

	boolean isLive(UUID tutorId);

}
