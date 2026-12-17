package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.identity.SignInMethodChanged;
import com.nemaz.school.identity.UserAccounts;
import com.nemaz.school.identity.domain.AccountType;
import com.nemaz.school.identity.domain.PasswordCredential;
import com.nemaz.school.identity.domain.User;
import com.nemaz.school.identity.domain.UserStatus;
import com.nemaz.school.identity.infrastructure.PasswordCredentialRepository;
import com.nemaz.school.identity.infrastructure.UserRepository;
import com.nemaz.school.reference.ReferenceData;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link UserAccounts}: account creation and changes for other modules (people), with account-level invariants. */
@Service
@Transactional
class DefaultUserAccounts implements UserAccounts {

	/** Starts with a letter (so it never looks like a phone number), 3 to 31 characters. */
	static final Pattern USERNAME = Pattern.compile("^[a-z][a-z0-9._-]{2,30}$");

	private final UserRepository users;

	private final PasswordCredentialRepository credentials;

	private final PasswordEncoder encoder;

	private final ReferenceData reference;

	private final TokenService tokens;

	private final UserSnapshotCache snapshots;

	private final Clock clock;

	private final PhoneInputs phones;

	private final PasswordPolicy passwordPolicy;

	private final ApplicationEventPublisher events;

	private final AuthRateLimits limits;

	private final AuditLog audit;

	/** Writes the audit row of a refused username in its own transaction (the caller's rolls back with the refusal). */
	private final TransactionTemplate independent;

	DefaultUserAccounts(UserRepository users, PasswordCredentialRepository credentials, PasswordEncoder encoder,
			ReferenceData reference, TokenService tokens, UserSnapshotCache snapshots, Clock clock, PhoneInputs phones,
			PasswordPolicy passwordPolicy, ApplicationEventPublisher events, AuthRateLimits limits, AuditLog audit,
			PlatformTransactionManager transactions) {
		this.limits = limits;
		this.audit = audit;
		this.independent = new TransactionTemplate(transactions);
		this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.phones = phones;
		this.passwordPolicy = passwordPolicy;
		this.events = events;
		this.snapshots = snapshots;
		this.users = users;
		this.credentials = credentials;
		this.encoder = encoder;
		this.reference = reference;
		this.tokens = tokens;
		this.clock = clock;
	}

	/**
	 * The refusal to attach an account that is not active to a school. The answer is the same neutral 409 whatever the account's
	 * state; the refusal is audited (ids only, in its own transaction so the row survives the rollback) and counted against the
	 * administrator, and past the limit the answer is 429 instead.
	 */
	private ApiException attachRefused(ProvisionRequest p) {
		this.independent.executeWithoutResult((status) -> {
			AuditEntry entry = AuditEntry.of("user.attach_refused", AuditOutcome.DENIED);
			if (p.actorId() != null) {
				entry.actor(p.actorId());
			}
			if (p.schoolId() != null) {
				entry.school(p.schoolId());
			}
			this.audit.record(entry);
		});
		if (p.actorId() != null) {
			this.limits.attachRefused(p.actorId());
		}
		return ApiException.conflict("user.contact_unavailable");
	}

	@Override
	public ProvisionedUser findOrCreateVerified(ProvisionRequest p) {
		if (p.actorId() != null) {
			// once the refusal limit is reached every add answers the same 429, whatever the contact is
			this.limits.attachRefusedCheck(p.actorId());
		}
		boolean hasPhone = notBlank(p.phone());
		boolean hasEmail = notBlank(p.email());
		if (!hasPhone && !hasEmail) {
			throw ApiException.badRequest("user.contact_required");
		}
		String phone = hasPhone ? this.phones.toE164(p.phone(), p.country())
			.orElseThrow(() -> ApiException.badRequest("user.invalid_phone")) : null;
		String email = hasEmail
				? Emails.normalize(p.email()).orElseThrow(() -> ApiException.badRequest("user.invalid_email")) : null;
		Optional<User> byPhone = (phone != null) ? this.users.findByPhoneE164(phone) : Optional.empty();
		Optional<User> byEmail = (email != null) ? this.users.findByEmail(email) : Optional.empty();
		if (byPhone.isPresent() && byEmail.isPresent() && !byPhone.get().getId().equals(byEmail.get().getId())) {
			throw ApiException.conflict("user.contact_conflict");
		}
		User existing = byPhone.or(() -> byEmail).orElse(null);
		if (existing != null) {
			if (!existing.isActive()) {
				throw attachRefused(p);
			}
			return view(existing, false, phone, email);
		}
		String givenName = p.givenName().trim();
		String familyName = notBlank(p.familyName()) ? p.familyName().trim() : null;
		String displayName = notBlank(p.displayName()) ? p.displayName().trim()
				: ((familyName != null) ? givenName + " " + familyName : givenName);
		String language = notBlank(p.preferredLanguageCode()) ? p.preferredLanguageCode() : null;
		if (language != null && !this.reference.languageExists(language)) {
			throw ApiException.badRequest("language.unknown");
		}
		Instant now = this.clock.instant();
		User user = User.createByAdmin(givenName, familyName, displayName, email, phone, language);
		if (phone != null) {
			user.verifyPhone(now);
		}
		if (email != null) {
			user.verifyEmail(now);
		}
		try {
			user = this.users.saveAndFlush(user);
		}
		catch (DataIntegrityViolationException ex) {
			// A concurrent request created the same user: use theirs.
			User winner = ((phone != null) ? this.users.findByPhoneE164(phone) : this.users.findByEmail(email))
				.orElseThrow(() -> ex);
			return view(winner, false, phone, email);
		}
		return view(user, true, phone, email);
	}

	/**
	 * The refusal of a username that is already taken. Usernames are unique across all schools, so a refusal tells the caller
	 * that the name exists somewhere: every refusal is audited (in its own transaction, so the row survives the rollback) and
	 * counted against the caller, and past the limit the answer is 429 instead.
	 */
	private ApiException usernameTaken(UUID actorId, UUID schoolId) {
		this.independent.executeWithoutResult((status) -> {
			AuditEntry entry = AuditEntry.of("user.username_conflict", AuditOutcome.DENIED);
			if (actorId != null) {
				entry.actor(actorId);
			}
			if (schoolId != null) {
				entry.school(schoolId);
			}
			this.audit.record(entry);
		});
		if (actorId != null) {
			this.limits.usernameConflict(actorId);
		}
		return ApiException.conflict("user.username_taken");
	}

	@Override
	public UUID createManaged(ManagedRequest r) {
		String givenName = r.givenName().trim();
		String middle = notBlank(r.middleName()) ? r.middleName().trim() : null;
		String family = notBlank(r.familyName()) ? r.familyName().trim() : null;
		String username = normalizeUsername(r.username());
		if (r.preferredLanguageCode() != null && !this.reference.languageExists(r.preferredLanguageCode())) {
			throw ApiException.badRequest("language.unknown");
		}
		if (username != null && r.actorId() != null) {
			this.limits.usernameConflictCheck(r.actorId());
		}
		if (username != null && this.users.findByUsername(username).isPresent()) {
			throw usernameTaken(r.actorId(), r.schoolId());
		}
		User user = User.createManaged(givenName, middle, family, displayName(givenName, middle, family),
				r.dateOfBirth(), blankToNull(r.gender()), username, r.preferredLanguageCode());
		try {
			return this.users.saveAndFlush(user).getId();
		}
		catch (DataIntegrityViolationException ex) {
			throw usernameTaken(r.actorId(), r.schoolId());
		}
	}

	@Override
	public void updateManaged(UUID userId, ManagedChange c) {
		User user = managed(userId);
		String givenName = (c.givenName() != null) ? c.givenName().trim() : user.getGivenName();
		String middle = (c.middleName() != null) ? blankToNull(c.middleName()) : user.getMiddleName();
		String family = (c.familyName() != null) ? blankToNull(c.familyName()) : user.getFamilyName();
		String username = user.getUsername();
		if (c.username() != null) {
			username = normalizeUsername(c.username());
			if (username != null && !username.equalsIgnoreCase(user.getUsername())) {
				if (c.actorId() != null) {
					this.limits.usernameConflictCheck(c.actorId());
				}
				if (this.users.findByUsername(username).isPresent()) {
					throw usernameTaken(c.actorId(), c.schoolId());
				}
			}
		}
		user.updateManaged(givenName, middle, family, displayName(givenName, middle, family),
				(c.dateOfBirth() != null) ? c.dateOfBirth() : user.getDateOfBirth(),
				(c.gender() != null) ? blankToNull(c.gender()) : user.getGender(), username);
		try {
			this.users.saveAndFlush(user);
		}
		catch (DataIntegrityViolationException ex) {
			throw usernameTaken(c.actorId(), c.schoolId());
		}
	}

	/** The password follows {@link PasswordPolicy} like any other; the owner gets a generic notice. */
	@Override
	public void setInitialPassword(UUID userId, String password) {
		User user = managed(userId);
		if (user.getUsername() == null) {
			throw ApiException.conflict("user.username_required");
		}
		this.passwordPolicy.validate(password, user);
		Instant now = this.clock.instant();
		String hash = this.encoder.encode(password);
		PasswordCredential credential = this.credentials.lockByUserId(userId).orElse(null);
		if (credential == null) {
			this.credentials.save(PasswordCredential.initial(userId, hash, now));
		}
		else {
			credential.resetByAdmin(hash, now);
			this.credentials.save(credential);
		}
		this.tokens.revokeAll(userId, null, "PASSWORD_CHANGED");
		this.snapshots.evictAfterCommit(userId);
		this.events.publishEvent(
				new SignInMethodChanged(Ids.newId(), userId, SignInMethodChanged.Change.PASSWORD_RESET_BY_ADMIN));
	}

	@Override
	public void signOutEverywhere(UUID userId) {
		this.tokens.revokeAll(userId, null, "USER_INACTIVE");
	}

	@Override
	public boolean lock(UUID userId) {
		User user = this.users.findById(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		if (user.getStatus() != UserStatus.ACTIVE || user.getDeletedAt() != null) {
			return false;
		}
		user.changeStatus(UserStatus.LOCKED);
		this.users.saveAndFlush(user);
		this.snapshots.evictAfterCommit(userId);
		this.tokens.revokeAll(userId, null, "USER_INACTIVE");
		return true;
	}

	@Override
	public boolean unlock(UUID userId) {
		User user = this.users.findById(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		if (user.getStatus() != UserStatus.LOCKED || user.getDeletedAt() != null) {
			return false;
		}
		user.changeStatus(UserStatus.ACTIVE);
		this.users.saveAndFlush(user);
		this.snapshots.evictAfterCommit(userId);
		return true;
	}

	private User managed(UUID userId) {
		User user = this.users.findById(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		if (user.getAccountType() != AccountType.MANAGED || user.getStatus() == UserStatus.DEACTIVATED) {
			throw ApiException.conflict("user.not_managed");
		}
		return user;
	}

	private static String normalizeUsername(String raw) {
		if (!notBlank(raw)) {
			return null;
		}
		String username = raw.trim().toLowerCase(java.util.Locale.ROOT);
		if (!USERNAME.matcher(username).matches()) {
			throw ApiException.badRequest("user.invalid_username");
		}
		return username;
	}

	private static String displayName(String given, String middle, String family) {
		StringBuilder name = new StringBuilder(given);
		if (middle != null) {
			name.append(' ').append(middle);
		}
		if (family != null) {
			name.append(' ').append(family);
		}
		return name.toString();
	}

	private static ProvisionedUser view(User u, boolean created, String typedPhone, String typedEmail) {
		return new ProvisionedUser(u.getId(), created, u.getDisplayName(), u.getPreferredLanguageCode(),
				u.getPhoneE164(), u.getEmail(), typedPhone, typedEmail);
	}

	private static boolean notBlank(String value) {
		return value != null && !value.isBlank();
	}

	private static String blankToNull(String value) {
		return notBlank(value) ? value.trim() : null;
	}

}
