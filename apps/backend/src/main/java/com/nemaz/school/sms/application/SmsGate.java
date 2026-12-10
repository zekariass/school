package com.nemaz.school.sms.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.RateLimiter.FailureMode;
import com.nemaz.school.system.SmsSender.Purpose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The fraud and cost controls in front of every send, in this order: the deny list, the per-phone caps, the per-prefix and the
 * per-country rates and the hourly and daily budget of the country. All of them FAIL CLOSED: when the limiter's backend (Redis)
 * cannot be reached, or answers something unusable, nothing is sent. A refusal is not an error for the person (the sign-in answer
 * is the same whether or not a send was throttled): it is a decision recorded in the ledger. A used-up budget raises an alert.
 * Counters are keyed by hashed phone numbers (the limiter hashes keys), country codes and prefixes; nothing here logs a number.
 */
@Component
public class SmsGate {

	private static final Logger log = LoggerFactory.getLogger(SmsGate.class);

	static final String CODE = "sms.throttled";

	/** What the gate decided. {@code code} is a ledger error code. */
	public record Decision(boolean allowed, String status, String code) {

		static Decision allow() {
			return new Decision(true, null, null);
		}

		static Decision skipped(String code) {
			return new Decision(false, "SKIPPED", code);
		}

		static Decision throttled(String code) {
			return new Decision(false, "THROTTLED", code);
		}

	}

	private final RateLimiter limiter;

	private final SmsSettings settings;

	private final DeliveryLedger ledger;

	private final SmsAlerts alerts;

	private final Clock clock;

	SmsGate(RateLimiter limiter, SmsSettings settings, DeliveryLedger ledger, SmsAlerts alerts, Clock clock) {
		this.limiter = limiter;
		this.settings = settings;
		this.ledger = ledger;
		this.alerts = alerts;
		this.clock = clock;
	}

	/** True when the number starts with a prefix of the deny list (the setting plus the baseline). */
	public boolean denied(String phoneE164) {
		for (String denied : this.settings.denyPrefixes()) {
			if (phoneE164.startsWith(denied)) {
				return true;
			}
		}
		return false;
	}

	public Decision check(String countryCode, String phoneE164, String prefix, Purpose purpose) {
		if (denied(phoneE164)) {
			return Decision.skipped("prefix_denied");
		}
		Instant now = this.clock.instant();
		long hour = now.truncatedTo(ChronoUnit.HOURS).getEpochSecond();
		long day = now.truncatedTo(ChronoUnit.DAYS).getEpochSecond();
		Decision d = consume("sms-phone-hour", phoneE164, this.settings.limit(SmsLimitKeys.ANY_PER_PHONE_PER_HOUR, null),
				Duration.ofHours(1), "phone_limit");
		if (d != null) {
			return d;
		}
		if (purpose == Purpose.SIGN_IN_CODE) {
			d = consume("sms-phone-codes-hour", phoneE164, this.settings.limit(SmsLimitKeys.CODES_PER_PHONE_PER_HOUR, null),
					Duration.ofHours(1), "phone_code_limit");
			if (d != null) {
				return d;
			}
		}
		d = consume("sms-prefix-hour", prefix, this.settings.limit(SmsLimitKeys.PER_PREFIX_PER_HOUR, countryCode),
				Duration.ofHours(1), "prefix_limit");
		if (d != null) {
			return d;
		}
		d = consume("sms-country-minute", countryCode, this.settings.limit(SmsLimitKeys.PER_COUNTRY_PER_MINUTE, countryCode),
				Duration.ofMinutes(1), "country_rate_limit");
		if (d != null) {
			return d;
		}
		int hourly = this.settings.limit(SmsLimitKeys.BUDGET_HOURLY, countryCode);
		int daily = Math.max(hourly, this.settings.limit(SmsLimitKeys.BUDGET_DAILY, countryCode));
		Instant hourStart = Instant.ofEpochSecond(hour);
		Instant dayStart = Instant.ofEpochSecond(day);
		// the database is the second line: a flushed or restarted Redis must not hand out a fresh budget
		boolean dailyOut = exhausted(countryCode, dayStart, daily);
		if (dailyOut || exhausted(countryCode, hourStart, hourly)) {
			this.alerts.raise(dailyOut ? SmsAlerts.Kind.BUDGET_DAILY : SmsAlerts.Kind.BUDGET_HOURLY, countryCode, null,
					dailyOut ? dayStart : hourStart);
			return Decision.throttled(dailyOut ? "budget_daily" : "budget_hourly");
		}
		d = consume("sms-budget-hour", countryCode + ":" + hour, hourly, Duration.ofHours(1), "budget_hourly");
		if (d != null) {
			if ("budget_hourly".equals(d.code())) {
				this.alerts.raise(SmsAlerts.Kind.BUDGET_HOURLY, countryCode, null, hourStart);
			}
			return d;
		}
		d = consume("sms-budget-day", countryCode + ":" + day, daily, Duration.ofDays(1), "budget_daily");
		if (d != null && "budget_daily".equals(d.code())) {
			this.alerts.raise(SmsAlerts.Kind.BUDGET_DAILY, countryCode, null, dayStart);
		}
		return (d != null) ? d : Decision.allow();
	}

	private boolean exhausted(String countryCode, Instant since, int limit) {
		try {
			return this.ledger.acceptedSince(countryCode, since) >= limit;
		}
		catch (RuntimeException ex) {
			// cannot count: stop (fail closed)
			return true;
		}
	}

	/** Counts one hit; null when it is within the limit, else the decision that stops the send. */
	private Decision consume(String bucket, String key, int limit, Duration window, String code) {
		try {
			this.limiter.consume(bucket, key, limit, window, CODE, FailureMode.CLOSED);
			return null;
		}
		catch (ApiException ex) {
			if (ex.status() == HttpStatus.TOO_MANY_REQUESTS) {
				return Decision.throttled(code);
			}
			return unavailable();
		}
		catch (RuntimeException ex) {
			return unavailable();
		}
	}

	private Decision unavailable() {
		log.warn("SMS limits could not be checked (limiter unavailable): nothing is sent");
		Instant hour = this.clock.instant().truncatedTo(ChronoUnit.HOURS);
		this.alerts.raise(SmsAlerts.Kind.LIMITER_UNAVAILABLE, null, null, hour);
		return Decision.throttled("limiter_unavailable");
	}

}
