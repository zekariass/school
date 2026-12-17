package com.nemaz.school.sms.application;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Where a provider credential comes from: the NAME of an environment variable, kept in the provider's configuration. Only names
 * with the {@code SCHOOL_SMS_SECRET_} prefix are readable, so a platform administrator cannot make a provider send some other
 * secret of the deployment (the database password, a signing key) to a host of their choice by naming it. The value never reaches
 * the database, a log, an audit row, an event, an error or an API answer.
 */
public interface SmsSecrets {

	/** The only shape of a secret reference. */
	Pattern NAME = Pattern.compile("^SCHOOL_SMS_SECRET_[A-Z0-9_]{1,40}$");

	/** The value, empty when it is not set or blank. */
	Optional<String> resolve(String name);

	/** True when {@code name} has the shape of a secret reference. */
	static boolean validName(String name) {
		return name != null && NAME.matcher(name).matches();
	}

}
