package com.nemaz.school.notifications.infrastructure;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Push delivery ({@code school.push.*}). {@code provider} is {@code expo} or {@code log}; deployed
 * environments must choose (no default, startup fails otherwise). {@code log} only writes a masked
 * line per push and is refused outside the local and test profiles unless {@code allowLog}.
 * {@code webpush} switches browser push on when it carries a VAPID key pair.
 */
@ConfigurationProperties("school.push")
public record PushProperties(@DefaultValue("") String provider, @DefaultValue("false") boolean allowLog,
		@DefaultValue Expo expo, @DefaultValue WebPush webpush) {

	/** Expo push service. {@code accessToken} is optional ({@code EXPO_ACCESS_TOKEN}, "enhanced security"). */
	public record Expo(@DefaultValue("https://exp.host") URI baseUrl, @DefaultValue("") String accessToken,
			@DefaultValue("PT10S") Duration timeout) {

		@Override
		public String toString() {
			return "Expo[baseUrl=" + this.baseUrl + ", accessToken redacted]";
		}

	}

	/**
	 * Browser push (RFC 8030 with VAPID, RFC 8292, and aes128gcm payloads, RFC 8291). Off while no key pair is set.
	 * The keys are the usual base64url text: the 65 byte uncompressed public point and the 32 byte private scalar.
	 * {@code subject} is a {@code mailto:} or {@code https:} contact for the push services. {@code allowedHosts}
	 * limits where a subscription may point (a subscription endpoint is a URL the server calls: it must be a real push
	 * service, never an address of ours); a host matches itself and its subdomains.
	 */
	public record WebPush(@DefaultValue("") String vapidPublicKey, @DefaultValue("") String vapidPrivateKey,
			@DefaultValue("") String subject,
			@DefaultValue({ "fcm.googleapis.com", "push.services.mozilla.com", "push.apple.com",
					"notify.windows.com" }) List<String> allowedHosts,
			@DefaultValue("PT10S") Duration timeout, @DefaultValue("PT24H") Duration ttl) {

		public boolean enabled() {
			return !this.vapidPublicKey.isBlank() && !this.vapidPrivateKey.isBlank();
		}

		@Override
		public String toString() {
			return "WebPush[enabled=" + enabled() + ", keys redacted]";
		}

	}

}
