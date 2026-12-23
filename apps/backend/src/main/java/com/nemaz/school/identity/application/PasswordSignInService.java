package com.nemaz.school.identity.application;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.identity.application.TokenService.TokenPair;
import com.nemaz.school.identity.domain.AccountType;
import com.nemaz.school.identity.domain.AuthMethod;
import com.nemaz.school.identity.domain.PasswordCredential;
import com.nemaz.school.identity.domain.User;
import com.nemaz.school.identity.infrastructure.PasswordCredentialRepository;
import com.nemaz.school.identity.infrastructure.UserRepository;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Password sign-in (secondary, for staff who prefer it). Identifier: email, phone (national
 * format read in {@code country}, else the platform default country) or username. Unknown account, wrong
 * password, locked credential and inactive account all answer the same 400
 * {@code auth.invalid_credentials}, and an unknown account still runs one argon2 hash, so
 * neither the body nor the timing reveals which. Five consecutive failures lock the password
 * for 15 minutes (a correct password is refused while locked). A successful sign-in re-hashes a password
 * whose stored hash uses weaker argon2 parameters than the current encoder. The rate limits fail closed
 * (503 without Redis).
 */
@Service
public class PasswordSignInService {

	static final int MAX_PASSWORD_LENGTH = 128;

	private final UserRepository users;

	private final PasswordCredentialRepository credentials;

	private final PasswordEncoder encoder;

	private final TokenService tokens;

	private final java.util.List<com.nemaz.school.identity.ManagedAccountPolicy> managedPolicies;

	private final AuthRateLimits limits;

	private final AuditLog audit;

	private final IdentityProperties props;

	private final Clock clock;

	private final TransactionTemplate tx;

	private final String dummyHash;

	private final PhoneInputs phones;

	private final MfaService mfa;

	private final SignInDevices devices;

	PasswordSignInService(UserRepository users, PasswordCredentialRepository credentials, PasswordEncoder encoder,
			TokenService tokens, java.util.List<com.nemaz.school.identity.ManagedAccountPolicy> managedPolicies,
			AuthRateLimits limits, AuditLog audit, IdentityProperties props, Clock clock, TransactionTemplate tx,
			PhoneInputs phones, MfaService mfa, SignInDevices devices) {
		this.mfa = mfa;
		this.devices = devices;
		this.phones = phones;
		this.users = users;
		this.credentials = credentials;
		this.encoder = encoder;
		this.tokens = tokens;
		this.managedPolicies = managedPolicies;
		this.limits = limits;
		this.audit = audit;
		this.props = props;
		this.clock = clock;
		this.tx = tx;
		byte[] random = new byte[24];
		new SecureRandom().nextBytes(random);
		this.dummyHash = encoder.encode(Base64.getEncoder().encodeToString(random));
	}

	/** Tokens, or (U-51) a second-factor challenge when the account has a second factor. */
	public SignInResult signIn(String identifier, String country, String password) {
		String normalized = normalizeIdentifier(identifier, country);
		this.limits.password(normalized, ClientRequests.ip());
		String checked = (password != null && password.length() <= MAX_PASSWORD_LENGTH) ? password : "";
		SignInResult result = this.tx.execute((status) -> attempt(normalized, checked).orElse(null));
		if (result == null) {
			throw ApiException.badRequest("auth.invalid_credentials");
		}
		return result;
	}

	private Optional<SignInResult> attempt(String identifier, String password) {
		User user = lookup(identifier).orElse(null);
		if (user != null && user.getAccountType() == AccountType.MANAGED
				&& !this.managedPolicies.stream().allMatch((p) -> p.mayUsePassword(user.getId()))) {
			// A student whose school does not allow passwords: indistinguishable from a wrong password.
			this.encoder.matches(password, this.dummyHash);
			return fail(identifier, user, AuditOutcome.DENIED, "password_login_disabled");
		}
		PasswordCredential credential = (user != null) ? this.credentials.lockByUserId(user.getId()).orElse(null)
				: null;
		if (credential == null) {
			this.encoder.matches(password, this.dummyHash);
			return fail(identifier, user, AuditOutcome.FAILURE, "unknown_account");
		}
		Instant now = this.clock.instant();
		if (credential.isLocked(now)) {
			this.encoder.matches(password, this.dummyHash);
			return fail(identifier, user, AuditOutcome.DENIED, "locked");
		}
		if (!this.encoder.matches(password, credential.getPasswordHash())) {
			boolean locked = credential.recordFailure(this.props.password().maxFailures(),
					now.plus(this.props.password().lockDuration()));
			this.credentials.save(credential);
			if (locked) {
				this.audit.record(AuditEntry.of("auth.password.lockout", AuditOutcome.DENIED)
					.actor(null)
					.target("user", user.getId())
					.metadata("lockedUntil", credential.getLockedUntil().toString()));
			}
			return fail(identifier, user, AuditOutcome.FAILURE, "wrong_password");
		}
		if (!user.isActive()) {
			return fail(identifier, user, AuditOutcome.DENIED, "inactive_account");
		}
		credential.recordSuccess();
		if (this.encoder.upgradeEncoding(credential.getPasswordHash())) {
			// A hash made with weaker parameters than today's: replace it while the plain password is at hand.
			credential.rehash(this.encoder.encode(password));
		}
		this.credentials.save(credential);
		this.audit.record(AuditEntry.of("auth.password.sign_in", AuditOutcome.SUCCESS)
			.actor(user.getId())
			.target("user", user.getId())
			.metadata("identifier", Masking.identifier(identifier)));
		// U-51: an account with a second factor gets a challenge, not tokens (the sign-in finishes at POST /auth/mfa/verify)
		Optional<MfaService.IssuedChallenge> second = this.mfa.issueChallenge(user.getId(), AuthMethod.PASSWORD);
		if (second.isPresent()) {
			return Optional.of(new SignInResult.SecondFactorNeeded(second.get()));
		}
		boolean signedInBefore = user.getLastLoginAt() != null;
		user.signedIn(now);
		this.users.save(user);
		TokenPair pair = this.tokens.startSession(user.getId(), AuthMethod.PASSWORD);
		this.devices.signedIn(user.getId(), signedInBefore);
		return Optional.of(new SignInResult.Tokens(pair));
	}

	private <T> Optional<T> fail(String identifier, User user, AuditOutcome outcome, String reason) {
		AuditEntry entry = AuditEntry.of("auth.password.sign_in", outcome)
			.actor(null)
			.metadata("identifier", Masking.identifier(identifier))
			.metadata("reason", reason);
		if (user != null) {
			entry.target("user", user.getId());
		}
		this.audit.record(entry);
		return Optional.empty();
	}

	private Optional<User> lookup(String identifier) {
		if (identifier.indexOf('@') >= 0) {
			return this.users.findByEmail(identifier);
		}
		if (identifier.startsWith("+")) {
			return this.users.findByPhoneE164(identifier);
		}
		return this.users.findByUsername(identifier);
	}

	/** Email lower-cased, phone in E.164, otherwise the username lower-cased. */
	String normalizeIdentifier(String identifier, String country) {
		String raw = (identifier != null) ? identifier.trim() : "";
		if (raw.indexOf('@') >= 0) {
			return Emails.normalize(raw).orElse(raw.toLowerCase(Locale.ROOT));
		}
		if (raw.matches("^[+0-9][0-9 ()-]{5,}$")) {
			Optional<String> phone = this.phones.toE164(raw, country);
			if (phone.isPresent()) {
				return phone.get();
			}
		}
		return raw.toLowerCase(Locale.ROOT);
	}

}
