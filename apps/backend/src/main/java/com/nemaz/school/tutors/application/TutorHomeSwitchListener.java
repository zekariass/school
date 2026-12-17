package com.nemaz.school.tutors.application;

import com.nemaz.school.tenancy.ConfigurationChanged;
import com.nemaz.school.tenancy.ScopeType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Home tutorials were switched on or off ({@code tutoring.home_enabled}): the summary of every affected tutor (in-person flag and
 * starting rate, which ignore HOME services while the switch is off) is recomputed. Idempotent: recomputing a summary that is already
 * right changes nothing.
 */
@Component
class TutorHomeSwitchListener {

	private final TutorServices services;

	private final JdbcClient jdbc;

	TutorHomeSwitchListener(TutorServices services, JdbcClient jdbc) {
		this.services = services;
		this.jdbc = jdbc;
	}

	@ApplicationModuleListener
	void on(ConfigurationChanged event) {
		if (!ConfigurationChanged.SETTING.equals(event.kind()) || !TutoringSettings.HOME_ENABLED.equals(event.key())) {
			return;
		}
		if (event.scopeType() == ScopeType.COUNTRY) {
			this.services.recomputeCountry(event.countryCode());
		}
		else if (event.scopeType() == ScopeType.PLATFORM) {
			this.jdbc.sql("select distinct p.country_code from tutor_profiles p join tutor_services s on s.tutor_id = p.user_id")
				.query(String.class)
				.list()
				.forEach((country) -> this.services.recomputeCountry(country.trim()));
		}
	}

}
