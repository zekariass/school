package com.nemaz.school.identity;

import java.util.UUID;

/**
 * Somebody signed in to the account on a device it had not used before (U-51), or on a client that does not say which device it is.
 * A device is a random id the client keeps (the web's httpOnly device cookie, the phone's secure store) and sends as
 * {@code X-School-Device}; the API stores only its SHA-256 with the account id, so there is no fingerprint. Not published for the
 * account's very first sign-in or a student's class-code sign-in. The notifications module tells the owner with a generic text
 * (never the device, the address, the place or the time zone). {@code eventId} is unique per sign-in. Delivered at least once.
 */
public record NewDeviceSignIn(UUID eventId, UUID userId) {
}
