package com.nemaz.school.identity;

import java.util.UUID;

/**
 * A way to sign in to an account changed: its password was set, changed or reset by an administrator, or its second factor was
 * switched on, switched off, reset by a platform administrator, given new recovery codes or passed with a recovery code (U-51).
 * Published in the transaction of the change; the notifications module tells the account's owner with a generic text (never the
 * password, a code, a secret or who changed it). {@code changeId} is unique per change, so a listener can be idempotent. Delivered
 * at least once. A future change of the phone number or e-mail address of an account publishes {@link Change#PHONE_CHANGED} or
 * {@link Change#EMAIL_CHANGED} (no endpoint changes them today).
 */
public record SignInMethodChanged(UUID changeId, UUID userId, Change change) {

	public enum Change {

		/** The owner set a first password. */
		PASSWORD_SET,

		/** The owner changed their password. */
		PASSWORD_CHANGED,

		/** An administrator set or reset the password of a managed account. */
		PASSWORD_RESET_BY_ADMIN,

		/** U-51: the owner switched the second factor on. */
		SECOND_FACTOR_ENABLED,

		/** U-51: the owner switched the second factor off. */
		SECOND_FACTOR_DISABLED,

		/** U-51: a platform administrator reset the second factor (every session ended). */
		SECOND_FACTOR_RESET_BY_ADMIN,

		/** U-51: the owner replaced the recovery codes. */
		RECOVERY_CODES_REPLACED,

		/** U-51: a recovery code was used to pass the second factor (one fewer is left). */
		RECOVERY_CODE_USED,

		/** Reserved: the phone number of the account changed (no endpoint changes it yet). */
		PHONE_CHANGED,

		/** Reserved: the e-mail address of the account changed (no endpoint changes it yet). */
		EMAIL_CHANGED;

		/** True for the changes of the second factor (their notice has its own generic text). */
		public boolean secondFactor() {
			return this == SECOND_FACTOR_ENABLED || this == SECOND_FACTOR_DISABLED || this == SECOND_FACTOR_RESET_BY_ADMIN
					|| this == RECOVERY_CODES_REPLACED || this == RECOVERY_CODE_USED;
		}

		/** True for a change of the phone number or e-mail address. */
		public boolean contact() {
			return this == PHONE_CHANGED || this == EMAIL_CHANGED;
		}

	}

}
