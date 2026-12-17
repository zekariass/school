package com.nemaz.school.tutoring.application;

import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.stereotype.Component;

/**
 * The notifications of reviews (M50; types in {@code R__50_notification_types.sql}, texts in both bundles). <b>Generic</b>: never the
 * rating, the words, a child's name or a tutor's name; the path carries nothing of the review. Sent once per recipient, type and review.
 */
@Component
class ReviewNotices {

	static final String RECEIVED = "TUTORING_REVIEW_RECEIVED";

	static final String REPLIED = "TUTORING_REVIEW_REPLIED";

	static final String SOURCE = "tutor_review";

	private final NotificationService notifications;

	ReviewNotices(NotificationService notifications) {
		this.notifications = notifications;
	}

	/** To the tutor: somebody wrote a review (the tutor's own page of reviews). */
	void received(UUID tutorId, UUID reviewId) {
		send(RECEIVED, tutorId, "/tutoring/teaching/reviews", reviewId);
	}

	/** To the author: the tutor replied (the lesson or class the review is about). */
	void replied(UUID authorId, UUID reviewId, UUID bookingId, UUID enrolmentId) {
		String path = (bookingId != null) ? LessonNotices.familyPath(bookingId) : GroupNotices.familyPath(enrolmentId);
		send(REPLIED, authorId, path, reviewId);
	}

	private void send(String type, UUID recipient, String path, UUID reviewId) {
		if (recipient == null || this.notifications.alreadyNotified(recipient, type, SOURCE, reviewId)) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(type, recipient).path(path).source(SOURCE, reviewId).build());
	}

}
