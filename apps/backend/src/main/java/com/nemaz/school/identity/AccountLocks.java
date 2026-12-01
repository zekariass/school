package com.nemaz.school.identity;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * The platform lock of an account (M13d, docs/Safeguarding_Rules.md S2.4 and S7.1) for other modules: a moderation case
 * decided SUSPEND_USER at platform level, or lifted it. The platform endpoints ({@code POST /platform/users/{id}/lock|unlock})
 * and these methods are the only ways an account becomes LOCKED or ACTIVE again, and both apply the same rules:
 * <ul>
 * <li>locking makes an ACTIVE account LOCKED and revokes every session through the token service ({@code SessionsRevoked}
 * closes the sockets and push devices); nothing is deleted;</li>
 * <li>only a PLATFORM_ADMIN locks or unlocks an account that holds a role at PLATFORM or COUNTRY scope ("platform staff"):
 * everybody else gets 403 {@code user.lock_not_allowed};</li>
 * <li>every change is a row of the append-only {@code account_lock_actions} (reason code {@code MODERATION_CASE} and the case
 * id here; no note) and an audit row {@code user.lock} / {@code user.unlock}.</li>
 * </ul>
 * The caller has checked {@code platform.users.lock}. Joins the caller's transaction.
 */
public interface AccountLocks {

	/** Locks the account for a case decision; {@link Result#UNCHANGED} when it was already LOCKED. */
	Result lockForCase(CurrentUser actor, UUID userId, UUID caseId);

	/** Unlocks the account when a case's platform lock is lifted; {@link Result#UNCHANGED} when it was not LOCKED. */
	Result unlockForCase(CurrentUser actor, UUID userId, UUID caseId);

	enum Result {

		/** The status changed and the action was recorded. */
		CHANGED,

		/** The account was already in the requested state: nothing changed or was recorded. */
		UNCHANGED,

		/** The account cannot be locked (DEACTIVATED, deleted, PENDING or SUSPENDED): nothing changed. */
		NOT_APPLICABLE

	}

}
