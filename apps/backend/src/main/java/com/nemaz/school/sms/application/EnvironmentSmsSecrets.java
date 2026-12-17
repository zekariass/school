package com.nemaz.school.sms.application;

import java.util.Optional;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Reads a secret reference from the process environment (through Spring's {@code Environment}). */
@Component
class EnvironmentSmsSecrets implements SmsSecrets {

	private final Environment env;

	EnvironmentSmsSecrets(Environment env) {
		this.env = env;
	}

	@Override
	public Optional<String> resolve(String name) {
		if (!SmsSecrets.validName(name)) {
			return Optional.empty();
		}
		String value = this.env.getProperty(name);
		return (value == null || value.isBlank()) ? Optional.empty() : Optional.of(value);
	}

}
