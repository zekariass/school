package com.nemaz.school.sms.domain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The short stable error codes of the ledger and of the adapters. A code that comes from a provider is cleaned first: only a
 * short token of letters, digits and {@code _.-} survives, and anything that could carry a number or a code (six digits in a row)
 * becomes {@code provider_error}, so no free text of a provider reaches the ledger, a log or an answer.
 */
public final class ErrorCodes {

	public static final String PROVIDER_ERROR = "provider_error";

	/** Failures that belong to the provider's account, not to the message: the next provider may be tried. */
	public static final Set<String> PROVIDER_FAULTS = Set.of("auth_failed", "insufficient_balance", "invalid_sender_id",
			"provider_misconfigured", "secret_missing");

	private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_.-]{1,40}$");

	private static final Pattern LONG_DIGITS = Pattern.compile("\\d{6,}");

	private ErrorCodes() {
	}

	/** A provider's own error token as a ledger code ({@code provider_error} when it is not a plain short token). */
	public static String fromProvider(String raw) {
		if (raw == null) {
			return PROVIDER_ERROR;
		}
		String trimmed = raw.trim();
		if (!TOKEN.matcher(trimmed).matches() || LONG_DIGITS.matcher(trimmed).find()) {
			return PROVIDER_ERROR;
		}
		return trimmed.toLowerCase(Locale.ROOT);
	}

	/** True when the code is a failure of the provider's own account or configuration. */
	public static boolean providerFault(String code) {
		return code != null && PROVIDER_FAULTS.contains(code);
	}

}
