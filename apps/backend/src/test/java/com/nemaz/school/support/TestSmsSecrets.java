package com.nemaz.school.support;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.nemaz.school.sms.application.SmsSecrets;

/** The credentials of SMS providers in integration tests: a map a test fills (names must have the real shape), never the environment. */
public class TestSmsSecrets implements SmsSecrets {

	private final Map<String, String> values = new ConcurrentHashMap<>();

	@Override
	public Optional<String> resolve(String name) {
		return SmsSecrets.validName(name) ? Optional.ofNullable(this.values.get(name)) : Optional.empty();
	}

	public void put(String name, String value) {
		this.values.put(name, value);
	}

	public void clear() {
		this.values.clear();
	}

}
