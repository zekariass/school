package com.nemaz.school.notifications.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * A registered phone or browser. {@code pushToken} is a capability (for a browser, the subscription endpoint) and
 * {@code webP256dh}/{@code webAuth} are the keys of a browser subscription: none of them is ever printed.
 */
public record PushDevice(UUID id, UUID userId, UUID sessionFamilyId, String platform, String provider,
		String pushToken, String appVersion, String deviceModel, String locale, Instant createdAt,
		Instant lastSeenAt, String webP256dh, String webAuth) {

	@Override
	public String toString() {
		return "PushDevice[" + this.id + ", " + this.platform + "/" + this.provider + ", token redacted]";
	}

}
