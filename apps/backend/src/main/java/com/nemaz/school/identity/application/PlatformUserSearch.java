package com.nemaz.school.identity.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.system.RateLimiter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account search for platform staff (M13d, docs/Safeguarding_Rules.md S7.1): <b>exactly one</b> criterion, an exact match on a
 * normalized phone (read in {@code country}, else the platform default country), a lower-cased email or an id. No partial
 * match, no listing, no pagination. The answer is one masked summary or 404 {@code user.not_found} (deleted accounts are not
 * found). Rate limited per actor ({@code school.platform-admin.user-search-per-minute}, default 30; Redis down = 503, the
 * limit fails closed). Every search is audited ({@code user.search}) with the criterion KIND and the result, never the value;
 * a refused search (429) is audited DENIED. The audit row is kept when the answer is 404 (no rollback on ApiException).
 */
@Service
public class PlatformUserSearch {

	static final String RATE_CODE = "user.search_rate_limited";

	private final JdbcClient jdbc;

	private final PhoneInputs phones;

	private final RateLimiter limiter;

	private final RoleAssignments roles;

	private final AuditLog audit;

	private final int perMinute;

	PlatformUserSearch(JdbcClient jdbc, PhoneInputs phones, RateLimiter limiter, RoleAssignments roles, AuditLog audit,
			@Value("${school.platform-admin.user-search-per-minute:30}") int perMinute) {
		if (perMinute < 1 || perMinute > 120) {
			throw new IllegalStateException("school.platform-admin.user-search-per-minute must be between 1 and 120");
		}
		this.jdbc = jdbc;
		this.phones = phones;
		this.limiter = limiter;
		this.roles = roles;
		this.audit = audit;
		this.perMinute = perMinute;
	}

	public enum Criterion {

		PHONE, EMAIL, ID

	}

	/** A masked account summary: never the full phone or email. */
	public record UserSummary(UUID id, String displayName, String maskedPhone, String maskedEmail, String status,
			String accountType, Instant createdAt, List<String> platformRoles, boolean secondFactor) {
	}

	@Transactional(noRollbackFor = ApiException.class)
	public UserSummary search(CurrentUser actor, String phone, String email, String id, String country) {
		int given = (notBlank(phone) ? 1 : 0) + (notBlank(email) ? 1 : 0) + (notBlank(id) ? 1 : 0);
		if (given != 1) {
			throw ApiException.badRequest("user.search_one_criterion");
		}
		Criterion criterion = notBlank(phone) ? Criterion.PHONE : notBlank(email) ? Criterion.EMAIL : Criterion.ID;
		try {
			this.limiter.consume("platform-user-search-actor", actor.userId().toString(), this.perMinute,
					Duration.ofMinutes(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		}
		catch (ApiException ex) {
			this.audit.record(AuditEntry.of("user.search", AuditOutcome.DENIED).metadata("criterion", criterion.name()));
			throw ex;
		}
		String column;
		Object value;
		switch (criterion) {
			case PHONE -> {
				column = "phone_e164 = :value";
				value = this.phones.toE164(phone.trim(), blankToNull(country))
					.orElseThrow(() -> ApiException.badRequest("user.invalid_phone"));
			}
			case EMAIL -> {
				column = "email = cast(:value as citext)";
				value = Emails.normalize(email).orElseThrow(() -> ApiException.badRequest("user.invalid_email"));
			}
			default -> {
				column = "id = :value";
				try {
					value = UUID.fromString(id.trim());
				}
				catch (IllegalArgumentException ex) {
					throw ApiException.badRequest("user.invalid_id");
				}
			}
		}
		// the condition is one of three constants above, never input
		UserSummary found = this.jdbc.sql("""
				select id, display_name, phone_e164, email, status, account_type, created_at
				from users where deleted_at is null and %s""".formatted(column))
			.param("value", value)
			.query((rs, i) -> new UserSummary(rs.getObject("id", UUID.class), rs.getString("display_name"),
					Masking.phone(rs.getString("phone_e164")), Masking.email(rs.getString("email")), rs.getString("status"),
					rs.getString("account_type"), rs.getTimestamp("created_at").toInstant(), List.of(), false))
			.optional()
			.orElse(null);
		AuditEntry entry = AuditEntry.of("user.search", (found != null) ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE)
			.metadata("criterion", criterion.name())
			.metadata("result", (found != null) ? "FOUND" : "NOT_FOUND");
		if (found != null) {
			entry.target("user", found.id());
		}
		this.audit.record(entry);
		if (found == null) {
			throw ApiException.notFound("user.not_found");
		}
		return new UserSummary(found.id(), found.displayName(), found.maskedPhone(), found.maskedEmail(), found.status(),
				found.accountType(), found.createdAt(), this.roles.platformStaffRoles(found.id()), secondFactor(found.id()));
	}

	/** U-51: whether the account has a second factor (active or waiting for its first code): what a reset would remove. */
	private boolean secondFactor(UUID userId) {
		return Boolean.TRUE.equals(this.jdbc.sql("select exists (select 1 from user_mfa_factors where user_id = :id)")
			.param("id", userId)
			.query(Boolean.class)
			.single());
	}

	private static boolean notBlank(String value) {
		return value != null && !value.isBlank();
	}

	private static String blankToNull(String value) {
		return notBlank(value) ? value.trim() : null;
	}

}
