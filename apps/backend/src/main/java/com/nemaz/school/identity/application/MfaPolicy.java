package com.nemaz.school.identity.application;

import java.util.Collection;
import java.util.Set;

import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.RoleGrant;
import com.nemaz.school.common.security.ScopeLevel;

/**
 * Who must have a second factor (U-51). An account is <b>privileged</b> when one of its ACTIVE role grants
 * <ol>
 * <li>is held at PLATFORM or COUNTRY scope (platform administrators, moderators, support agents, platform safeguarding leads,
 * country administrators, and any custom role at those scopes), or</li>
 * <li>carries any {@code platform.*} permission at any scope (organization administrators: schools and role grants), or</li>
 * <li>carries one of {@link #PRIVILEGED_PERMISSIONS}: a school's safeguarding ({@code school.safeguarding.read|manage}), the audited
 * review of conversations ({@code school.messaging.review}) or school administration ({@code school.settings.manage}, which
 * SCHOOL_ADMIN and every role above it holds).</li>
 * </ol>
 * Teachers (class memberships, not roles), campus administrators, finance roles, school staff, guardians and students are not
 * privileged; they may still enrol, and then their sign-in asks for the second factor too. The rule reads the grants of the request
 * (fresh per request), so a role granted during a session takes effect on the next request.
 */
public final class MfaPolicy {

	/** School permissions that make an account privileged wherever they are held. */
	public static final Set<String> PRIVILEGED_PERMISSIONS = Set.of(Permissions.SCHOOL_SAFEGUARDING_READ,
			Permissions.SCHOOL_SAFEGUARDING_MANAGE, Permissions.SCHOOL_MESSAGING_REVIEW, Permissions.SCHOOL_SETTINGS_MANAGE);

	private MfaPolicy() {
	}

	public static boolean privileged(Collection<RoleGrant> grants) {
		for (RoleGrant grant : grants) {
			ScopeLevel level = grant.scope().level();
			if (level == ScopeLevel.PLATFORM || level == ScopeLevel.COUNTRY) {
				return true;
			}
			for (String permission : grant.permissions()) {
				if (permission.startsWith("platform.") || PRIVILEGED_PERMISSIONS.contains(permission)) {
					return true;
				}
			}
		}
		return false;
	}

}
