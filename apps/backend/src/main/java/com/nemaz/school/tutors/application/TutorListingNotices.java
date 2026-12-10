package com.nemaz.school.tutors.application;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.stereotype.Component;

/**
 * The generic notices about a tutor's listing subscription. The texts are fixed sentences in both languages: they say that something
 * about the listing changed and where to look, never an amount, a price, a plan, a date or a reason.
 */
@Component
class TutorListingNotices {

	static final String ENDING = "TUTOR_LISTING_ENDING";

	static final String GRACE = "TUTOR_LISTING_GRACE";

	static final String EXPIRED = "TUTOR_LISTING_EXPIRED";

	static final String PAID = "TUTOR_LISTING_PAID";

	private static final String PATH = "/tutors/me/listing-subscription";

	private final NotificationService notifications;

	TutorListingNotices(NotificationService notifications) {
		this.notifications = notifications;
	}

	/** Sends the notice once for this source (a delivery that happens twice, or a job that runs twice, tells the tutor once). */
	boolean once(String type, UUID tutorId, String sourceType, UUID sourceId) {
		if (this.notifications.alreadyNotified(tutorId, type, sourceType, sourceId)) {
			return false;
		}
		this.notifications.notify(NotificationRequest.to(type, tutorId).path(PATH).source(sourceType, sourceId).build());
		return true;
	}

	/** A source id that is the same for the same subscription, period end, kind and offset (so a reminder is sent once per offset). */
	static UUID sourceOf(UUID subscriptionId, Object periodEnd, String kind, int days) {
		return UUID.nameUUIDFromBytes((subscriptionId + "|" + periodEnd + "|" + kind + "|" + days).getBytes(StandardCharsets.UTF_8));
	}

}
