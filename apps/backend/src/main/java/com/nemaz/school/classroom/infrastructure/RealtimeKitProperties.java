package com.nemaz.school.classroom.infrastructure;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.classroom.realtimekit.*}: the Cloudflare RealtimeKit adapter (M45). The API token is never a value here: the
 * configuration names the environment variable that holds it ({@code apiTokenRef}, prefix {@code SCHOOL_CLASSROOM_SECRET_}), read at
 * call time. {@code DeploymentConfigValidator} refuses a deployed profile that switches the adapter on without account, app, token
 * reference (and its variable) or with a host outside the allow-list. {@link #toString} names no value.
 *
 * @param enabled whether the adapter bean exists (default off)
 * @param baseUrl the API root; {@code accounts/{accountId}/realtime/kit/{appId}/} is appended (host allow-listed:
 * {@code api.cloudflare.com})
 * @param accountId the Cloudflare account id
 * @param appId the RealtimeKit app id
 * @param apiTokenRef the NAME of the environment variable that holds the API token ({@code SCHOOL_CLASSROOM_SECRET_...})
 * @param webhookKeyUrl where the provider publishes the public key of its webhook signatures (host allow-listed:
 * {@code api.realtime.cloudflare.com}); fetched lazily, cached, refreshed at most every {@code webhookKeyRefresh} when a signature
 * does not verify
 * @param webhookPublicKey optional pinned PEM public key (SubjectPublicKeyInfo); when set it is used instead of fetching
 * @param webhookKeyRefresh the shortest time between two fetches of the key
 * @param connectTimeout connect timeout of every call
 * @param requestTimeout timeout of one request
 * @param allowInsecureUrls local and test only: plain http and any host (a mock server on this machine); deployed profiles refuse it
 */
@ConfigurationProperties("school.classroom.realtimekit")
public record RealtimeKitProperties(@DefaultValue("false") boolean enabled,
		@DefaultValue("https://api.cloudflare.com/client/v4") URI baseUrl, String accountId, String appId, String apiTokenRef,
		@DefaultValue("https://api.realtime.cloudflare.com/.well-known/webhooks.json") URI webhookKeyUrl, String webhookPublicKey,
		@DefaultValue("PT10M") Duration webhookKeyRefresh, @DefaultValue("PT5S") Duration connectTimeout,
		@DefaultValue("PT15S") Duration requestTimeout, @DefaultValue("false") boolean allowInsecureUrls) {

	/** The only shape of the token reference. */
	public static final Pattern TOKEN_REF = Pattern.compile("^SCHOOL_CLASSROOM_SECRET_[A-Z0-9_]{1,40}$");

	/** Account and app ids as they may appear in a URL path. */
	public static final Pattern ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");

	public boolean pinnedKey() {
		return this.webhookPublicKey != null && !this.webhookPublicKey.isBlank();
	}

	@Override
	public String toString() {
		return "RealtimeKitProperties[enabled=" + this.enabled + ", pinnedKey=" + pinnedKey() + ", redacted]";
	}

}
