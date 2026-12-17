package com.nemaz.school.messaging.application;

import java.util.UUID;

/**
 * A message of a tutor inquiry became visible (published in the sending transaction; the delivery and the safety counts listen).
 * Ids and a kind only: the text never travels in an event (Messaging_Rules R14.10, R11.3).
 *
 * @param kind {@code FIRST_MESSAGE} (the inquiry was opened), {@code FIRST_REPLY} (the tutor's first answer) or {@code MESSAGE}
 * @param contactNotice whether the message looked like contact details or a payment request (a notice was recorded)
 */
public record TutorInquiryPosted(UUID messageId, UUID inquiryId, UUID conversationId, UUID senderId, String kind,
		boolean contactNotice) {
}
