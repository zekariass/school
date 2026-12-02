package com.nemaz.school.governance;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * The identity facts a data-subject request needs (M21a), implemented by the {@code identity} module so that governance does not
 * depend on it (identity registers a {@link PersonalDataHook}).
 */
public interface IdentityVerification {

	/**
	 * When the sign-in behind the caller's session family happened (the first row of the family, not the latest refresh): a
	 * request needs a recent sign-in. Empty for an unknown, revoked or someone else's session.
	 */
	Optional<Instant> signedInAt(UUID userId, UUID sessionFamilyId);

	/** True for a school-managed account (a child's account without its own contact details): it cannot file a request itself. */
	boolean isManagedAccount(UUID userId);

	/** True when the account exists and has not been erased. */
	boolean isLiveAccount(UUID userId);

}
