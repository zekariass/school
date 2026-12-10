package com.nemaz.school.sms.application;

import java.util.HashSet;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tenancy.SettingChangeGuard;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The floors of SMS delivery. The schema of every {@code sms.*} definition carries the safe bound of its number, and this guard
 * repeats it (so a definition edited by mistake cannot loosen it) and adds the rules that cross settings: a country's daily budget
 * is never below its hourly budget, the invitation and announcement shares stay at 80 percent together (the rest is kept for the
 * sign-in codes of existing accounts), and the deny list always contains the baseline of premium, shared-cost and satellite ranges.
 *
 * <p>
 * <b>Who.</b> Any change to an {@code sms.*} setting, through whatever endpoint (the SMS screen, or the general settings API that a
 * country administrator also reaches), needs {@code platform.sms.manage} at PLATFORM scope: the cost and fraud controls of the whole
 * platform are not a country's to loosen. A change made outside a request (a job, a test fixture) has no signed-in user and is not
 * asked. It refuses with a stable code, which rolls the change back.
 */
@Component
class SmsSettingsGuard implements SettingChangeGuard {

	private final ObjectProvider<SettingsService> settings;

	private final ObjectProvider<AccessControl> access;

	SmsSettingsGuard(ObjectProvider<SettingsService> settings, ObjectProvider<AccessControl> access) {
		this.settings = settings;
		this.access = access;
	}

	@Override
	public void check(Change change) {
		String key = change.key();
		if (!key.startsWith("sms.")) {
			return;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user != null && !this.access.getObject().can(user, Permissions.PLATFORM_SMS_MANAGE, AccessScope.platform())) {
			throw ApiException.forbidden("sms.manage_required");
		}
		JsonNode after = change.effectiveAfter();
		if (SmsLimitKeys.DENY_PREFIXES.equals(key)) {
			Set<String> listed = new HashSet<>();
			if (after != null && after.isArray()) {
				after.forEach((n) -> listed.add(n.asString()));
			}
			if (!listed.containsAll(SmsLimitKeys.BASELINE_DENY_PREFIXES)) {
				throw ApiException.badRequest("sms.deny_prefixes_baseline");
			}
			return;
		}
		SmsLimitKeys limit = SmsLimitKeys.ofKey(key);
		if (limit == null) {
			return;
		}
		if (after == null || !after.isInt() || after.asInt() < limit.min() || after.asInt() > limit.max()) {
			throw ApiException.badRequest("sms.limit_unsafe");
		}
		if (limit == SmsLimitKeys.BUDGET_HOURLY || limit == SmsLimitKeys.BUDGET_DAILY) {
			SmsLimitKeys other = (limit == SmsLimitKeys.BUDGET_HOURLY) ? SmsLimitKeys.BUDGET_DAILY : SmsLimitKeys.BUDGET_HOURLY;
			SettingScope scope = change.scope();
			int otherValue = this.settings.getObject().getInt(other.key(), scope).orElse(other.defaultValue());
			int hourly = (limit == SmsLimitKeys.BUDGET_HOURLY) ? after.asInt() : otherValue;
			int daily = (limit == SmsLimitKeys.BUDGET_DAILY) ? after.asInt() : otherValue;
			if (daily < hourly) {
				throw ApiException.badRequest("sms.budget_inconsistent");
			}
		}
		if (limit == SmsLimitKeys.SHARE_INVITE_PERCENT || limit == SmsLimitKeys.SHARE_NOTICE_PERCENT) {
			SmsLimitKeys other = (limit == SmsLimitKeys.SHARE_INVITE_PERCENT) ? SmsLimitKeys.SHARE_NOTICE_PERCENT
					: SmsLimitKeys.SHARE_INVITE_PERCENT;
			int otherValue = this.settings.getObject().getInt(other.key(), change.scope()).orElse(other.defaultValue());
			if (after.asInt() + otherValue > SmsLimitKeys.MAX_SHARED_PERCENT) {
				throw ApiException.badRequest("sms.share_inconsistent");
			}
		}
	}

}
