package com.nemaz.school.sms.application;

import java.util.HashSet;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.tenancy.SettingChangeGuard;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The floors of SMS delivery. The schema of every {@code sms.*} definition carries the safe bound of its number, and this guard
 * repeats it (so a definition edited by mistake cannot loosen it) and adds the rules that cross settings: a country's daily budget
 * is never below its hourly budget, and the deny list always contains the baseline of premium, shared-cost and satellite ranges.
 * It refuses with a stable code, which rolls the change back.
 */
@Component
class SmsSettingsGuard implements SettingChangeGuard {

	private final ObjectProvider<SettingsService> settings;

	SmsSettingsGuard(ObjectProvider<SettingsService> settings) {
		this.settings = settings;
	}

	@Override
	public void check(Change change) {
		String key = change.key();
		if (!key.startsWith("sms.")) {
			return;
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
	}

}
