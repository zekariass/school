package com.nemaz.school.tutors.application;

import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tenancy.SettingChangeGuard;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Who may change the marketplace settings (docs/Tutor_Marketplace.md section 8), through whatever endpoint carries the change (the
 * generic settings API that a country administrator also reaches, included): the permission is always asked <b>at PLATFORM scope</b>,
 * also for a change at country level, because the marketplace is the platform's product line.
 * <ul>
 * <li><b>Money</b> needs {@code platform.tutoring.finance}: {@code tutoring.commission_*}, {@code tutoring.payout_*},
 * {@code classroom.cost.*} (the exchange rates included), {@code tutoring.payments_enabled}, {@code tutor_listing.mode} (FREE gives the
 * listing away), {@code tutoring.cancel_free_hours} and {@code tutoring.durations} (what a lesson may be priced at); since M46 also
 * {@code tutoring.refund_*}, {@code tutoring.settlement_wait_hours}, {@code tutoring.earnings_hold_days} and
 * {@code tutoring.min_tutor_presence_pct} (when and how a lesson's money is decided); since M49 {@code tutoring.processing_cost_bps} (the
 * reports' fee estimate).</li>
 * <li><b>Switches</b> need {@code platform.tutoring.manage}: {@code tutoring.enabled}, {@code tutoring.home_enabled} and
 * {@code tutoring.group_classes_enabled}; a country administrator cannot open the marketplace. Since M46 also the hold limits
 * {@code tutoring.holds_per_hour} and {@code tutoring.max_live_holds}; since M47 the group caps {@code tutoring.group_max_learners} and
 * {@code tutoring.group_max_sessions}; since M50 the switch {@code tutoring.reviews_enabled}.</li>
 * </ul>
 * A change made outside a request (a job, a test fixture) has no signed-in user and is not asked. The ranges themselves are the
 * definitions' floors and ceilings.
 */
@Component
class TutoringSettingsGuard implements SettingChangeGuard {

	private static final Set<String> FINANCE_KEYS = Set.of("tutoring.payments_enabled", "tutor_listing.mode", "tutoring.cancel_free_hours", "tutoring.durations",
			"tutoring.settlement_wait_hours", "tutoring.earnings_hold_days", "tutoring.min_tutor_presence_pct", "tutoring.processing_cost_bps");

	private static final Set<String> MANAGE_KEYS = Set.of("tutoring.enabled", "tutoring.home_enabled", "tutoring.group_classes_enabled",
			"tutoring.holds_per_hour", "tutoring.max_live_holds", "tutoring.group_max_learners", "tutoring.group_max_sessions",
			"tutoring.reviews_enabled");

	private final ObjectProvider<AccessControl> access;

	TutoringSettingsGuard(ObjectProvider<AccessControl> access) {
		this.access = access;
	}

	static boolean isMoney(String key) {
		return key.startsWith("tutoring.commission_") || key.startsWith("tutoring.payout_") || key.startsWith("tutoring.refund_") || key.startsWith("classroom.cost.") || FINANCE_KEYS.contains(key);
	}

	static boolean isSwitch(String key) {
		return MANAGE_KEYS.contains(key);
	}

	@Override
	public void check(Change change) {
		String permission;
		String code;
		if (isMoney(change.key())) {
			permission = Permissions.PLATFORM_TUTORING_FINANCE;
			code = "tutoring.finance_required";
		}
		else if (isSwitch(change.key())) {
			permission = Permissions.PLATFORM_TUTORING_MANAGE;
			code = "tutoring.manage_required";
		}
		else {
			return;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user != null && !this.access.getObject().can(user, permission, AccessScope.platform())) {
			throw ApiException.forbidden(code);
		}
	}

}
