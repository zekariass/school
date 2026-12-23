package com.nemaz.school.support;

import java.util.UUID;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;

/**
 * Switches printable badge certificates on for a school the way an operator does (D75 ships off): every plan entitles the feature, so
 * only the feature flag for the school is needed.
 */
public final class CertificatesSwitch {

	private CertificatesSwitch() {
	}

	public static void on(PlatformConfigurationService configuration, Personas personas, UUID schoolId) {
		configuration.setFeatureOverride("certificates", SettingScope.school(schoolId), true, null, personas.platformAdmin().userId());
	}

	public static void off(PlatformConfigurationService configuration, Personas personas, UUID schoolId) {
		configuration.setFeatureOverride("certificates", SettingScope.school(schoolId), false, null, personas.platformAdmin().userId());
	}

}
