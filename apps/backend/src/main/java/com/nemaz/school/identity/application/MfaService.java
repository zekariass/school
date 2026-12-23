package com.nemaz.school.identity.application;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.identity.SignInMethodChanged;
import com.nemaz.school.identity.SignInMethodChanged.Change;
import com.nemaz.school.identity.application.TokenService.TokenPair;
import com.nemaz.school.identity.domain.AccountType;
import com.nemaz.school.identity.domain.AuthMethod;
import com.nemaz.school.identity.domain.User;
import com.nemaz.school.identity.infrastructure.MfaStore;
import com.nemaz.school.identity.infrastructure.MfaStore.Challenge;
import com.nemaz.school.identity.infrastructure.MfaStore.Factor;
import com.nemaz.school.identity.infrastructure.UserRepository;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The second factor (U-51): a TOTP authenticator per account with single-use recovery codes.
 * <ul>
 * <li><b>Enrolment:</b> {@link #startEnrolment} seals a new secret (PENDING) and shows it once as an {@code otpauth://} URI (the
 * client draws the QR code itself); {@link #confirmEnrolment} needs a first code within {@code enrolment-ttl}, makes the factor
 * ACTIVE, shows {@value RecoveryCodes#COUNT} recovery codes once, marks this session as verified and ends the account's other
 * sessions (they never proved the factor).</li>
 * <li><b>Codes:</b> a TOTP code of the current step or one either side and newer than the last accepted one (a code is never
 * accepted twice; a replay is refused and audited), or an unused recovery code. Every check is limited per account
 * ({@code AuthRateLimits.secondFactorCheck}, fails closed) and audited without the code. Every failure is 400
 * {@code mfa.invalid_code}.</li>
 * <li><b>Sign-in:</b> an account with an ACTIVE factor gets no tokens from its first factor but a challenge
 * ({@link #issueChallenge}): 256 random bits, only the SHA-256 stored, {@code challenge-ttl}, {@code challenge-max-attempts}
 * answers, single use. {@link #completeChallenge} starts the session as verified.</li>
 * <li><b>Step-up:</b> {@link #verify} re-proves the factor for the current session family; {@code @RequiresStepUp} endpoints
 * need a proof within {@code step-up-window} ({@link MfaEnforcement}).</li>
 * <li><b>Switching off</b> needs a fresh code; a <b>reset</b> by a platform administrator ({@code platform.users.mfa_reset}, step-up,
 * reason code) removes the factor and ends every session of the account. Both, enrolment, new recovery codes and the use of a
 * recovery code tell the owner ({@link SignInMethodChanged}).</li>
 * </ul>
 * The secret, codes and challenge tokens are never logged, audited, put in an event, an error or a {@code toString}.
 */
@Service
public class MfaService {

	private static final Pattern CHALLENGE_TOKEN = Pattern.compile("^[A-Za-z0-9_-]{43}$");

	private static final int CHALLENGE_BYTES = 32;

	private final SecureRandom random = new SecureRandom();

	private final MfaStore store;

	private final MfaSecretCipher cipher;

	private final MfaProperties props;

	private final OtpCodes codes;

	private final UserRepository users;

	private final UserSnapshotCache snapshots;

	private final TokenService tokens;

	private final SignInDevices devices;

	private final AuthRateLimits limits;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final TransactionTemplate tx;

	/** {@code school.auth.mfa.enforce}; a test in this package may switch it in the shared context ({@link #enforce(boolean)}). */
	private volatile boolean enforce;

	MfaService(MfaStore store, MfaSecretCipher cipher, MfaProperties props, OtpCodes codes, UserRepository users,
			UserSnapshotCache snapshots, TokenService tokens, SignInDevices devices, AuthRateLimits limits, AuditLog audit,
			ApplicationEventPublisher events, Clock clock, TransactionTemplate tx) {
		this.store = store;
		this.cipher = cipher;
		this.props = props;
		this.codes = codes;
		this.users = users;
		this.snapshots = snapshots;
		this.tokens = tokens;
		this.devices = devices;
		this.limits = limits;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
		this.tx = tx;
		this.enforce = props.enforce();
	}

	/** Lets a test in this package switch the privileged-account rule on and off in the shared application context. */
	void enforce(boolean on) {
		this.enforce = on;
	}

	// ---- state

	/** The caller's second factor and this session's proof of it. */
	@Transactional(readOnly = true)
	public State state(CurrentUser current) {
		Factor factor = this.store.findFactor(current.userId()).orElse(null);
		boolean enrolled = factor != null && factor.active();
		boolean pending = factor != null && !factor.active();
		Instant verifiedAt = enrolled ? this.store.verifiedAt(current.sessionId(), current.userId()).orElse(null) : null;
		Instant stepUpUntil = (verifiedAt != null) ? verifiedAt.plus(this.props.stepUpWindow()) : null;
		if (stepUpUntil != null && !stepUpUntil.isAfter(this.clock.instant())) {
			stepUpUntil = null;
		}
		return new State(enrolled, pending, required(current), verifiedAt != null, stepUpUntil,
				enrolled ? this.store.unusedRecoveryCodes(current.userId()) : 0, enrolled ? factor.confirmedAt() : null);
	}

	/** True when the account must have a second factor (enforcement on and a privileged role). */
	public boolean required(CurrentUser current) {
		return this.enforce && MfaPolicy.privileged(current.grants());
	}

	/** True when the account has an ACTIVE factor. */
	public boolean enrolled(UUID userId) {
		return this.store.hasActiveFactor(userId);
	}

	// ---- enrolment

	/** Seals a new secret for the caller and shows it once. 409 {@code mfa.already_enrolled} while a factor is ACTIVE. */
	public Enrolment startEnrolment(CurrentUser current) {
		this.limits.secondFactorEnrol(current.userId());
		return this.tx.execute((status) -> {
			User user = account(current.userId());
			if (user.getAccountType() != AccountType.STANDARD) {
				throw ApiException.forbidden("mfa.not_available");
			}
			byte[] secret = Totp.newSecret();
			try {
				Instant now = this.clock.instant();
				if (!this.store.savePending(user.getId(), this.cipher.seal(secret, user.getId()), now)) {
					throw ApiException.conflict("mfa.already_enrolled");
				}
				this.audit.record(AuditEntry.of("identity.mfa.enrolment_start", AuditOutcome.SUCCESS).target("user", user.getId()));
				String base32 = Totp.base32(secret);
				return new Enrolment(base32, Totp.uri(this.props.issuer(), accountLabel(user), base32),
						this.props.enrolmentTtl().toSeconds());
			}
			finally {
				Arrays.fill(secret, (byte) 0);
			}
		});
	}

	/**
	 * Proves the pending secret with a first code: the factor becomes ACTIVE, the recovery codes are returned (once), this session
	 * is verified and the account's other sessions end. 409 {@code mfa.not_pending} without a pending secret,
	 * {@code mfa.enrolment_expired} when it waited too long, 400 {@code mfa.invalid_code}.
	 */
	public List<String> confirmEnrolment(CurrentUser current, String code) {
		this.limits.secondFactorCheck(current.userId());
		Outcome<List<String>> outcome = this.tx.execute((status) -> {
			Instant now = this.clock.instant();
			Factor factor = this.store.lockFactor(current.userId()).orElse(null);
			if (factor == null || factor.active()) {
				return Outcome.refused("mfa.not_pending");
			}
			if (!factor.createdAt().plus(this.props.enrolmentTtl()).isAfter(now)) {
				return Outcome.refused("mfa.enrolment_expired");
			}
			byte[] secret = this.cipher.open(factor.secretEnvelope(), current.userId());
			long step;
			try {
				step = Totp.match(secret, code, now, null);
			}
			finally {
				Arrays.fill(secret, (byte) 0);
			}
			if (step < 0) {
				failure(current.userId(), "identity.mfa.enrol", "wrong_code");
				return Outcome.refused("mfa.invalid_code");
			}
			this.store.activate(current.userId(), step, now);
			List<String> recovery = newRecoveryCodes(current.userId(), now);
			this.store.markVerified(current.sessionId(), current.userId(), now);
			List<UUID> signedOut = this.tokens.revokeAll(current.userId(), current.sessionId(), "MFA_CHANGED");
			this.snapshots.evictAfterCommit(current.userId());
			this.audit.record(AuditEntry.of("identity.mfa.enrol", AuditOutcome.SUCCESS)
				.target("user", current.userId())
				.metadata("kind", "TOTP")
				.metadata("otherSessionsRevoked", signedOut.size()));
			changed(current.userId(), Change.SECOND_FACTOR_ENABLED);
			return Outcome.ok(recovery);
		});
		return outcome.orThrow();
	}

	/** Re-proves the factor for the caller's session (step-up). 409 {@code mfa.not_enrolled}, 400 {@code mfa.invalid_code}. */
	public void verify(CurrentUser current, String code) {
		this.limits.secondFactorCheck(current.userId());
		Outcome<Boolean> outcome = this.tx.execute((status) -> {
			Instant now = this.clock.instant();
			CodeCheck check = check(current.userId(), code, now);
			if (check == CodeCheck.NOT_ENROLLED) {
				return Outcome.refused("mfa.not_enrolled");
			}
			if (!check.passed()) {
				failure(current.userId(), "identity.mfa.verify", check.reason());
				return Outcome.refused("mfa.invalid_code");
			}
			this.store.markVerified(current.sessionId(), current.userId(), now);
			this.audit.record(AuditEntry.of("identity.mfa.verify", AuditOutcome.SUCCESS)
				.target("user", current.userId())
				.metadata("method", check.name()));
			return Outcome.ok(true);
		});
		outcome.orThrow();
	}

	/**
	 * Switches the caller's factor off with a fresh code: the factor and the recovery codes are deleted, every proof of the account
	 * is forgotten and its other sessions end. With enforcement on, a privileged account can then only enrol again.
	 */
	public void disable(CurrentUser current, String code) {
		this.limits.secondFactorCheck(current.userId());
		Outcome<Boolean> outcome = this.tx.execute((status) -> {
			Instant now = this.clock.instant();
			CodeCheck check = check(current.userId(), code, now);
			if (check == CodeCheck.NOT_ENROLLED) {
				return Outcome.refused("mfa.not_enrolled");
			}
			if (!check.passed()) {
				failure(current.userId(), "identity.mfa.disable", check.reason());
				return Outcome.refused("mfa.invalid_code");
			}
			this.store.deleteFactor(current.userId());
			this.store.forgetVerifications(current.userId());
			List<UUID> signedOut = this.tokens.revokeAll(current.userId(), current.sessionId(), "MFA_CHANGED");
			this.snapshots.evictAfterCommit(current.userId());
			this.audit.record(AuditEntry.of("identity.mfa.disable", AuditOutcome.SUCCESS)
				.target("user", current.userId())
				.metadata("method", check.name())
				.metadata("otherSessionsRevoked", signedOut.size()));
			changed(current.userId(), Change.SECOND_FACTOR_DISABLED);
			return Outcome.ok(true);
		});
		outcome.orThrow();
	}

	/** Replaces the caller's recovery codes after a fresh code; the new ones are returned once and the old ones stop working. */
	public List<String> replaceRecoveryCodes(CurrentUser current, String code) {
		this.limits.secondFactorCheck(current.userId());
		Outcome<List<String>> outcome = this.tx.execute((status) -> {
			Instant now = this.clock.instant();
			CodeCheck check = check(current.userId(), code, now);
			if (check == CodeCheck.NOT_ENROLLED) {
				return Outcome.refused("mfa.not_enrolled");
			}
			if (!check.passed()) {
				failure(current.userId(), "identity.mfa.recovery_codes", check.reason());
				return Outcome.refused("mfa.invalid_code");
			}
			List<String> recovery = newRecoveryCodes(current.userId(), now);
			this.store.markVerified(current.sessionId(), current.userId(), now);
			this.audit.record(AuditEntry.of("identity.mfa.recovery_codes", AuditOutcome.SUCCESS)
				.target("user", current.userId())
				.metadata("method", check.name())
				.metadata("codes", recovery.size()));
			changed(current.userId(), Change.RECOVERY_CODES_REPLACED);
			return Outcome.ok(recovery);
		});
		return outcome.orThrow();
	}

	// ---- reset by a platform administrator

	/**
	 * Removes the second factor of another account (lost phone): every session of the account ends, its proofs and live challenges are
	 * forgotten, the owner is told. 404 {@code user.not_found}, 409 {@code mfa.cannot_reset_self} (use the own switch-off),
	 * 409 {@code mfa.not_enrolled} when the account has no factor (active or pending).
	 */
	public void resetByAdmin(CurrentUser actor, UUID userId, ResetReason reason) {
		this.limits.secondFactorReset(actor.userId());
		if (actor.userId().equals(userId)) {
			throw ApiException.conflict("mfa.cannot_reset_self");
		}
		this.tx.executeWithoutResult((status) -> {
			if (this.users.findById(userId).isEmpty()) {
				throw ApiException.notFound("user.not_found");
			}
			Instant now = this.clock.instant();
			boolean wasActive = this.store.lockFactor(userId).map(Factor::active).orElse(false);
			if (!this.store.deleteFactor(userId)) {
				throw ApiException.conflict("mfa.not_enrolled");
			}
			this.store.forgetVerifications(userId);
			this.store.endLiveChallenges(userId, now);
			List<UUID> signedOut = this.tokens.revokeAll(userId, null, "MFA_CHANGED");
			this.snapshots.evictAfterCommit(userId);
			this.audit.record(AuditEntry.of("identity.mfa.reset", AuditOutcome.SUCCESS)
				.target("user", userId)
				.metadata("reasonCode", reason.name())
				.metadata("wasActive", wasActive)
				.metadata("sessionsRevoked", signedOut.size()));
			if (wasActive) {
				changed(userId, Change.SECOND_FACTOR_RESET_BY_ADMIN);
			}
		});
	}

	// ---- the sign-in challenge

	/**
	 * Called by a sign-in in its own transaction once the first factor is right: for an account with an ACTIVE factor, a new
	 * challenge (earlier live ones end) instead of tokens; empty otherwise.
	 */
	Optional<IssuedChallenge> issueChallenge(UUID userId, AuthMethod method) {
		if (!this.store.hasActiveFactor(userId)) {
			return Optional.empty();
		}
		Instant now = this.clock.instant();
		this.store.endLiveChallenges(userId, now);
		byte[] bytes = new byte[CHALLENGE_BYTES];
		this.random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		this.store.insertChallenge(Ids.newId(), userId, Hashes.sha256Hex(token), method.name(), now.plus(this.props.challengeTtl()),
				now);
		this.audit.record(AuditEntry.of("auth.mfa.challenge", AuditOutcome.SUCCESS)
			.actor(userId)
			.target("user", userId)
			.metadata("firstFactor", method.name()));
		return Optional.of(new IssuedChallenge(token, this.props.challengeTtl().toSeconds()));
	}

	/**
	 * Answers a sign-in challenge with a TOTP or recovery code and starts the session (verified). A dead challenge (unknown, used,
	 * expired, out of attempts) is 400 {@code mfa.challenge_invalid}: start the sign-in again; a wrong code 400
	 * {@code mfa.invalid_code} while attempts are left. Limited per client address and per account; fails closed.
	 */
	public TokenPair completeChallenge(String challengeToken, String code) {
		this.limits.secondFactorChallenge(ClientRequests.ip());
		if (challengeToken == null || !CHALLENGE_TOKEN.matcher(challengeToken).matches()) {
			throw ApiException.badRequest("mfa.challenge_invalid");
		}
		String hash = Hashes.sha256Hex(challengeToken);
		UUID owner = this.tx.execute((status) -> this.store.lockChallenge(hash).map(Challenge::userId).orElse(null));
		if (owner == null) {
			throw ApiException.badRequest("mfa.challenge_invalid");
		}
		this.limits.secondFactorCheck(owner);
		Outcome<TokenPair> outcome = this.tx.execute((status) -> {
			Instant now = this.clock.instant();
			Challenge challenge = this.store.lockChallenge(hash).orElse(null);
			if (challenge == null || challenge.consumedAt() != null || !challenge.expiresAt().isAfter(now)
					|| challenge.attempts() >= this.props.challengeMaxAttempts()) {
				return Outcome.refused("mfa.challenge_invalid");
			}
			this.store.recordChallengeAttempt(challenge.id());
			CodeCheck check = check(challenge.userId(), code, now);
			if (!check.passed()) {
				AuditEntry entry = AuditEntry.of("auth.mfa.verify", AuditOutcome.FAILURE)
					.actor(null)
					.target("user", challenge.userId())
					.metadata("reason", check.reason())
					.metadata("attempts", challenge.attempts() + 1);
				this.audit.record(entry);
				return Outcome.refused((check == CodeCheck.NOT_ENROLLED) ? "mfa.challenge_invalid" : "mfa.invalid_code");
			}
			User user = this.users.findById(challenge.userId()).orElse(null);
			if (user == null || !user.isActive()) {
				return Outcome.refused("mfa.challenge_invalid");
			}
			this.store.consumeChallenge(challenge.id(), now);
			boolean signedInBefore = user.getLastLoginAt() != null;
			user.signedIn(now);
			this.users.save(user);
			TokenPair pair = this.tokens.startSession(user.getId(), AuthMethod.valueOf(challenge.authMethod()), true);
			this.devices.signedIn(user.getId(), signedInBefore);
			this.audit.record(AuditEntry.of("auth.mfa.verify", AuditOutcome.SUCCESS)
				.actor(user.getId())
				.target("user", user.getId())
				.metadata("method", check.name())
				.metadata("firstFactor", challenge.authMethod()));
			return Outcome.ok(pair);
		});
		return outcome.orThrow();
	}

	// ---- helpers

	/**
	 * Checks a code of an account with an ACTIVE factor, under the factor's row lock: a TOTP code (its step recorded) or an unused
	 * recovery code (marked used, the owner told). Never throws for a wrong code.
	 */
	private CodeCheck check(UUID userId, String code, Instant now) {
		Factor factor = this.store.lockFactor(userId).orElse(null);
		if (factor == null || !factor.active()) {
			return CodeCheck.NOT_ENROLLED;
		}
		if (Totp.looksLikeCode(code)) {
			byte[] secret = this.cipher.open(factor.secretEnvelope(), userId);
			long step;
			try {
				step = Totp.match(secret, code, now, null);
			}
			finally {
				Arrays.fill(secret, (byte) 0);
			}
			if (step < 0) {
				return CodeCheck.WRONG;
			}
			if (factor.lastUsedStep() != null && step <= factor.lastUsedStep()) {
				return CodeCheck.REPLAY;
			}
			this.store.recordStep(userId, step, now);
			return CodeCheck.TOTP;
		}
		Optional<String> recovery = RecoveryCodes.normalize(code);
		if (recovery.isPresent() && this.store.useRecoveryCode(userId, recoveryHash(userId, recovery.get()), now)) {
			changed(userId, Change.RECOVERY_CODE_USED);
			return CodeCheck.RECOVERY_CODE;
		}
		return CodeCheck.WRONG;
	}

	private List<String> newRecoveryCodes(UUID userId, Instant now) {
		List<String> printed = RecoveryCodes.newSet();
		List<UUID> ids = new ArrayList<>();
		List<String> hashes = new ArrayList<>();
		for (String code : printed) {
			ids.add(Ids.newId());
			hashes.add(recoveryHash(userId, RecoveryCodes.normalize(code).orElseThrow()));
		}
		this.store.replaceRecoveryCodes(userId, ids, hashes, now);
		return printed;
	}

	private String recoveryHash(UUID userId, String normalized) {
		return this.codes.hmac("mfa-recovery:" + userId, normalized);
	}

	private void failure(UUID userId, String action, String reason) {
		this.audit.record(AuditEntry.of(action, AuditOutcome.FAILURE).target("user", userId).metadata("reason", reason));
	}

	private void changed(UUID userId, Change change) {
		this.events.publishEvent(new SignInMethodChanged(Ids.newId(), userId, change));
	}

	private User account(UUID userId) {
		return this.users.findById(userId).orElseThrow(() -> ApiException.unauthorized("auth.account_inactive"));
	}

	/** The name an authenticator app shows: the display name (never a phone number or e-mail address). */
	private static String accountLabel(User user) {
		String name = (user.getDisplayName() != null) ? user.getDisplayName().replace(":", " ").strip() : "";
		return name.isEmpty() ? "account" : name;
	}

	/** Why a platform administrator reset somebody's second factor. */
	public enum ResetReason {

		LOST_DEVICE, SUSPECTED_COMPROMISE, OTHER

	}

	private enum CodeCheck {

		TOTP, RECOVERY_CODE, WRONG, REPLAY, NOT_ENROLLED;

		boolean passed() {
			return this == TOTP || this == RECOVERY_CODE;
		}

		String reason() {
			return switch (this) {
				case WRONG -> "wrong_code";
				case REPLAY -> "replayed_code";
				case NOT_ENROLLED -> "not_enrolled";
				default -> "ok";
			};
		}

	}

	/** The result of a transaction that must commit its audit rows before a refusal is thrown. */
	private record Outcome<T>(T value, String refusal) {

		static <T> Outcome<T> ok(T value) {
			return new Outcome<>(value, null);
		}

		static <T> Outcome<T> refused(String code) {
			return new Outcome<>(null, code);
		}

		T orThrow() {
			if (this.refusal == null) {
				return this.value;
			}
			if (this.refusal.equals("mfa.invalid_code") || this.refusal.equals("mfa.challenge_invalid")) {
				throw ApiException.badRequest(this.refusal);
			}
			throw ApiException.conflict(this.refusal);
		}

	}

	/** The caller's second factor: whether it exists, whether it must, and this session's proof. */
	public record State(boolean enrolled, boolean pending, boolean required, boolean sessionVerified, Instant stepUpValidUntil,
			int recoveryCodesLeft, Instant enrolledAt) {
	}

	/** A secret shown once: base32 for typing, the {@code otpauth://} URI for the QR code. */
	public record Enrolment(String secret, String otpauthUri, long expiresIn) {

		@Override
		public String toString() {
			return "Enrolment[redacted]";
		}

	}

	/** A challenge token shown once. */
	public record IssuedChallenge(String token, long expiresIn) {

		@Override
		public String toString() {
			return "IssuedChallenge[redacted]";
		}

	}

}
