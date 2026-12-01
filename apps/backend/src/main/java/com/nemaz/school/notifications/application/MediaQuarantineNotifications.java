package com.nemaz.school.notifications.application;

import com.nemaz.school.media.MediaQuarantined;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Tells the uploader that a file was not accepted by the malware scan (U-11). The text is the same generic sentence for an
 * infected file and for one that could not be scanned: no file name, no signature, no child or school name, no link. Idempotent:
 * the outbox delivers at least once, so a media is announced once.
 */
@Component
class MediaQuarantineNotifications {

	static final String TYPE = "MEDIA_REJECTED";

	static final String SOURCE = "media";

	private final NotificationService notifications;

	MediaQuarantineNotifications(NotificationService notifications) {
		this.notifications = notifications;
	}

	@ApplicationModuleListener
	void on(MediaQuarantined event) {
		if (this.notifications.alreadyNotified(event.ownerId(), TYPE, SOURCE, event.mediaId())) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(TYPE, event.ownerId())
			.school(event.schoolId())
			.source(SOURCE, event.mediaId())
			.build());
	}

}
