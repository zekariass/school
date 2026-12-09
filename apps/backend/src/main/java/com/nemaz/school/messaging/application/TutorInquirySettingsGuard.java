package com.nemaz.school.messaging.application;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.messaging.infrastructure.TutorInquirySettings;
import com.nemaz.school.tenancy.SettingChangeGuard;
import tools.jackson.databind.JsonNode;

import org.springframework.stereotype.Component;

/**
 * The safety floor of the tutor inquiry settings (Messaging_Rules R14.5): a platform administrator may make a limit stricter, never
 * weaker. Refused with 409 {@code tutor_inquiry.setting_unsafe} (en and am): more new inquiries a day than 5, more than one live
 * inquiry per tutor and person, more new people a week per tutor than 30, a first message longer than 1,000 characters, links in a
 * first message, a student sender, an automatic close later than 30 days, or a less sensitive flag. The value schema of each
 * definition keeps the range; this guard keeps the floor.
 */
@Component
class TutorInquirySettingsGuard implements SettingChangeGuard {

	@Override
	public void check(Change change) {
		String key = change.key();
		JsonNode after = change.effectiveAfter();
		if (TutorInquirySettings.FALSE_FLOORS.contains(key)) {
			if (after != null && after.isBoolean() && after.asBoolean()) {
				throw ApiException.conflict("tutor_inquiry.setting_unsafe");
			}
			return;
		}
		Integer floor = TutorInquirySettings.FLOORS.get(key);
		if (floor == null) {
			return;
		}
		if (after == null || after.isNull() || !after.isIntegralNumber() || after.asInt() > floor || after.asInt() < 1) {
			throw ApiException.conflict("tutor_inquiry.setting_unsafe");
		}
	}

}
