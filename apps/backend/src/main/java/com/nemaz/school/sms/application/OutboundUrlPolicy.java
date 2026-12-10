package com.nemaz.school.sms.application;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Where a provider may be called. A platform administrator writes a provider's URL, so the platform decides which hosts are
 * reachable: https only, no user information, no redirects (the adapters never follow one), only the hosts the operator listed in
 * {@code school.sms.gateway-allowed-hosts} (plus the built-in hosts of the Africa's Talking adapter), and never an address that
 * is loopback, private, link-local or otherwise internal (checked when the provider is saved and again at every send, so a name
 * that later points inside is refused). Local and test profiles may relax this with {@code school.sms.allow-insecure-urls}.
 */
@Component
public class OutboundUrlPolicy {

	/** The hosts of Africa's Talking: built in, because the adapter is code, not configuration. */
	static final Set<String> BUILT_IN_HOSTS = Set.of("api.africastalking.com", "api.sandbox.africastalking.com");

	private final SmsProperties props;

	public OutboundUrlPolicy(SmsProperties props) {
		this.props = props;
	}

	/** Empty when {@code url} may be called; otherwise a short stable code (never the URL). */
	public String problem(String url, boolean builtInHostsAllowed) {
		URI uri;
		try {
			uri = URI.create(url);
		}
		catch (IllegalArgumentException ex) {
			return "url_invalid";
		}
		String scheme = (uri.getScheme() != null) ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
		String host = (uri.getHost() != null) ? uri.getHost().toLowerCase(Locale.ROOT) : "";
		if (host.isEmpty() || uri.getUserInfo() != null) {
			return "url_invalid";
		}
		if (this.props.allowInsecureUrls()) {
			return (scheme.equals("http") || scheme.equals("https")) ? "" : "url_invalid";
		}
		if (!scheme.equals("https")) {
			return "url_not_https";
		}
		List<String> allowed = this.props.gatewayAllowedHosts().stream().map((h) -> h.trim().toLowerCase(Locale.ROOT)).toList();
		if (!allowed.contains(host) && !(builtInHostsAllowed && BUILT_IN_HOSTS.contains(host))) {
			return "url_host_not_allowed";
		}
		try {
			for (InetAddress address : InetAddress.getAllByName(host)) {
				if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
						|| address.isSiteLocalAddress() || address.isMulticastAddress() || isUniqueLocalV6(address)) {
					return "url_host_internal";
				}
			}
		}
		catch (UnknownHostException ex) {
			return "url_host_unknown";
		}
		return "";
	}

	/** IPv6 unique-local addresses (fc00::/7) are private too, and Java does not call them site-local. */
	private static boolean isUniqueLocalV6(InetAddress address) {
		byte[] bytes = address.getAddress();
		return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
	}

}
