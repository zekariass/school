package com.nemaz.school.payments.application;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tenancy.SettingChangeGuard;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The {@code payments.reconciliation.*} platform settings (M29), read live, and their guard: only {@code platform.payments.reconcile} at
 * platform scope changes them, through whatever endpoint carries the change (a change outside a request, a job or a test fixture, is not
 * asked). Ships off: {@code payments.reconciliation.enabled} is false until the owner switches it on.
 */
@Component
class ReconciliationSettings implements SettingChangeGuard {

	static final String ENABLED = "payments.reconciliation.enabled";

	static final String WINDOW_DAYS = "payments.reconciliation.window_days";

	private final SettingsService settings;

	private final ObjectProvider<AccessControl> access;

	ReconciliationSettings(SettingsService settings, ObjectProvider<AccessControl> access) {
		this.settings = settings;
		this.access = access;
	}

	boolean enabled() {
		return this.settings.getBoolean(ENABLED, SettingScope.platform());
	}

	/** 403 {@code payment.reconciliation_disabled} while the reconciliation is off. */
	void requireEnabled() {
		if (!enabled()) {
			throw ApiException.forbidden("payment.reconciliation_disabled");
		}
	}

	int windowDays() {
		return this.settings.getInt(WINDOW_DAYS, SettingScope.platform()).orElse(14);
	}

	@Override
	public void check(Change change) {
		if (!change.key().startsWith("payments.reconciliation.")) {
			return;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user != null && !this.access.getObject().can(user, Permissions.PLATFORM_PAYMENTS_RECONCILE, AccessScope.platform())) {
			throw ApiException.forbidden("payment.reconciliation_finance_required");
		}
	}

}
