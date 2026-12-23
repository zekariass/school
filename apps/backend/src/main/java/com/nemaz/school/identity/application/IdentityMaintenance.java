package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import com.nemaz.school.identity.infrastructure.AuthSessionStore;
import com.nemaz.school.identity.infrastructure.MfaStore;
import com.nemaz.school.identity.infrastructure.OtpChallengeStore;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Daily clean-up of sign-in data that is no longer needed: one-time code challenges older
 * than a week (they hold phone numbers and emails), sessions expired for a month and the
 * class-code failure counters of windows that ended more than a day ago. U-51: second-factor
 * challenges expired for a day, the proofs of session families that no longer exist, and
 * devices an account has not signed in on for {@value #DEVICE_DAYS} days (a sign-in after that
 * counts as a new device again). The audit log keeps the history.
 */
@Component
public class IdentityMaintenance {

	static final int DEVICE_DAYS = 400;

	private static final Logger log = LoggerFactory.getLogger(IdentityMaintenance.class);

	private final OtpChallengeStore challenges;

	private final AuthSessionStore sessions;

	private final LoginCodeGuard loginCodeGuard;

	private final MfaStore mfa;

	private final Clock clock;

	IdentityMaintenance(OtpChallengeStore challenges, AuthSessionStore sessions, LoginCodeGuard loginCodeGuard,
			MfaStore mfa, Clock clock) {
		this.loginCodeGuard = loginCodeGuard;
		this.challenges = challenges;
		this.sessions = sessions;
		this.mfa = mfa;
		this.clock = clock;
	}

	@Scheduled(cron = "0 40 2 * * *", zone = "UTC")
	@SchedulerLock(name = "identity.purge")
	@Transactional
	public void purge() {
		Instant now = this.clock.instant();
		int codes = this.challenges.purgeCreatedBefore(now.minus(Duration.ofDays(7)));
		int expired = this.sessions.purgeExpiredBefore(now.minus(Duration.ofDays(30)));
		int counters = this.loginCodeGuard.purgeBefore(now.minus(Duration.ofDays(1)));
		int secondFactor = this.mfa.purgeChallengesBefore(now.minus(Duration.ofDays(1))) + this.mfa.purgeOrphanVerifications()
				+ this.mfa.purgeDevicesUnseenSince(now.minus(Duration.ofDays(DEVICE_DAYS)));
		if (codes + expired + counters + secondFactor > 0) {
			log.info("Purged {} old sign-in codes, {} expired sessions, {} class-code failure counters and {} second-factor rows",
					codes, expired, counters, secondFactor);
		}
	}

}
