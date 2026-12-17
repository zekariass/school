package com.nemaz.school.tutoring.application;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.tenancy.SettingChangeGuard;

import org.springframework.stereotype.Component;

/**
 * Home tutorials cannot be switched on while the address cannot be sealed (M48): {@code tutoring.home_enabled} turning on is refused (409
 * {@code tutoring.home_key_required}) when {@link HomeAddressCipher} has no active key, because an address could then be neither given nor read.
 * Who may change the switch is {@code TutoringSettingsGuard} (the tutors module); this guard only adds the rule of this module.
 */
@Component
class HomeSettingsGuard implements SettingChangeGuard {

	private final HomeAddressCipher cipher;

	HomeSettingsGuard(HomeAddressCipher cipher) {
		this.cipher = cipher;
	}

	@Override
	public void check(Change change) {
		if (!HomeRequestService.HOME_ENABLED.equals(change.key())) {
			return;
		}
		boolean on = change.effectiveAfter() != null && change.effectiveAfter().isBoolean() && change.effectiveAfter().asBoolean();
		if (on && !this.cipher.available()) {
			throw ApiException.conflict("tutoring.home_key_required");
		}
	}

}
