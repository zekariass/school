package com.nemaz.school.sms.domain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The short stable error codes of the ledger and of the adapters, from a CLOSED vocabulary. A code that comes from a provider is
 * mapped through it: a token the platform knows keeps its meaning, anything else becomes {@code provider_error}, so no text of a
 * provider (which could echo a credential, a number or a code) reaches the ledger, a log or an answer. The same goes for the
 * provider's message id and cost ({@link #safeRef}, {@link #safeCost}).
 */
public final class ErrorCodes {

	public static final String PROVIDER_ERROR = "provider_error";

	/** Failures that belong to the provider's account, not to the message: the next provider may be tried. */
	public static final Set<String> PROVIDER_FAULTS = Set.of("auth_failed", "insufficient_balance", "invalid_sender_id",
			"provider_misconfigured", "secret_missing");

	/** Every code the platform itself or its adapters produce, and the usual tokens of a provider's own error. */
	private static final Set<String> KNOWN = Set.of(PROVIDER_ERROR, "auth_failed", "insufficient_balance", "invalid_sender_id",
			"provider_misconfigured", "secret_missing", "timeout", "network_error", "connect_failed", "busy", "adapter_error",
			"unparseable_response", "provider_unavailable", "risk_hold", "invalid_number", "unsupported_number", "blacklisted",
			"rejected_by_gateway", "blocked", "rejected", "expired", "failed", "undelivered", "delivery_failed", "invalid_phone",
			"invalid_sender", "insufficient_funds", "number_unreachable", "absent_subscriber", "rate_limited", "unauthorized",
			"forbidden", "bad_request", "not_found", "server_error", "unknown", "spam", "filtered", "opted_out", "queue_full",
			"throttled", "sender_not_allowed", "content_rejected", "route_unavailable");

	private static final Pattern HTTP_STATUS = Pattern.compile("^http_[1-5][0-9]{2}$");

	private static final Pattern REF = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");

	private static final Pattern COST = Pattern.compile("^([A-Za-z]{1,5} ?)?[0-9]{1,8}(\\.[0-9]{1,6})?$");

	private ErrorCodes() {
	}

	/** A provider's own error token as a ledger code ({@code provider_error} unless it is in the closed vocabulary). */
	public static String fromProvider(String raw) {
		if (raw == null) {
			return PROVIDER_ERROR;
		}
		String token = raw.trim().toLowerCase(Locale.ROOT);
		return (KNOWN.contains(token) || HTTP_STATUS.matcher(token).matches()) ? token : PROVIDER_ERROR;
	}

	/** True when the code is a failure of the provider's own account or configuration. */
	public static boolean providerFault(String code) {
		return code != null && PROVIDER_FAULTS.contains(code);
	}

	/** The provider's message id when it is a short plain token, else null (it is stored and shown, so it must not carry text). */
	public static String safeRef(String ref) {
		return (ref != null && REF.matcher(ref).matches()) ? ref : null;
	}

	/** The cost the provider reported (a currency and an amount) when it has that shape, else null; at most 32 characters. */
	public static String safeCost(String cost) {
		return (cost != null && cost.length() <= 32 && COST.matcher(cost.trim()).matches()) ? cost.trim() : null;
	}

}
