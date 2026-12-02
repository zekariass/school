package com.nemaz.school.support;

import java.util.UUID;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Switches student numbers and ID cards on for a school the way an operator does (M35 ships off): a plan that entitles the feature
 * (SCHOOL_BASIC, when the school has no subscription yet) and the feature flag for the school.
 */
public final class IdCardsSwitch {

	private IdCardsSwitch() {
	}

	public static void on(JdbcTemplate jdbc, PlatformConfigurationService configuration, Personas personas, UUID schoolId) {
		boolean subscribed = Boolean.TRUE.equals(jdbc.queryForObject(
				"select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class, schoolId));
		if (!subscribed) {
			jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", schoolId);
		}
		configuration.setFeatureOverride("idcards", SettingScope.school(schoolId), true, null, personas.platformAdmin().userId());
	}

	public static void off(PlatformConfigurationService configuration, Personas personas, UUID schoolId) {
		configuration.setFeatureOverride("idcards", SettingScope.school(schoolId), false, null, personas.platformAdmin().userId());
	}

}
