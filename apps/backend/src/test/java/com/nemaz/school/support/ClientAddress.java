package com.nemaz.school.support;

import java.util.concurrent.ThreadLocalRandom;

import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The address a MockMvc request seems to come from. Per-address rate limits (sign-in, the public emergency information) live in
 * Redis for the whole shared test context, so a test that makes many requests uses a random address of its own instead of the
 * default 127.0.0.1 that every other test shares.
 */
public final class ClientAddress {

	private ClientAddress() {
	}

	/** A random 10.x.x.x address. */
	public static String random() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + (1 + r.nextInt(254));
	}

	/** Makes the request come from {@code ip} (the connection address, as seen by {@code getRemoteAddr()}). */
	public static RequestPostProcessor from(String ip) {
		return (request) -> {
			request.setRemoteAddr(ip);
			return request;
		};
	}

	/** Makes the request come from a random address of its own. */
	public static RequestPostProcessor fromRandom() {
		return from(random());
	}

}
