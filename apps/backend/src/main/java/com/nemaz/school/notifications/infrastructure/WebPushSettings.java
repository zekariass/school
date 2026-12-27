package com.nemaz.school.notifications.infrastructure;

import java.util.List;

/**
 * Whether browser push is switched on ({@code enabled}: a VAPID key pair is configured), the VAPID public key the
 * browser subscribes with (public by design) and the hosts a subscription may point at.
 */
public record WebPushSettings(boolean enabled, String publicKey, List<String> allowedHosts) {

	public static WebPushSettings off() {
		return new WebPushSettings(false, null, List.of());
	}

}
