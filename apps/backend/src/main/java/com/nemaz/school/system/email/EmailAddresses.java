package com.nemaz.school.system.email;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Address helpers of the e-mail machinery: a plausible address, lower case, and the {@code Name <address>} form of {@code from}. */
final class EmailAddresses {

	private static final Pattern SHAPE = Pattern.compile("^[^\\s@<>\"]{1,64}@[^\\s@<>\"]{1,253}\\.[^\\s@<>\"]{2,}$");

	private static final Pattern NAMED = Pattern.compile("^\\s*\"?([^\"<]*?)\"?\\s*<([^>]+)>\\s*$");

	private EmailAddresses() {
	}

	/** The trimmed, lower-cased address (the comparison form), or empty when it is not a plausible one. */
	static Optional<String> normalize(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		String email = raw.trim().toLowerCase(Locale.ROOT);
		return (email.length() <= 254 && SHAPE.matcher(email).matches()) ? Optional.of(email) : Optional.empty();
	}

	/** {@code name} may be empty. */
	record Sender(String name, String address) {

		String domain() {
			return this.address.substring(this.address.indexOf('@') + 1);
		}

	}

	/** Reads {@code School <no-reply@example.org>} or {@code no-reply@example.org}; empty when the address is not plausible. */
	static Optional<Sender> parseSender(String from) {
		if (from == null) {
			return Optional.empty();
		}
		Matcher named = NAMED.matcher(from);
		if (named.matches()) {
			return normalize(named.group(2)).map((address) -> new Sender(named.group(1).trim(), address));
		}
		return normalize(from).map((address) -> new Sender("", address));
	}

}
