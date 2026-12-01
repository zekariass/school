package com.nemaz.school.system.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;

import com.nemaz.school.common.web.ClientAddresses;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.system.SchoolProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lets the school web server tell the API the real client address of a browser it forwards (U-40).
 * <p>
 * Every web sign-in reaches the API from the web server, so by connection address all web students and parents would share one
 * rate-limit bucket (20 failed class-code tries per 15 minutes would lock a whole school out). The web server therefore sends two
 * headers: {@value #SECRET_HEADER} (a secret both services share, {@code school.web.forwarded-ip.secret}) and
 * {@value #IP_HEADER} (the client address its own reverse proxy saw). <b>Only</b> a request whose secret equals the configured
 * one, compared in constant time, has its {@value #IP_HEADER} read, and only when it is exactly one valid IPv4 or IPv6 literal
 * (normalised); that address becomes {@link ClientRequests#ip()}, which every rate limiter, session and audit row uses.
 * <p>
 * In every other case (no secret configured, no header, a wrong secret, an invalid or repeated address) the headers are ignored
 * and the connection address is used, so a client that calls the API directly can never choose its own address. Nothing about
 * the secret is ever logged or echoed, and a value that arrived with the request is never trusted as "already vouched for".
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class WebForwardedIpFilter extends OncePerRequestFilter {

	/** The shared secret, sent by the web server only. */
	public static final String SECRET_HEADER = "X-School-Web-Secret";

	/** The client address as the web server's reverse proxy saw it. */
	public static final String IP_HEADER = "X-School-Client-Ip";

	private final byte[] configuredDigest;

	public WebForwardedIpFilter(SchoolProperties properties) {
		String secret = properties.web().forwardedIp().secret();
		this.configuredDigest = (secret == null || secret.isBlank()) ? null : digest(secret.trim());
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		// nothing that came with the request is ever "already vouched for"
		request.removeAttribute(ClientRequests.TRUSTED_CLIENT_IP);
		String vouched = vouchedAddress(request);
		if (vouched != null) {
			request.setAttribute(ClientRequests.TRUSTED_CLIENT_IP, vouched);
		}
		chain.doFilter(request, response);
	}

	/** The normalised client address when the request proves it comes from the web server, else null. */
	private String vouchedAddress(HttpServletRequest request) {
		if (this.configuredDigest == null) {
			return null;
		}
		String presented = single(request, SECRET_HEADER);
		if (presented == null || !secretMatches(presented, this.configuredDigest)) {
			return null;
		}
		String address = single(request, IP_HEADER);
		return (address != null) ? ClientAddresses.normalize(address) : null;
	}

	/** The value of a header that appears exactly once, else null (a repeated header is never trusted). */
	private static String single(HttpServletRequest request, String name) {
		Enumeration<String> values = request.getHeaders(name);
		if (values == null || !values.hasMoreElements()) {
			return null;
		}
		String first = values.nextElement();
		return values.hasMoreElements() ? null : first;
	}

	/**
	 * Compares a presented secret with the configured one in constant time: both are hashed (so their lengths do not matter and
	 * a prefix tells nothing) and the digests are compared with {@link MessageDigest#isEqual}, which does not stop at the first
	 * difference.
	 */
	static boolean secretMatches(String presented, byte[] configuredDigest) {
		return MessageDigest.isEqual(digest(presented.trim()), configuredDigest);
	}

	/** For tests: the digest form of a configured secret. */
	static byte[] digestOf(String secret) {
		return digest(secret.trim());
	}

	private static byte[] digest(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is always available", ex);
		}
	}

}
