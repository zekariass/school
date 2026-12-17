package com.nemaz.school.system.messaging;

import java.util.Set;

import com.nemaz.school.system.SchoolProperties;
import com.nemaz.school.system.SmsSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Selects the SMS provider from {@code school.sms.provider}: {@code console} (the log; refused outside the local and test
 * profiles unless {@code school.sms.allow-console=true}, e.g. a staging environment without SMS) or {@code routed} (production:
 * {@code sms.application.RoutedSmsSender}, which sends through the providers configured in the database). No provider, or an
 * unknown one, means the application does not start: one-time codes could not be delivered.
 */
@Configuration(proxyBeanMethods = false)
class MessagingConfig {

	private static final Logger log = LoggerFactory.getLogger(MessagingConfig.class);

	private static final Set<String> CONSOLE_PROFILES = Set.of("local", "test");

	/** The name of the production provider (the {@code sms} module registers its sender under it). */
	static final String ROUTED = "routed";

	@Bean
	@ConditionalOnProperty(name = "school.sms.provider", havingValue = "console", matchIfMissing = false)
	SmsSender consoleSmsSender(SchoolProperties props, Environment environment) {
		boolean devProfile = environment.matchesProfiles(CONSOLE_PROFILES.toArray(String[]::new));
		if (!devProfile && !props.sms().allowConsole()) {
			throw new IllegalStateException("school.sms.provider=console is only allowed in the local and test "
					+ "profiles; set school.sms.allow-console=true to use it elsewhere (never in production)");
		}
		if (!devProfile) {
			log.warn("SMS messages are written to the log (school.sms.allow-console=true)");
		}
		return new ConsoleSmsSender();
	}

	/** Fails the start for a missing or unknown provider (the two real ones register their own bean). */
	@Bean
	SmsProviderCheck smsProviderCheck(SchoolProperties props) {
		String provider = props.sms().provider();
		if (!"console".equalsIgnoreCase(provider) && !ROUTED.equalsIgnoreCase(provider)) {
			throw new IllegalStateException(
					"No SMS provider configured: set school.sms.provider (supported: console, routed)");
		}
		return new SmsProviderCheck();
	}

	/** Marker of the check above. */
	static final class SmsProviderCheck {

	}

}
