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

	/** True in local and test profiles only (plain http, this machine, the Africa's Talking sandbox). */
	public boolean insecureAllowed() {
		return this.props.allowInsecureUrls();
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
				if (internal(address)) {
					return "url_host_internal";
				}
			}
		}
		catch (UnknownHostException ex) {
			return "url_host_unknown";
		}
		return "";
	}

	/**
	 * An address a provider must never be reached at: loopback, any-local, link-local, site-local, multicast, and the ranges Java does
	 * not name: IPv4 0.0.0.0/8, carrier-grade NAT 100.64.0.0/10, IETF 192.0.0.0/24, benchmarking 198.18.0.0/15, reserved 240.0.0.0/4,
	 * IPv6 unique-local fc00::/7 and the NAT64 prefix 64:ff9b::/96 (which embeds an IPv4 address).
	 */
	static boolean internal(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
				|| address.isMulticastAddress()) {
			return true;
		}
		byte[] b = address.getAddress();
		if (b.length == 4) {
			int a = b[0] & 0xff;
			int c = b[1] & 0xff;
			return a == 0 || (a == 100 && c >= 64 && c <= 127) || (a == 192 && c == 0 && (b[2] & 0xff) == 0)
					|| (a == 198 && (c == 18 || c == 19)) || a >= 240;
		}
		if (b.length == 16) {
			boolean nat64 = (b[0] == 0x00 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b);
			return (b[0] & 0xfe) == 0xfc || nat64;
		}
		return false;
	}

}
