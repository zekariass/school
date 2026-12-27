package com.nemaz.school.notifications.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.Locale;

/**
 * Where a browser push subscription may point. The endpoint is a URL the server calls with the person's message, so it
 * must be a real push service: https on the default port, no credentials, and a host that is (a subdomain of) an
 * allowed one. This is the server-side request forgery guard; it runs when a device registers and again when sending.
 */
public final class WebPushEndpoints {

	private WebPushEndpoints() {
	}

	public static boolean allowed(String endpoint, Collection<String> allowedHosts) {
		return host(endpoint, allowedHosts) != null;
	}

	/** The endpoint's lower-case host when it passes, else null. */
	public static String host(String endpoint, Collection<String> allowedHosts) {
		if (endpoint == null || endpoint.length() > 2048) {
			return null;
		}
		URI uri;
		try {
			uri = new URI(endpoint);
		}
		catch (URISyntaxException ex) {
			return null;
		}
		String host = uri.getHost();
		if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null
				|| (uri.getPort() != -1 && uri.getPort() != 443) || uri.getFragment() != null) {
			return null;
		}
		String lower = host.toLowerCase(Locale.ROOT);
		for (String allowed : allowedHosts) {
			String a = allowed.strip().toLowerCase(Locale.ROOT);
			if (!a.isEmpty() && (lower.equals(a) || lower.endsWith("." + a))) {
				return lower;
			}
		}
		return null;
	}

}
