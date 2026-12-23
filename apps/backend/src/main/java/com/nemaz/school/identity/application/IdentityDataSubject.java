package com.nemaz.school.identity.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.IdentityVerification;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The identity module's data-subject hook (M21a) and the identity facts a request needs.
 * <p>
 * <b>Export:</b> the account's profile and contact details, its sign-in methods (never a password hash, token, code or its hash)
 * and its sessions (method, times, device and address). <b>Erasure</b> runs last: all sessions end at once (and their tokens are
 * deny-listed), sessions, one-time codes, the password and linked sign-ins are deleted, and the {@code users} row, which every
 * module refers to, is kept with no name, contact detail, birth date, gender, preference or avatar, DEACTIVATED and marked
 * {@code deleted_at}. An account that still holds an ACTIVE administrative role is not anonymized (ACTIVE_ROLE): its roles must
 * be revoked first, so that erasing a person never removes the last administrator of a school or of the platform.
 */
@Component
class IdentityDataSubject implements PersonalDataHook, IdentityVerification {

	/** The neutral value of the required name columns of an erased account (not a word of any language). */
	static final String ERASED_NAME = "—";

	private final JdbcClient jdbc;

	private final TokenService tokens;

	private final UserSnapshotCache snapshots;

	private final RoleAssignments roles;

	private final MediaService media;

	private final Clock clock;

	IdentityDataSubject(JdbcClient jdbc, TokenService tokens, UserSnapshotCache snapshots, RoleAssignments roles,
			MediaService media, Clock clock) {
		this.jdbc = jdbc;
		this.tokens = tokens;
		this.snapshots = snapshots;
		this.roles = roles;
		this.media = media;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "identity";
	}

	@Override
	public int order() {
		return Integer.MAX_VALUE;
	}

	// --- IdentityVerification ------------------------------------------------------------------------------------------------

	@Override
	public Optional<Instant> signedInAt(UUID userId, UUID sessionFamilyId) {
		if (userId == null || sessionFamilyId == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("""
				select min(created_at) from auth_sessions where token_family_id = :family and user_id = :user
				having bool_or(revoked_at is null)""")
			.param("family", sessionFamilyId)
			.param("user", userId)
			.query((rs, i) -> rs.getTimestamp(1))
			.optional()
			.map(Timestamp::toInstant);
	}

	@Override
	public boolean isManagedAccount(UUID userId) {
		return this.jdbc.sql("select account_type = 'MANAGED' from users where id = :id")
			.param("id", userId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	@Override
	public boolean isLiveAccount(UUID userId) {
		return this.jdbc.sql("select exists (select 1 from users where id = :id and deleted_at is null)")
			.param("id", userId)
			.query(Boolean.class)
			.single();
	}

	// --- PersonalDataHook ----------------------------------------------------------------------------------------------------

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> profile = this.jdbc.sql("""
				select account_type, email::text as email, phone_e164, username::text as username, given_name, middle_name, family_name,
				       display_name, date_of_birth, gender, home_country_code, preferred_language_code, locale, timezone,
				       calendar_preference, avatar_media_id, status, created_at, last_login_at
				from users where id = :id and deleted_at is null""")
			.param("id", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				put(row, "accountType", rs.getString("account_type"));
				put(row, "givenName", rs.getString("given_name"));
				put(row, "middleName", rs.getString("middle_name"));
				put(row, "familyName", rs.getString("family_name"));
				put(row, "displayName", rs.getString("display_name"));
				put(row, "email", rs.getString("email"));
				put(row, "phone", rs.getString("phone_e164"));
				put(row, "username", rs.getString("username"));
				put(row, "dateOfBirth", (rs.getDate("date_of_birth") != null) ? rs.getDate("date_of_birth").toLocalDate().toString() : null);
				put(row, "gender", rs.getString("gender"));
				put(row, "homeCountryCode", rs.getString("home_country_code"));
				put(row, "preferredLanguageCode", rs.getString("preferred_language_code"));
				put(row, "locale", rs.getString("locale"));
				put(row, "timezone", rs.getString("timezone"));
				put(row, "calendarPreference", rs.getString("calendar_preference"));
				put(row, "avatarMediaId", (rs.getObject("avatar_media_id") != null) ? rs.getObject("avatar_media_id").toString() : null);
				put(row, "status", rs.getString("status"));
				put(row, "createdAt", rs.getTimestamp("created_at").toInstant().toString());
				put(row, "lastLoginAt", (rs.getTimestamp("last_login_at") != null) ? rs.getTimestamp("last_login_at").toInstant().toString() : null);
				return row;
			})
			.optional()
			.orElse(null);
		if (profile == null) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("profile", profile);
		Map<String, Object> signIn = new LinkedHashMap<>();
		this.jdbc.sql("select changed_at from password_credentials where user_id = :id")
			.param("id", subject.userId())
			.query((rs, i) -> rs.getTimestamp(1).toInstant().toString())
			.optional()
			.ifPresentOrElse((changed) -> {
				signIn.put("password", true);
				signIn.put("passwordChangedAt", changed);
			}, () -> signIn.put("password", false));
		signIn.put("linkedSignIns", this.jdbc.sql("select provider from federated_identities where user_id = :id order by created_at")
			.param("id", subject.userId())
			.query(String.class)
			.list());
		// u51: whether a second factor is on and since when, how many recovery codes are left, how many devices are known (never the
		// secret, a code or a device hash)
		this.jdbc.sql("select status, confirmed_at from user_mfa_factors where user_id = :id")
			.param("id", subject.userId())
			.query((rs, i) -> {
				signIn.put("secondFactor", rs.getString("status"));
				put(signIn, "secondFactorSince", instant(rs.getTimestamp("confirmed_at")));
				return true;
			})
			.optional();
		signIn.put("recoveryCodesLeft", this.jdbc.sql("select count(*) from user_mfa_recovery_codes where user_id = :id and used_at is null")
			.param("id", subject.userId())
			.query(Integer.class)
			.single());
		signIn.put("knownDevices", this.jdbc.sql("select count(*) from user_devices where user_id = :id")
			.param("id", subject.userId())
			.query(Integer.class)
			.single());
		data.put("signIn", signIn);
		List<Map<String, Object>> sessions = this.jdbc.sql("""
				select auth_method, min(created_at) as started, max(last_seen_at) as last_seen, max(expires_at) as expires,
				       max(revoked_at) filter (where revoked_reason <> 'ROTATED') as ended,
				       (array_agg(user_agent order by created_at desc))[1] as user_agent, (array_agg(host(ip) order by created_at desc))[1] as ip
				from auth_sessions where user_id = :id group by token_family_id, auth_method order by started desc limit 200""")
			.param("id", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				put(row, "method", rs.getString("auth_method"));
				put(row, "startedAt", instant(rs.getTimestamp("started")));
				put(row, "lastSeenAt", instant(rs.getTimestamp("last_seen")));
				put(row, "expiresAt", instant(rs.getTimestamp("expires")));
				put(row, "endedAt", instant(rs.getTimestamp("ended")));
				put(row, "device", rs.getString("user_agent"));
				put(row, "address", rs.getString("ip"));
				return row;
			})
			.list();
		data.put("sessions", sessions);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		record Account(String phone, String email, UUID avatar, boolean erased) {
		}
		Account account = this.jdbc.sql("""
				select phone_e164, email::text as email, avatar_media_id, deleted_at is not null and phone_e164 is null and email is null
				         and given_name = :erased as erased
				from users where id = :id for no key update""")
			.param("id", id)
			.param("erased", ERASED_NAME)
			.query((rs, i) -> new Account(rs.getString("phone_e164"), rs.getString("email"), rs.getObject("avatar_media_id", UUID.class),
					rs.getBoolean("erased")))
			.optional()
			.orElse(null);
		if (account == null) {
			return ErasureResult.nothingHeld();
		}
		if (!this.roles.activeGrants(id).isEmpty()) {
			return ErasureResult.retained(Set.of(RetainedReason.ACTIVE_ROLE));
		}
		Instant now = this.clock.instant();
		this.tokens.revokeAll(id, null, "USER_INACTIVE");
		this.jdbc.sql("delete from auth_sessions where user_id = :id").param("id", id).update();
		this.jdbc.sql("delete from otp_challenges where user_id = :id or destination = cast(:phone as text) or destination = lower(cast(:email as text))")
			.param("id", id)
			.param("phone", account.phone())
			.param("email", account.email())
			.update();
		this.jdbc.sql("delete from password_credentials where user_id = :id").param("id", id).update();
		this.jdbc.sql("delete from federated_identities where user_id = :id").param("id", id).update();
		// u51 second factor: the sealed secret, the recovery-code hashes, live challenges, session proofs and device hashes
		this.jdbc.sql("delete from user_mfa_recovery_codes where user_id = :id").param("id", id).update();
		this.jdbc.sql("delete from user_mfa_factors where user_id = :id").param("id", id).update();
		this.jdbc.sql("delete from mfa_challenges where user_id = :id").param("id", id).update();
		this.jdbc.sql("delete from auth_session_mfa where user_id = :id").param("id", id).update();
		this.jdbc.sql("delete from user_devices where user_id = :id").param("id", id).update();
		this.jdbc.sql("""
				update users set email = null, email_verified_at = null, phone_e164 = null, phone_verified_at = null, username = null,
				  given_name = :erased, middle_name = null, family_name = null, display_name = :erased, date_of_birth = null, gender = null,
				  home_country_code = null, preferred_language_code = null, locale = null, timezone = null, calendar_preference = null,
				  avatar_media_id = null, status = 'DEACTIVATED', last_login_at = null, deleted_at = coalesce(deleted_at, :now),
				  updated_at = :now, version = version + 1
				where id = :id""")
			.param("erased", ERASED_NAME)
			.param("now", Timestamp.from(now))
			.param("id", id)
			.update();
		if (account.avatar() != null) {
			this.media.discard(account.avatar());
		}
		this.snapshots.evictAfterCommit(id);
		return account.erased() ? ErasureResult.nothingHeld() : ErasureResult.erased();
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

	private static String instant(Timestamp ts) {
		return (ts != null) ? ts.toInstant().toString() : null;
	}

}
