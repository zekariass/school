package com.nemaz.school.identity;

import java.util.UUID;

/**
 * A way to sign in to an account changed: its password was set, changed or reset by an administrator. Published in the
 * transaction of the change; the notifications module tells the account's owner with a generic text (never the password,
 * never who changed it). {@code changeId} is unique per change, so a listener can be idempotent. Delivered at least once.
 */
public record SignInMethodChanged(UUID changeId, UUID userId, Change change) {

	public enum Change {

		/** The owner set a first password. */
		PASSWORD_SET,

		/** The owner changed their password. */
		PASSWORD_CHANGED,

		/** An administrator set or reset the password of a managed account. */
		PASSWORD_RESET_BY_ADMIN

	}

}
