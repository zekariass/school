package com.nemaz.school.platformadmin.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Support view settings ({@code school.support.*}). {@code sessionMinutes}: how long a support window stays open (default 30;
 * 1 to 60, the database refuses longer); {@code opensPerHour} and {@code readsPerHour}: per agent (fail closed when Redis is
 * down). Out-of-range values stop the application at startup.
 */
@ConfigurationProperties("school.support")
public record SupportProperties(@DefaultValue("30") int sessionMinutes, @DefaultValue("20") int opensPerHour,
		@DefaultValue("120") int readsPerHour) {

	public static final int MAX_SESSION_MINUTES = 60;

	public SupportProperties {
		if (sessionMinutes < 1 || sessionMinutes > MAX_SESSION_MINUTES) {
			throw new IllegalArgumentException("school.support.session-minutes must be between 1 and " + MAX_SESSION_MINUTES);
		}
		if (opensPerHour < 1 || opensPerHour > 200) {
			throw new IllegalArgumentException("school.support.opens-per-hour must be between 1 and 200");
		}
		if (readsPerHour < 1 || readsPerHour > 1000) {
			throw new IllegalArgumentException("school.support.reads-per-hour must be between 1 and 1000");
		}
	}

}
