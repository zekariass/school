package com.nemaz.school.common.web;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The client address and user agent of the current HTTP request, for rate limits, sessions
 * and the audit log.
 * <p>
 * The address is, in this order:
 * <ol>
 * <li>the address the <b>school web server vouched for</b>: the request attribute {@link #TRUSTED_CLIENT_IP}, which only
 * {@code system.security.WebForwardedIpFilter} sets, and only for a request that carried the shared secret
 * ({@code X-School-Web-Secret}, constant-time comparison) with a valid {@code X-School-Client-Ip}. All web sign-ins reach the
 * API from the web server, so without it they would share one rate-limit bucket;</li>
 * <li>otherwise {@code request.getRemoteAddr()}: the connection's address, which behind a proxy or load balancer is the proxy's
 * unless {@code server.forward-headers-strategy} is configured for a trusted proxy.</li>
 * </ol>
 * {@code X-Forwarded-For}, {@code X-School-Client-Ip} and any other header are never read here, because any client can send them.
 */
public final class ClientRequests {

	/** Request attribute holding the client address the web server vouched for (set by the forwarded-address filter only). */
	public static final String TRUSTED_CLIENT_IP = ClientRequests.class.getName() + ".TRUSTED_CLIENT_IP";

	private static final int MAX_USER_AGENT = 512;

	private ClientRequests() {
	}

	/** The current servlet request, or null outside a request (startup, scheduled jobs). */
	public static HttpServletRequest current() {
		RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
		return (attributes instanceof ServletRequestAttributes servlet) ? servlet.getRequest() : null;
	}

	public static String ip() {
		HttpServletRequest request = current();
		if (request == null) {
			return null;
		}
		if (request.getAttribute(TRUSTED_CLIENT_IP) instanceof String vouched) {
			return vouched;
		}
		return request.getRemoteAddr();
	}

	/**
	 * The key per-address limits count under: an IPv4 address as is ({@code v4:a.b.c.d}), an IPv6 address by its /64 network
	 * ({@code v6:} and 16 hex digits), because one home, phone or server usually holds a whole /64 and can rotate addresses
	 * inside it. {@code null} stays {@code null}; a value that is not an IP literal is returned unchanged (no name lookup).
	 */
	public static String addressBucket(String ip) {
		if (ip == null || ip.isBlank()) {
			return null;
		}
		String literal = ip.trim();
		try {
			byte[] raw = java.net.InetAddress.ofLiteral(literal.replace("[", "").replace("]", "")).getAddress();
			if (raw.length == 16) {
				return "v6:" + java.util.HexFormat.of().formatHex(raw, 0, 8);
			}
			return "v4:" + java.net.InetAddress.getByAddress(raw).getHostAddress();
		}
		catch (IllegalArgumentException | java.net.UnknownHostException ex) {
			return literal;
		}
	}

	/**
	 * The wider network of an IPv6 client: its /48 ({@code v6n:} and 12 hex digits), the usual size of a site's allocation, which holds
	 * 65 536 /64 networks a client could rotate through. {@code null} for an IPv4 address, an empty value or anything that is not an
	 * IPv6 literal (there is no wider bucket to count against).
	 */
	public static String addressBucket48(String ip) {
		if (ip == null || ip.isBlank()) {
			return null;
		}
		try {
			byte[] raw = java.net.InetAddress.ofLiteral(ip.trim().replace("[", "").replace("]", "")).getAddress();
			return (raw.length == 16) ? "v6n:" + java.util.HexFormat.of().formatHex(raw, 0, 6) : null;
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	public static String userAgent() {
		HttpServletRequest request = current();
		if (request == null) {
			return null;
		}
		String agent = request.getHeader("User-Agent");
		if (agent == null || agent.isBlank()) {
			return null;
		}
		return (agent.length() > MAX_USER_AGENT) ? agent.substring(0, MAX_USER_AGENT) : agent;
	}

}
