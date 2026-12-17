package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessibleScopes;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.identity.domain.User;
import com.nemaz.school.identity.infrastructure.UserRepository;
import com.nemaz.school.reference.ReferenceData;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Minimal user provisioning for administrators (full invitations arrive with M3/M5): creates
 * an ACTIVE STANDARD account whose phone or email counts as verified (the administrator
 * vouches for it) so the person can sign in with a one-time code, and finds a user by an
 * exact phone or email, for assigning roles. There is deliberately no listing or search.
 * <p>
 * A lookup (by phone, email or id) answers about anybody for a platform administrator. For an administrator of a country or an
 * organization it answers only about people who already hold a role or a school membership inside that scope; everybody else is
 * {@code user.not_found}. Every lookup is rate limited and audited (ids only).
 */
@Service
@Transactional
public class UserProvisioningService {

	private final UserRepository users;

	private final ReferenceData reference;

	private final AuthRateLimits limits;

	private final AuditLog audit;

	private final Clock clock;

	private final PhoneInputs phones;

	private final AccessControl access;

	private final JdbcClient jdbc;

	/** Writes the audit row of a refusal or a miss in its own transaction (the caller's rolls back with the answer). */
	private final TransactionTemplate independent;

	UserProvisioningService(UserRepository users, ReferenceData reference, AuthRateLimits limits, AuditLog audit,
			Clock clock, PhoneInputs phones, AccessControl access, JdbcClient jdbc, PlatformTransactionManager transactions) {
		this.independent = new TransactionTemplate(transactions);
		this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.phones = phones;
		this.access = access;
		this.jdbc = jdbc;
		this.users = users;
		this.reference = reference;
		this.limits = limits;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Creates the account. For a platform administrator a phone or email that is taken is 409 ({@code user.phone_taken},
	 * {@code user.email_taken}). For anybody else the answer to an existing contact is the same as for a new account: the
	 * existing id with the typed name and the typed contact masked (charged to the lookup limit), so that the call does not
	 * tell whether a contact belongs to somebody; an account that is not active is the neutral 409
	 * {@code user.contact_unavailable} (audited, counted).
	 */
	public Created create(CurrentUser actor, Provision p) {
		boolean hasPhone = notBlank(p.phone());
		boolean hasEmail = notBlank(p.email());
		if (!hasPhone && !hasEmail) {
			throw ApiException.badRequest("user.contact_required");
		}
		String phone = hasPhone ? this.phones.toE164(p.phone(), p.country())
			.orElseThrow(() -> ApiException.badRequest("user.invalid_phone")) : null;
		String email = hasEmail
				? Emails.normalize(p.email()).orElseThrow(() -> ApiException.badRequest("user.invalid_email")) : null;
		String givenName = p.givenName().trim();
		String familyName = notBlank(p.familyName()) ? p.familyName().trim() : null;
		String displayName = notBlank(p.displayName()) ? p.displayName().trim()
				: ((familyName != null) ? givenName + " " + familyName : givenName);
		String language = notBlank(p.preferredLanguageCode()) ? p.preferredLanguageCode() : null;
		if (language != null && !this.reference.languageExists(language)) {
			throw ApiException.badRequest("language.unknown");
		}
		boolean platform = this.access.accessible(actor, Permissions.PLATFORM_ROLES_MANAGE).platform();
		if (!platform) {
			this.limits.userLookup(actor.userId());
			Optional<User> byPhone = (phone != null) ? this.users.findByPhoneE164(phone) : Optional.empty();
			Optional<User> byEmail = (email != null) ? this.users.findByEmail(email) : Optional.empty();
			if (byPhone.isPresent() && byEmail.isPresent() && !byPhone.get().getId().equals(byEmail.get().getId())) {
				throw ApiException.conflict("user.contact_conflict");
			}
			User existing = byPhone.or(() -> byEmail).orElse(null);
			if (existing != null) {
				if (!existing.isActive()) {
					this.independent.executeWithoutResult((status) -> this.audit
						.record(AuditEntry.of("user.attach_refused", AuditOutcome.DENIED).target("user", existing.getId())));
					this.limits.attachRefused(actor.userId());
					throw ApiException.conflict("user.contact_unavailable");
				}
				this.audit.record(AuditEntry.of("user.lookup", AuditOutcome.SUCCESS).target("user", existing.getId()));
				return new Created(existing.getId(), displayName, Masking.phone(phone), Masking.email(email));
			}
		}
		if (phone != null && this.users.findByPhoneE164(phone).isPresent()) {
			throw ApiException.conflict("user.phone_taken");
		}
		if (email != null && this.users.findByEmail(email).isPresent()) {
			throw ApiException.conflict("user.email_taken");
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
			// A concurrent request took the phone or email between the check and the insert.
			throw ApiException.conflict((phone != null) ? "user.phone_taken" : "user.email_taken");
		}
		this.audit.record(AuditEntry.of("user.create", AuditOutcome.SUCCESS)
			.target("user", user.getId())
			.metadata("phone", Masking.phone(phone))
			.metadata("email", Masking.email(email)));
		return new Created(user.getId(), user.getDisplayName(), Masking.phone(user.getPhoneE164()),
				Masking.email(user.getEmail()));
	}

	public record Created(UUID id, String displayName, String maskedPhone, String maskedEmail) {
	}

	/** An exact match on one phone or one email; {@code user.not_found} (404) otherwise (a person outside the scope too). */
	public UserMatch lookup(CurrentUser actor, String phone, String email, String country) {
		boolean hasPhone = notBlank(phone);
		boolean hasEmail = notBlank(email);
		if (hasPhone == hasEmail) {
			throw ApiException.badRequest("user.contact_required");
		}
		this.limits.userLookup(actor.userId());
		Optional<User> found;
		boolean byPhone = hasPhone;
		if (byPhone) {
			String e164 = this.phones.toE164(phone, country).orElseThrow(() -> ApiException.badRequest("user.invalid_phone"));
			found = this.users.findByPhoneE164(e164);
		}
		else {
			String normalized = Emails.normalize(email).orElseThrow(() -> ApiException.badRequest("user.invalid_email"));
			found = this.users.findByEmail(normalized);
		}
		User user = visible(actor, found.filter((u) -> u.getDeletedAt() == null));
		this.audit.record(AuditEntry.of("user.lookup", AuditOutcome.SUCCESS).target("user", user.getId()));
		return new UserMatch(user.getId(), user.getDisplayName(),
				byPhone ? Masking.phone(user.getPhoneE164()) : Masking.email(user.getEmail()), user.getStatus().name());
	}

	/**
	 * A user by id (ids are unguessable UUIDs), for listings that only hold ids such as role
	 * assignments: display name and masked destination, never the full phone or email.
	 */
	public UserMatch get(CurrentUser actor, UUID id) {
		this.limits.userGet(actor.userId());
		User user = visible(actor, this.users.findById(id).filter((u) -> u.getDeletedAt() == null));
		this.audit.record(AuditEntry.of("user.lookup", AuditOutcome.SUCCESS).target("user", user.getId()));
		String destination = (user.getPhoneE164() != null) ? Masking.phone(user.getPhoneE164())
				: Masking.email(user.getEmail());
		return new UserMatch(user.getId(), user.getDisplayName(), destination, user.getStatus().name());
	}

	/**
	 * The user when the caller may know them, else the one 404 of an unknown person. A miss and an out-of-scope person are both
	 * audited (the {@code result} tells them apart in the audit only, in its own transaction so the row survives the rollback).
	 */
	private User visible(CurrentUser actor, Optional<User> found) {
		if (found.isPresent() && inCallersScope(actor, found.get().getId())) {
			return found.get();
		}
		String result = found.isPresent() ? "OUT_OF_SCOPE" : "NOT_FOUND";
		this.independent.executeWithoutResult((status) -> this.audit
			.record(AuditEntry.of("user.lookup", AuditOutcome.FAILURE).metadata("result", result)));
		throw ApiException.notFound("user.not_found");
	}

	private static final UUID NO_ID = new UUID(0, 0);

	/**
	 * A platform administrator sees everybody. Any other holder of {@code platform.roles.manage} sees a person only when they
	 * hold an active role, or a staff or student membership, inside the scopes the permission covers for the caller.
	 */
	private boolean inCallersScope(CurrentUser actor, UUID userId) {
		AccessibleScopes scopes = this.access.accessible(actor, Permissions.PLATFORM_ROLES_MANAGE);
		if (scopes.platform()) {
			return true;
		}
		if (scopes.isEmpty()) {
			return false;
		}
		return this.jdbc.sql("""
				with scoped as (
				  select id, organization_id from schools
				  where country_code in (:countries) or organization_id in (:orgs) or id in (:schools))
				select exists (
				  select 1 from role_assignments ra
				  where ra.user_id = :u and ra.status = 'ACTIVE'
				    and (ra.school_id in (select id from scoped)
				         or ra.organization_id in (:orgs)
				         or ra.organization_id in (select organization_id from scoped where organization_id is not null)
				         or ra.country_code in (:countries)))
				  or exists (select 1 from school_staff m where m.user_id = :u and m.school_id in (select id from scoped))
				  or exists (select 1 from school_students m where m.student_id = :u and m.school_id in (select id from scoped))""")
			.param("u", userId)
			.param("countries", scopes.countryCodes().isEmpty() ? List.of("--") : List.copyOf(scopes.countryCodes()))
			.param("orgs", scopes.organizationIds().isEmpty() ? List.of(NO_ID) : List.copyOf(scopes.organizationIds()))
			.param("schools", scopes.schoolIds().isEmpty() ? List.of(NO_ID) : List.copyOf(scopes.schoolIds()))
			.query(Boolean.class)
			.single();
	}

	private static boolean notBlank(String value) {
		return value != null && !value.isBlank();
	}

	public record Provision(String phone, String email, String country, String givenName, String familyName,
			String displayName, String preferredLanguageCode) {
	}

	public record UserMatch(UUID id, String displayName, String maskedDestination, String status) {
	}

}
