package com.nemaz.school.identity;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Account operations other modules may need when they create people on behalf of a school. The acting
 * administrator's authority is checked by the caller; this interface only guards invariants of accounts.
 * Joins the caller's transaction. Audit rows are written by the caller (it knows the school and the
 * actor's intent), except where noted.
 */
public interface UserAccounts {

	/**
	 * Finds the user by an exact normalized phone or email, or creates an ACTIVE STANDARD account whose
	 * destination counts as verified (the administrator vouches for it, as for {@code POST /platform/users}).
	 * When both are given and name different users, it is a 409. A match that is not ACTIVE is refused with a neutral 409
	 * ({@code user.contact_unavailable}, audited with the actor and school of the request, and counted against the actor);
	 * the answer never says what the account is. Never creates duplicates.
	 */
	ProvisionedUser findOrCreateVerified(ProvisionRequest request);

	/** A MANAGED, ACTIVE account without phone or email (R-31). {@code username} is optional and globally unique. */
	UUID createManaged(ManagedRequest request);

	/** Changes a MANAGED account's names, birth date, gender and username (absent = unchanged, blank username = clear). */
	void updateManaged(UUID userId, ManagedChange change);

	/** Sets a password that must be changed ({@code must_change}); other sessions of the account end. MANAGED accounts only. */
	void setInitialPassword(UUID userId, String password);

	/** Signs the account out everywhere (reason USER_INACTIVE), e.g. after a student's last enrollment ended. */
	void signOutEverywhere(UUID userId);

	/**
	 * Platform lock (M13, docs/Safeguarding_Rules.md S2.4): the ACTIVE account becomes LOCKED, every session ends through the
	 * token service (access tokens deny-listed, {@code SessionsRevoked} closes sockets and push devices) and nothing is deleted.
	 * Returns false when the account was not ACTIVE (nothing changed). The caller checks authority and audits.
	 */
	boolean lock(UUID userId);

	/** Reverses {@link #lock}: a LOCKED account becomes ACTIVE (it signs in again). False when it was not LOCKED. */
	boolean unlock(UUID userId);

	/**
	 * {@code actorId} is the administrator who adds the person and {@code schoolId} the school they add them to: both are named
	 * explicitly (a roster import runs without a signed-in user) and used to audit and count a refusal.
	 */
	record ProvisionRequest(String phone, String email, String country, String givenName, String familyName,
			String displayName, String preferredLanguageCode, UUID actorId, UUID schoolId) {

		public ProvisionRequest(String phone, String email, String country, String givenName, String familyName,
				String displayName, String preferredLanguageCode) {
			this(phone, email, country, givenName, familyName, displayName, preferredLanguageCode, null, null);
		}

	}

	/**
	 * {@code phoneE164} and {@code email} are the account's own; {@code typedPhoneE164} and {@code typedEmail} are what the
	 * request typed (normalized, null when not typed): an answer to the person who typed them shows only those.
	 */
	record ProvisionedUser(UUID id, boolean created, String displayName, String preferredLanguageCode, String phoneE164,
			String email, String typedPhoneE164, String typedEmail) {
	}

	/** {@code actorId} and {@code schoolId}: who creates the account and for which school (a roster import has no signed-in user). */
	record ManagedRequest(String givenName, String middleName, String familyName, LocalDate dateOfBirth, String gender,
			String username, String preferredLanguageCode, UUID actorId, UUID schoolId) {
	}

	record ManagedChange(String givenName, String middleName, String familyName, LocalDate dateOfBirth, String gender,
			String username, UUID actorId, UUID schoolId) {
	}

}
