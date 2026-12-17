package com.nemaz.school.settlements.application;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tenancy.SettingChangeGuard;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Who may change the {@code settlements.*} settings (D46), through whatever endpoint carries the change (the generic settings API that a
 * country administrator also reaches, included): {@code platform.school_payouts.manage} <b>at platform scope</b>, also for a change at
 * country level, because how schools are paid is the platform's money (403 {@code settlement.finance_required}). A change made outside a
 * request (a job, a test fixture) has no signed-in user and is not asked.
 */
@Component
class SettlementSettingsGuard implements SettingChangeGuard {

	private final ObjectProvider<AccessControl> access;

	SettlementSettingsGuard(ObjectProvider<AccessControl> access) {
		this.access = access;
	}

	@Override
	public void check(Change change) {
		if (!change.key().startsWith("settlements.")) {
			return;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user != null && !this.access.getObject().can(user, Permissions.PLATFORM_SCHOOL_PAYOUTS_MANAGE, AccessScope.platform())) {
			throw ApiException.forbidden("settlement.finance_required");
		}
	}

}
