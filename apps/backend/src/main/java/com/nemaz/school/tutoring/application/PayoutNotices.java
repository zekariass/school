package com.nemaz.school.tutoring.application;

import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.stereotype.Component;

/**
 * The tutor's payout notices (M49; types in {@code R__50_notification_types.sql}, texts in both bundles). <b>Generic</b>: never an amount,
 * an account number, a bank, a reference or a reason; the path carries the request id (or nothing) only. Each once per source.
 */
@Component
class PayoutNotices {

	static final String ACCOUNT_VERIFIED = "TUTORING_PAYOUT_ACCOUNT_VERIFIED";

	static final String ACCOUNT_REJECTED = "TUTORING_PAYOUT_ACCOUNT_REJECTED";

	static final String PAID = "TUTORING_PAYOUT_PAID";

	static final String REJECTED = "TUTORING_PAYOUT_REJECTED";

	static final String FAILED = "TUTORING_PAYOUT_FAILED";

	private final NotificationService notifications;

	PayoutNotices(NotificationService notifications) {
		this.notifications = notifications;
	}

	private void send(String type, UUID tutorId, String path, String sourceType, UUID sourceId) {
		if (tutorId == null || this.notifications.alreadyNotified(tutorId, type, sourceType, sourceId)) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(type, tutorId).path(path).source(sourceType, sourceId).build());
	}

	void accountDecided(UUID tutorId, UUID accountId, boolean verified) {
		send(verified ? ACCOUNT_VERIFIED : ACCOUNT_REJECTED, tutorId, "/tutoring/wallet", "tutor_payout_account", accountId);
	}

	void payout(UUID tutorId, UUID payoutId, String type) {
		send(type, tutorId, "/tutoring/wallet/payouts/" + payoutId, "tutor_payout_request", payoutId);
	}

}
