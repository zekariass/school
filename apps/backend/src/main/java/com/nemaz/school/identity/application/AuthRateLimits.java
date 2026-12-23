package com.nemaz.school.identity.application;

import java.time.Duration;

import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.RateLimiter.FailureMode;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The sign-in rate limits (fixed windows in Redis); exceeding one is 429
 * {@code auth.rate_limited} with {@code Retry-After}. Limits per destination or identifier
 * apply whether or not an account exists, so they do not reveal accounts either. Per-address limits
 * count an IPv6 client by its /64 network ({@link ClientRequests#addressBucket}). Every limit here
 * fails closed: when Redis cannot be reached the attempt is refused with 503
 * {@code rate_limit.unavailable} before anything is looked up, sent or counted.
 */
@Component
public class AuthRateLimits {

	static final String CODE = "auth.rate_limited";

	/** The settings of the sms module that bear on a sign-in request (the module's SmsLimitKeys carries the same keys and bounds). */
	static final String SMS_PER_ADDRESS_KEY = "sms.signin.per_address_per_hour";

	static final String SMS_COOLDOWN_KEY = "sms.signin.resend_cooldown_seconds";

	static final String SMS_INVITE_PER_KEY = "sms.invite.per_key_per_day";

	private final RateLimiter limiter;

	private final SettingsService settings;

	AuthRateLimits(RateLimiter limiter, SettingsService settings) {
		this.limiter = limiter;
		this.settings = settings;
	}

	/** Which flow asks: each has its own resend cooldown, so one flow cannot silence the other. */
	enum SmsFlow {

		SIGN_IN, INVITATION

	}

	/**
	 * The limits that only an SMS code request has, before any account is looked up (so they cannot tell whether a number has
	 * one): a cap of requests per client address and hour, counted for the address ({@code /64} for IPv6) and, for IPv6, again for
	 * the wider {@code /48} that holds 65 536 such networks (4 times the cap), 429 over it, like the other address limits; and a
	 * cooldown per phone number and flow. Returns false while the number is in its cooldown: the caller answers exactly as usual and
	 * sends nothing (the earlier code stays valid), so the answer does not depend on it. Fails closed (503) when Redis is unavailable.
	 */
	boolean smsRequest(String destination, String address, SmsFlow flow) {
		String ip = ClientRequests.addressBucket(address);
		int perAddress = bounded(SMS_PER_ADDRESS_KEY, 12, 1, 30);
		if (ip != null) {
			this.limiter.consume("sms-request-ip", ip, perAddress, Duration.ofHours(1), CODE, FailureMode.CLOSED);
		}
		String wide = ClientRequests.addressBucket48(address);
		if (wide != null) {
			this.limiter.consume("sms-request-ip48", wide, perAddress * 4, Duration.ofHours(1), CODE, FailureMode.CLOSED);
		}
		int cooldown = bounded(SMS_COOLDOWN_KEY, 30, 20, 600);
		try {
			this.limiter.consume("sms-resend-cooldown", flow.name() + "|" + destination, 1, Duration.ofSeconds(cooldown), CODE,
					FailureMode.CLOSED);
			return true;
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			if (ex.status() == org.springframework.http.HttpStatus.TOO_MANY_REQUESTS) {
				return false;
			}
			throw ex;
		}
	}

	/**
	 * One invitation may cause only so many code requests by SMS per day ({@code sms.invite.per_key_per_day}), whatever the
	 * destinations: the number may belong to no account, so this is what stops one stolen or shared invitation from being used to
	 * text strangers. 429 over it, counted only for requests that were not answered by the cooldown. Fails closed.
	 */
	void inviteKeySms(java.util.UUID invitationId) {
		this.limiter.consume("invite-key-sms-day", invitationId.toString(), bounded(SMS_INVITE_PER_KEY, 5, 1, 20), Duration.ofDays(1), CODE,
				FailureMode.CLOSED);
	}

	private int bounded(String key, int fallback, int min, int max) {
		int value = this.settings.getInt(key, SettingScope.platform()).orElse(fallback);
		return Math.min(max, Math.max(min, value));
	}

	/** 5 per destination per hour; 30 per client address per hour. */
	void otpRequest(String destination, String address) {
		String ip = ClientRequests.addressBucket(address);
		this.limiter.consume("otp-request-destination", destination, 5, Duration.ofHours(1), CODE, FailureMode.CLOSED);
		if (ip != null) {
			this.limiter.consume("otp-request-ip", ip, 30, Duration.ofHours(1), CODE, FailureMode.CLOSED);
		}
	}

	/** 10 per destination per 15 minutes. */
	void otpVerify(String destination) {
		this.limiter.consume("otp-verify-destination", destination, 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/**
	 * Invitation codes go to destinations that may have no account (the only place that happens): 3 per destination
	 * and 20 per client address per hour.
	 */
	void inviteOtpRequest(String destination, String address) {
		String ip = ClientRequests.addressBucket(address);
		this.limiter.consume("invite-otp-destination", destination, 3, Duration.ofHours(1), CODE, FailureMode.CLOSED);
		if (ip != null) {
			this.limiter.consume("invite-otp-ip", ip, 20, Duration.ofHours(1), CODE, FailureMode.CLOSED);
		}
	}

	/** 10 invitation-code checks per destination per 15 minutes. */
	void inviteOtpVerify(String destination) {
		this.limiter.consume("invite-otp-verify-destination", destination, 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** 30 per administrator per 15 minutes: user lookups must not become an enumeration tool. */
	void userLookup(java.util.UUID actorId) {
		this.limiter.consume("user-lookup-actor", actorId.toString(), 30, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** 300 per administrator per 15 minutes: a user by id is read to name the people of a listing, so more than a lookup. */
	void userGet(java.util.UUID actorId) {
		this.limiter.consume("user-get-actor", actorId.toString(), 300, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** Refuses (429) once the administrator has used up the attach-refusal limit, before any account is looked up. */
	void attachRefusedCheck(java.util.UUID actorId) {
		this.limiter.check("attach-refused-actor", actorId.toString(), 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** 10 refusals to attach an account that is not active per administrator per 15 minutes. */
	void attachRefused(java.util.UUID actorId) {
		this.limiter.consume("attach-refused-actor", actorId.toString(), 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** Refuses (429) once the administrator has used up the refused-username limit, before any username is looked up. */
	void usernameConflictCheck(java.util.UUID actorId) {
		this.limiter.check("username-conflict-actor", actorId.toString(), 20, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** 20 refused usernames per administrator per 15 minutes (usernames are unique across schools): only refusals count. */
	void usernameConflict(java.util.UUID actorId) {
		this.limiter.consume("username-conflict-actor", actorId.toString(), 20, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/**
	 * Student login codes. Failures are what count (a classroom signs in from one address): refused once 20
	 * failures from one client address or 10 for one code prefix fell in 15 minutes, and 300 attempts of any
	 * kind per address. The prefix key makes guessing the rest of a code that is almost known as slow as
	 * guessing a whole one.
	 */
	void loginCodeAttempt(String address, String prefix) {
		String ip = ClientRequests.addressBucket(address);
		if (ip != null) {
			this.limiter.consume("login-code-ip-total", ip, 300, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
			this.limiter.check("login-code-ip-failed", ip, 20, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
		}
		this.limiter.check("login-code-prefix-failed", prefix, 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
	}

	/** Counts one failed login-code attempt against the address and the code prefix. */
	void loginCodeFailed(String address, String prefix) {
		String ip = ClientRequests.addressBucket(address);
		if (ip != null) {
			countFailure("login-code-ip-failed", ip, 20);
		}
		countFailure("login-code-prefix-failed", prefix, 10);
	}

	private void countFailure(String bucket, String key, int limit) {
		try {
			this.limiter.consume(bucket, key, limit, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// Over the limit: the next attempt is refused by loginCodeAttempt; this one stays a plain 400.
		}
	}

	/** 10 password changes (right or wrong current password) per account per 15 minutes. */
	void passwordChange(java.util.UUID userId) {
		this.limiter.consume("password-change-user", userId.toString(), 10, Duration.ofMinutes(15), CODE,
				FailureMode.CLOSED);
	}

	// u51 second factor -------------------------------------------------------------------------------------------------------------

	/**
	 * Every check of a second-factor code of one account (the sign-in challenge, step-up, enrolment, switching off, new recovery
	 * codes): 10 per 15 minutes and 30 per day, right or wrong. With three valid codes per window that keeps a guesser below one
	 * chance in ten thousand a day. Fails closed.
	 */
	void secondFactorCheck(java.util.UUID userId) {
		this.limiter.consume("mfa-verify-user", userId.toString(), 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
		this.limiter.consume("mfa-verify-user-day", userId.toString(), 30, Duration.ofDays(1), CODE, FailureMode.CLOSED);
	}

	/** 50 sign-in challenge answers per client address per 15 minutes (the challenge token is the credential). Fails closed. */
	void secondFactorChallenge(String address) {
		String ip = ClientRequests.addressBucket(address);
		if (ip != null) {
			this.limiter.consume("mfa-challenge-ip", ip, 50, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
		}
	}

	/** 10 new enrolment secrets per account per hour. Fails closed. */
	void secondFactorEnrol(java.util.UUID userId) {
		this.limiter.consume("mfa-enrol-user", userId.toString(), 10, Duration.ofHours(1), CODE, FailureMode.CLOSED);
	}

	/** 20 second-factor resets per platform administrator per hour. Fails closed. */
	void secondFactorReset(java.util.UUID actorId) {
		this.limiter.consume("mfa-reset-actor", actorId.toString(), 20, Duration.ofHours(1), CODE, FailureMode.CLOSED);
	}

	/** 10 per identifier and 50 per client address per 15 minutes. */
	void password(String identifier, String address) {
		String ip = ClientRequests.addressBucket(address);
		this.limiter.consume("password-identifier", identifier, 10, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
		if (ip != null) {
			this.limiter.consume("password-ip", ip, 50, Duration.ofMinutes(15), CODE, FailureMode.CLOSED);
		}
	}

}
