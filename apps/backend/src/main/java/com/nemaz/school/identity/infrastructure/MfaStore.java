package com.nemaz.school.identity.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The second factor's tables (U-51): {@code user_mfa_factors}, {@code user_mfa_recovery_codes}, {@code mfa_challenges},
 * {@code auth_session_mfa} and {@code user_devices}. Only sealed secrets and hashes are stored; instants come from the application
 * clock. Callers run inside a transaction.
 */
@Component
public class MfaStore {

	private final JdbcTemplate jdbc;

	MfaStore(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	// ---- factors

	public Optional<Factor> findFactor(UUID userId) {
		return this.jdbc.query("""
				select user_id, status, secret_envelope, last_used_step, created_at, confirmed_at
				from user_mfa_factors where user_id = ?""", (rs, i) -> factor(rs), userId).stream().findFirst();
	}

	/** The factor row, locked: two codes of one account are checked one after the other (replay of a step). */
	public Optional<Factor> lockFactor(UUID userId) {
		return this.jdbc.query("""
				select user_id, status, secret_envelope, last_used_step, created_at, confirmed_at
				from user_mfa_factors where user_id = ? for update""", (rs, i) -> factor(rs), userId).stream().findFirst();
	}

	public boolean hasActiveFactor(UUID userId) {
		Boolean active = this.jdbc.queryForObject(
				"select exists (select 1 from user_mfa_factors where user_id = ? and status = 'ACTIVE')", Boolean.class, userId);
		return Boolean.TRUE.equals(active);
	}

	/** Stores a new PENDING secret (replacing an earlier pending one); returns false when the account already has an ACTIVE factor. */
	public boolean savePending(UUID userId, String envelope, Instant now) {
		return this.jdbc.update("""
				insert into user_mfa_factors (user_id, kind, status, secret_envelope, created_at, updated_at)
				values (?, 'TOTP', 'PENDING', ?, ?, ?)
				on conflict (user_id) do update
				  set secret_envelope = excluded.secret_envelope, created_at = excluded.created_at, updated_at = excluded.updated_at,
				      last_used_step = null
				  where user_mfa_factors.status = 'PENDING'""", userId, envelope, Timestamp.from(now), Timestamp.from(now)) > 0;
	}

	public void activate(UUID userId, long step, Instant now) {
		this.jdbc.update("""
				update user_mfa_factors set status = 'ACTIVE', confirmed_at = ?, last_used_step = ?, updated_at = ?
				where user_id = ? and status = 'PENDING'""", Timestamp.from(now), step, Timestamp.from(now), userId);
	}

	public void recordStep(UUID userId, long step, Instant now) {
		this.jdbc.update("update user_mfa_factors set last_used_step = ?, updated_at = ? where user_id = ?", step,
				Timestamp.from(now), userId);
	}

	/** Removes the factor and every recovery code; returns whether there was a factor. */
	public boolean deleteFactor(UUID userId) {
		this.jdbc.update("delete from user_mfa_recovery_codes where user_id = ?", userId);
		return this.jdbc.update("delete from user_mfa_factors where user_id = ?", userId) > 0;
	}

	// ---- recovery codes

	/** Replaces the account's recovery codes with {@code hashes} (the old set stops working). */
	public void replaceRecoveryCodes(UUID userId, List<UUID> ids, List<String> hashes, Instant now) {
		this.jdbc.update("delete from user_mfa_recovery_codes where user_id = ?", userId);
		for (int i = 0; i < hashes.size(); i++) {
			this.jdbc.update("insert into user_mfa_recovery_codes (id, user_id, code_hash, created_at) values (?, ?, ?, ?)", ids.get(i),
					userId, hashes.get(i), Timestamp.from(now));
		}
	}

	/** Marks an unused code of the account as used; true when it was one. */
	public boolean useRecoveryCode(UUID userId, String hash, Instant now) {
		return this.jdbc.update("""
				update user_mfa_recovery_codes set used_at = ?
				where user_id = ? and code_hash = ? and used_at is null""", Timestamp.from(now), userId, hash) > 0;
	}

	public int unusedRecoveryCodes(UUID userId) {
		Integer n = this.jdbc.queryForObject(
				"select count(*) from user_mfa_recovery_codes where user_id = ? and used_at is null", Integer.class, userId);
		return (n != null) ? n : 0;
	}

	// ---- sign-in challenges

	public void insertChallenge(UUID id, UUID userId, String tokenHash, String authMethod, Instant expiresAt, Instant now) {
		this.jdbc.update("""
				insert into mfa_challenges (id, user_id, token_hash, auth_method, expires_at, created_at)
				values (?, ?, ?, ?, ?, ?)""", id, userId, tokenHash, authMethod, Timestamp.from(expiresAt), Timestamp.from(now));
	}

	public Optional<Challenge> lockChallenge(String tokenHash) {
		return this.jdbc.query("""
				select id, user_id, auth_method, attempts, expires_at, consumed_at
				from mfa_challenges where token_hash = ? for update""", (rs, i) -> challenge(rs), tokenHash).stream().findFirst();
	}

	public void recordChallengeAttempt(UUID id) {
		this.jdbc.update("update mfa_challenges set attempts = attempts + 1 where id = ?", id);
	}

	public void consumeChallenge(UUID id, Instant now) {
		this.jdbc.update("update mfa_challenges set consumed_at = ? where id = ? and consumed_at is null", Timestamp.from(now), id);
	}

	/** Ends the account's live challenges (a new one replaces them). */
	public void endLiveChallenges(UUID userId, Instant now) {
		this.jdbc.update("update mfa_challenges set consumed_at = ? where user_id = ? and consumed_at is null", Timestamp.from(now),
				userId);
	}

	public int purgeChallengesBefore(Instant cutoff) {
		return this.jdbc.update("delete from mfa_challenges where expires_at < ?", Timestamp.from(cutoff));
	}

	// ---- proof of the second factor per session family

	public void markVerified(UUID familyId, UUID userId, Instant now) {
		this.jdbc.update("""
				insert into auth_session_mfa (token_family_id, user_id, verified_at) values (?, ?, ?)
				on conflict (token_family_id) do update set verified_at = excluded.verified_at
				  where auth_session_mfa.user_id = excluded.user_id""", familyId, userId, Timestamp.from(now));
	}

	/** When the session family last proved the second factor; empty when never. */
	public Optional<Instant> verifiedAt(UUID familyId, UUID userId) {
		return this.jdbc.query("select verified_at from auth_session_mfa where token_family_id = ? and user_id = ?",
				(rs, i) -> rs.getTimestamp(1).toInstant(), familyId, userId).stream().findFirst();
	}

	/** Forgets every proof of the account (its factor was switched off or reset). */
	public void forgetVerifications(UUID userId) {
		this.jdbc.update("delete from auth_session_mfa where user_id = ?", userId);
	}

	/** Proofs of session families that no longer have any session row. */
	public int purgeOrphanVerifications() {
		return this.jdbc.update("""
				delete from auth_session_mfa m
				where not exists (select 1 from auth_sessions s where s.token_family_id = m.token_family_id)""");
	}

	// ---- devices

	/** Records a sign-in on the device; true when the account had not used that device before. */
	public boolean touchDevice(UUID userId, String deviceHash, Instant now) {
		Boolean inserted = this.jdbc.queryForObject("""
				insert into user_devices (user_id, device_hash, first_seen_at, last_seen_at) values (?, ?, ?, ?)
				on conflict (user_id, device_hash) do update set last_seen_at = excluded.last_seen_at
				returning (xmax = 0)""", Boolean.class, userId, deviceHash, Timestamp.from(now), Timestamp.from(now));
		return Boolean.TRUE.equals(inserted);
	}

	public int purgeDevicesUnseenSince(Instant cutoff) {
		return this.jdbc.update("delete from user_devices where last_seen_at < ?", Timestamp.from(cutoff));
	}

	private static Factor factor(ResultSet rs) throws SQLException {
		long step = rs.getLong("last_used_step");
		Long lastUsedStep = rs.wasNull() ? null : step;
		Timestamp confirmed = rs.getTimestamp("confirmed_at");
		return new Factor(rs.getObject("user_id", UUID.class), rs.getString("status"), rs.getString("secret_envelope"), lastUsedStep,
				rs.getTimestamp("created_at").toInstant(), (confirmed != null) ? confirmed.toInstant() : null);
	}

	private static Challenge challenge(ResultSet rs) throws SQLException {
		Timestamp consumed = rs.getTimestamp("consumed_at");
		return new Challenge(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("auth_method"),
				rs.getInt("attempts"), rs.getTimestamp("expires_at").toInstant(), (consumed != null) ? consumed.toInstant() : null);
	}

	/** A factor row; the envelope is sealed (never the secret). */
	public record Factor(UUID userId, String status, String secretEnvelope, Long lastUsedStep, Instant createdAt,
			Instant confirmedAt) {

		public boolean active() {
			return "ACTIVE".equals(this.status);
		}

		@Override
		public String toString() {
			return "Factor[userId=" + this.userId + ", status=" + this.status + "]";
		}

	}

	public record Challenge(UUID id, UUID userId, String authMethod, int attempts, Instant expiresAt, Instant consumedAt) {
	}

}
