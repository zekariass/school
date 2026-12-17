package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.identity.NewDeviceSignIn;
import com.nemaz.school.identity.infrastructure.MfaStore;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Notices a sign-in on a new device (U-51, ASVS 2.2.3). The client keeps a random device id of its own (the web server's httpOnly
 * {@code __Host-school_device} cookie, the phone's secure store) and sends it as {@value #HEADER} with the sign-in; nothing about
 * the device itself is read (no fingerprint, no user agent, no address). Only {@code SHA-256(userId ":" deviceId)} is stored, so
 * the same device id says nothing across accounts. A sign-in without the header, or with an id the account has not used, counts as
 * a new device and publishes {@link NewDeviceSignIn}, except for the account's first sign-in ever. Runs in the caller's
 * transaction.
 */
@Component
public class SignInDevices {

	/** The request header that carries the client's device id. */
	public static final String HEADER = "X-School-Device";

	/** 22 to 64 characters of base64url (128 to 384 random bits). */
	private static final Pattern DEVICE_ID = Pattern.compile("^[A-Za-z0-9_-]{22,64}$");

	private final MfaStore store;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	SignInDevices(MfaStore store, ApplicationEventPublisher events, Clock clock) {
		this.store = store;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * Records the sign-in of {@code userId} on the request's device. {@code signedInBefore}: the account had a sign-in before this
	 * one (its last sign-in time before it was updated); the first sign-in of an account is never "a new device".
	 */
	public void signedIn(UUID userId, boolean signedInBefore) {
		Instant now = this.clock.instant();
		String deviceId = deviceId();
		boolean isNew = (deviceId == null) || this.store.touchDevice(userId, Hashes.sha256Hex(userId + ":" + deviceId), now);
		if (isNew && signedInBefore) {
			this.events.publishEvent(new NewDeviceSignIn(Ids.newId(), userId));
		}
	}

	/** The request's well-formed device id, or null. */
	static String deviceId() {
		if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
			return null;
		}
		HttpServletRequest request = attributes.getRequest();
		String value = request.getHeader(HEADER);
		return (value != null && DEVICE_ID.matcher(value).matches()) ? value : null;
	}

}
