package com.nemaz.school.schoolbilling.application;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tenancy.SettingChangeGuard;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Who may change the {@code school_billing.*} settings, through whatever endpoint carries the change (the generic settings API that a
 * country administrator or a school administrator also reaches, included): {@code platform.billing.manage} <b>at platform scope</b>.
 * It is the platform's money: a country administrator cannot give a trial of a year, and a school cannot switch its own billing on
 * or off. A change made outside a request (a job, a test fixture) has no signed-in user and is not asked.
 */
@Component
class SchoolBillingSettingsGuard implements SettingChangeGuard {

	private final ObjectProvider<AccessControl> access;

	SchoolBillingSettingsGuard(ObjectProvider<AccessControl> access) {
		this.access = access;
	}

	@Override
	public void check(Change change) {
		if (!change.key().startsWith("school_billing.")) {
			return;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user != null && !this.access.getObject().can(user, Permissions.PLATFORM_BILLING_MANAGE, AccessScope.platform())) {
			throw ApiException.forbidden("school_billing.settings_forbidden");
		}
	}

}
