package com.nemaz.school.sms.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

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
 *
 * <p>
 * <b>Shares.</b> A country's rate and budgets are shared between three classes of text, each counted on its own as well as in the
 * country total: the sign-in codes of existing accounts ({@link Share#SIGN_IN}, up to the whole), invitation codes and invitation
 * texts ({@link Share#INVITE}, up to {@code sms.share.invite_percent}) and announcement texts ({@link Share#NOTICE}, up to
 * {@code sms.share.notice_percent}). The two shares together stay at 80 percent or less, so an anonymous request flood or a large
 * announcement can never use the part kept for people who already have an account. Every provider call of a message (a retry, a
 * fallback) is charged against the budget, not only the message.
 *
 * <p>
 * Counters are keyed by hashed phone numbers (the limiter hashes keys), country codes and prefixes; nothing here logs a number.
 */
@Component
public class SmsGate {

	private static final Logger log = LoggerFactory.getLogger(SmsGate.class);

	static final String CODE = "sms.throttled";

	/** The classes a country's limits are shared between. */
	public enum Share {

		SIGN_IN, INVITE, NOTICE;

		public static Share of(Purpose purpose) {
			return switch (purpose) {
				case SIGN_IN_CODE, TEST -> SIGN_IN;
				case INVITE_CODE, INVITATION -> INVITE;
				case NOTICE -> NOTICE;
			};
		}

		/** The purposes (as stored in the ledger) that belong to the class. */
		List<String> purposes() {
			return switch (this) {
				case SIGN_IN -> List.of("SIGN_IN_CODE", "TEST");
				case INVITE -> List.of("INVITE_CODE", "INVITATION");
				case NOTICE -> List.of("NOTICE");
			};
		}

	}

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
		Share share = Share.of(purpose);
		int phoneAny = this.settings.limit(SmsLimitKeys.ANY_PER_PHONE_PER_HOUR, null);
		int phoneCodes = this.settings.limit(SmsLimitKeys.CODES_PER_PHONE_PER_HOUR, null);
		int perPrefix = this.settings.limit(SmsLimitKeys.PER_PREFIX_PER_HOUR, countryCode);
		boolean codes = purpose == Purpose.SIGN_IN_CODE || purpose == Purpose.INVITE_CODE;
		// 1. Look at the limits of this recipient WITHOUT counting: a text that the country's rate or budget holds back must not use up
		// a person's own allowance (an announcement that waits would otherwise exhaust the sign-in codes of its first recipient).
		Decision d = peek("sms-phone-hour", phoneE164, phoneAny, Duration.ofHours(1), "phone_limit");
		if (d == null && codes) {
			d = peek("sms-phone-codes-hour", phoneE164, phoneCodes, Duration.ofHours(1), "phone_code_limit");
		}
		if (d == null && share != Share.NOTICE) {
			// an announcement goes to the guardians of one school, which share number ranges: its limits are its share and the
			// school caps of the announcement channel
			d = peek("sms-prefix-hour", prefix, perPrefix, Duration.ofHours(1), "prefix_limit");
		}
		if (d != null) {
			return d;
		}
		// 2. The country's rate and budgets (these count)
		int rate = this.settings.limit(SmsLimitKeys.PER_COUNTRY_PER_MINUTE, countryCode);
		int minuteWindow = (int) (this.clock.instant().getEpochSecond() / 60);
		d = consume("sms-country-minute-class", countryCode + ":" + share + ":" + minuteWindow, shared(rate, share),
				Duration.ofMinutes(1), "country_rate_limit");
		if (d != null) {
			return d;
		}
		d = consume("sms-country-minute", countryCode + ":" + minuteWindow, rate, Duration.ofMinutes(1), "country_rate_limit");
		if (d != null) {
			return d;
		}
		d = budget(countryCode, share);
		if (d != null) {
			return d;
		}
		// 3. Now the text is going out: count it against the recipient
		d = consume("sms-phone-hour", phoneE164, phoneAny, Duration.ofHours(1), "phone_limit");
		if (d == null && codes) {
			d = consume("sms-phone-codes-hour", phoneE164, phoneCodes, Duration.ofHours(1), "phone_code_limit");
		}
		if (d == null && share != Share.NOTICE) {
			d = consume("sms-prefix-hour", prefix, perPrefix, Duration.ofHours(1), "prefix_limit");
		}
		return (d != null) ? d : Decision.allow();
	}

	/**
	 * Charges one more provider call of a message that is already on its way (a retry or the next provider) against the budgets;
	 * null when it may go, else the decision that stops it.
	 */
	public Decision chargeCall(String countryCode, Purpose purpose) {
		return budget(countryCode, Share.of(purpose));
	}

	/** {@code percent} of {@code total} for the class, at least 1; the sign-in class may use all of it. */
	private int shared(int total, Share share) {
		return switch (share) {
			case SIGN_IN -> total;
			case INVITE -> Math.max(1, total * this.settings.limit(SmsLimitKeys.SHARE_INVITE_PERCENT, null) / 100);
			case NOTICE -> Math.max(1, total * this.settings.limit(SmsLimitKeys.SHARE_NOTICE_PERCENT, null) / 100);
		};
	}

	private Decision budget(String countryCode, Share share) {
		Instant now = this.clock.instant();
		long hour = now.truncatedTo(ChronoUnit.HOURS).getEpochSecond();
		long day = now.truncatedTo(ChronoUnit.DAYS).getEpochSecond();
		int hourly = this.settings.limit(SmsLimitKeys.BUDGET_HOURLY, countryCode);
		int daily = Math.max(hourly, this.settings.limit(SmsLimitKeys.BUDGET_DAILY, countryCode));
		Instant hourStart = Instant.ofEpochSecond(hour);
		Instant dayStart = Instant.ofEpochSecond(day);
		// the database is the second line: a flushed or restarted Redis must not hand out a fresh budget. It counts provider calls.
		for (boolean wholeDay : new boolean[] { true, false }) {
			Instant since = wholeDay ? dayStart : hourStart;
			int total = wholeDay ? daily : hourly;
			if (exhausted(countryCode, since, total, null) || exhausted(countryCode, since, shared(total, share), share)) {
				this.alerts.raise(wholeDay ? SmsAlerts.Kind.BUDGET_DAILY : SmsAlerts.Kind.BUDGET_HOURLY, countryCode, null, since);
				return Decision.throttled(wholeDay ? "budget_daily" : "budget_hourly");
			}
		}
		Decision d = consume("sms-budget-hour-class", countryCode + ":" + share + ":" + hour, shared(hourly, share), Duration.ofHours(1),
				"budget_hourly");
		if (d == null) {
			d = consume("sms-budget-hour", countryCode + ":" + hour, hourly, Duration.ofHours(1), "budget_hourly");
		}
		if (d != null) {
			if ("budget_hourly".equals(d.code())) {
				this.alerts.raise(SmsAlerts.Kind.BUDGET_HOURLY, countryCode, null, hourStart);
			}
			return d;
		}
		d = consume("sms-budget-day-class", countryCode + ":" + share + ":" + day, shared(daily, share), Duration.ofDays(1), "budget_daily");
		if (d == null) {
			d = consume("sms-budget-day", countryCode + ":" + day, daily, Duration.ofDays(1), "budget_daily");
		}
		if (d != null && "budget_daily".equals(d.code())) {
			this.alerts.raise(SmsAlerts.Kind.BUDGET_DAILY, countryCode, null, dayStart);
		}
		return d;
	}

	private boolean exhausted(String countryCode, Instant since, int limit, Share share) {
		try {
			return this.ledger.callsSince(countryCode, since, (share == null) ? null : share.purposes()) >= limit;
		}
		catch (RuntimeException ex) {
			// cannot count: stop (fail closed)
			return true;
		}
	}

	/** Looks at a counter without counting: null while another hit would still be within the limit, else the decision that stops the send. */
	private Decision peek(String bucket, String key, int limit, Duration window, String code) {
		try {
			this.limiter.check(bucket, key, limit, window, CODE, FailureMode.CLOSED);
			return null;
		}
		catch (ApiException ex) {
			return (ex.status() == HttpStatus.TOO_MANY_REQUESTS) ? Decision.throttled(code) : unavailable();
		}
		catch (RuntimeException ex) {
			return unavailable();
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
