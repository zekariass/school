package com.nemaz.school.tutors.application;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tenancy.SettingChangeGuard;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Money settings of the tutor marketplace (docs/Tutor_Marketplace.md section 8): the commission ({@code tutoring.commission_*}), the
 * payout amounts ({@code tutoring.payout_*}) and the classroom cost rates ({@code classroom.cost.*}, the exchange rates included)
 * change only with {@code platform.tutoring.finance} held at PLATFORM scope, through whatever endpoint carries the change (the generic
 * settings API that a country administrator also reaches, included). A change made outside a request (a job, a test fixture) has no
 * signed-in user and is not asked. The ranges themselves are the definitions' floors and ceilings.
 */
@Component
class TutoringSettingsGuard implements SettingChangeGuard {

	private final ObjectProvider<AccessControl> access;

	TutoringSettingsGuard(ObjectProvider<AccessControl> access) {
		this.access = access;
	}

	static boolean isMoney(String key) {
		return key.startsWith("tutoring.commission_") || key.startsWith("tutoring.payout_") || key.startsWith("classroom.cost.");
	}

	@Override
	public void check(Change change) {
		if (!isMoney(change.key())) {
			return;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user != null && !this.access.getObject().can(user, Permissions.PLATFORM_TUTORING_FINANCE, AccessScope.platform())) {
			throw ApiException.forbidden("tutoring.finance_required");
		}
	}

}
