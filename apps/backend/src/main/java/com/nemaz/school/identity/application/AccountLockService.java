package com.nemaz.school.identity.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.ScopeLevel;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.identity.AccountLocks;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Platform locks of accounts (M13d, docs/Safeguarding_Rules.md S7.1): the one place that turns an account LOCKED or ACTIVE again,
 * for the platform endpoints and for moderation cases ({@link AccountLocks}).
 * <ul>
 * <li>The account row is locked ({@code for no key update}) before it is judged, so two concurrent locks cannot both succeed.
 * The last ACTIVE platform administrator is never locked (409 {@code user.last_platform_admin}, audited DENIED); locks of
 * administrators are serialized by a transaction-scoped advisory lock taken before the row lock.</li>
 * <li>Nobody locks themself (409 {@code user.cannot_lock_self}); only a PLATFORM_ADMIN acts on "platform staff" (an ACTIVE role
 * at PLATFORM or COUNTRY scope, {@link RoleAssignments#platformStaffRoles}), everybody else gets 403
 * {@code user.lock_not_allowed}; a LOCKED account is not locked again (409 {@code user.already_locked}), a not LOCKED one not
 * unlocked (409 {@code user.not_locked}); DEACTIVATED, deleted, PENDING and SUSPENDED accounts are neither (409
 * {@code user.not_lockable}).</li>
 * <li>A lock revokes every session through the token service (access tokens deny-listed, {@code SessionsRevoked} closes the
 * sockets and push devices) and evicts the cached account snapshot; an unlock only evicts it (the person signs in again).</li>
 * <li>The note (plain text, at most 500 characters) is stored ONLY in {@code account_lock_actions}: never in the audit row,
 * an event or a log. The audit row carries the action, the reason code and the source.</li>
 * </ul>
 */
@Service
public class AccountLockService implements AccountLocks {

	static final int MAX_NOTE = 500;

	private final JdbcClient jdbc;

	private final TokenService tokens;

	private final UserSnapshotCache snapshots;

	private final RoleAssignments roles;

	private final AuditLog audit;

	private final Clock clock;

	/** Writes the DENIED audit row of a refused lock in its own transaction (the caller's rolls back with the refusal). */
	private final TransactionTemplate independent;

	/**
	 * Key of the transaction-scoped advisory lock that serializes every lock of a platform administrator, so that two
	 * administrators locking each other at the same time cannot both succeed.
	 */
	static final long LAST_ADMIN_LOCK_KEY = 0x13D0A01A57L;

	AccountLockService(JdbcClient jdbc, TokenService tokens, UserSnapshotCache snapshots, RoleAssignments roles,
			AuditLog audit, Clock clock, PlatformTransactionManager transactions) {
		this.independent = new TransactionTemplate(transactions);
		this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.jdbc = jdbc;
		this.tokens = tokens;
		this.snapshots = snapshots;
		this.roles = roles;
		this.audit = audit;
		this.clock = clock;
	}

	/** The reasons a platform lock or unlock may give (a case decision records {@code MODERATION_CASE} itself). */
	public enum LockReason {

		SAFEGUARDING, ABUSE, COMPROMISED, SCHOOL_REQUEST, LEGAL, OTHER

	}

	/** Every reason code of the history: the platform reasons plus {@code MODERATION_CASE}. */
	public enum LockReasonCode {

		SAFEGUARDING, ABUSE, COMPROMISED, SCHOOL_REQUEST, LEGAL, OTHER, MODERATION_CASE

	}

	public enum LockAction {

		LOCK, UNLOCK

	}

	public record LockState(UUID userId, String status) {
	}

	/** One entry of an account's lock history. {@code note} is the staff member's plain text (never audited). */
	public record LockHistoryEntry(UUID id, LockAction action, LockReasonCode reasonCode, String note, UUID actorId,
			String actorDisplayName, UUID moderationCaseId, Instant occurredAt) {

		@Override
		public String toString() {
			return "LockHistoryEntry[id=" + this.id + ", action=" + this.action + ", reasonCode=" + this.reasonCode + "]";
		}

	}

	// --- platform endpoints --------------------------------------------------------------------------------------------

	@Transactional
	public LockState lock(CurrentUser actor, UUID userId, LockReason reason, String rawNote) {
		if (reason == null) {
			throw ApiException.badRequest("user.lock_reason_required");
		}
		String note = note(rawNote);
		Account account = lockRow(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		if (actor.userId().equals(userId)) {
			throw ApiException.conflict("user.cannot_lock_self");
		}
		requireMayActOn(actor, userId);
		if (account.gone()) {
			throw ApiException.conflict("user.not_lockable");
		}
		if ("LOCKED".equals(account.status())) {
			throw ApiException.conflict("user.already_locked");
		}
		if (!"ACTIVE".equals(account.status())) {
			throw ApiException.conflict("user.not_lockable");
		}
		requireNotLastPlatformAdmin(userId, reason.name(), "PLATFORM", null);
		applyLock(userId);
		record(userId, actor.userId(), LockAction.LOCK, reason.name(), note, null);
		this.audit.record(AuditEntry.of("user.lock", AuditOutcome.SUCCESS)
			.target("user", userId)
			.metadata("reasonCode", reason.name())
			.metadata("source", "PLATFORM"));
		return new LockState(userId, "LOCKED");
	}

	@Transactional
	public LockState unlock(CurrentUser actor, UUID userId, LockReason reason, String rawNote) {
		if (reason == null) {
			throw ApiException.badRequest("user.lock_reason_required");
		}
		String note = note(rawNote);
		Account account = lockRow(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		if (actor.userId().equals(userId)) {
			throw ApiException.conflict("user.cannot_lock_self");
		}
		requireMayActOn(actor, userId);
		if (account.gone()) {
			throw ApiException.conflict("user.not_lockable");
		}
		if (!"LOCKED".equals(account.status())) {
			throw ApiException.conflict("user.not_locked");
		}
		applyUnlock(userId);
		record(userId, actor.userId(), LockAction.UNLOCK, reason.name(), note, null);
		this.audit.record(AuditEntry.of("user.unlock", AuditOutcome.SUCCESS)
			.target("user", userId)
			.metadata("reasonCode", reason.name())
			.metadata("source", "PLATFORM"));
		return new LockState(userId, "ACTIVE");
	}

	/** The account's lock and unlock actions, newest first (keyset on occurred_at, id). 404 for an unknown account. */
	@Transactional(readOnly = true)
	public CursorPage<LockHistoryEntry> history(UUID userId, String cursor, Integer limit) {
		boolean exists = this.jdbc.sql("select exists (select 1 from users where id = :id)")
			.param("id", userId)
			.query(Boolean.class)
			.single();
		if (!exists) {
			throw ApiException.notFound("user.not_found");
		}
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("""
				select a.id, a.action, a.reason_code, a.note, a.actor_id, u.display_name as actor_name, a.moderation_case_id,
				       a.occurred_at
				from account_lock_actions a join users u on u.id = a.actor_id
				where a.user_id = :user""");
		JdbcClient.StatementSpec spec;
		Timestamp at = null;
		UUID after = null;
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Timestamp.from(Instant.parse(parts.get(0)));
				after = UUID.fromString(parts.get(1));
			}
			catch (DateTimeParseException | IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			sql.append(" and (a.occurred_at, a.id) < (:at, :after)");
		}
		sql.append(" order by a.occurred_at desc, a.id desc limit :limit");
		spec = this.jdbc.sql(sql.toString()).param("user", userId).param("limit", size + 1);
		if (cursor != null) {
			spec = spec.param("at", at).param("after", after);
		}
		List<LockHistoryEntry> rows = spec.query((rs, i) -> new LockHistoryEntry(rs.getObject("id", UUID.class),
				LockAction.valueOf(rs.getString("action")), LockReasonCode.valueOf(rs.getString("reason_code")),
				rs.getString("note"), rs.getObject("actor_id", UUID.class), rs.getString("actor_name"),
				rs.getObject("moderation_case_id", UUID.class), rs.getTimestamp("occurred_at").toInstant()))
			.list();
		return CursorPage.fromOverfetch(rows, size,
				(row) -> Cursors.encode(row.occurredAt().toString(), row.id().toString()));
	}

	// --- moderation cases (AccountLocks) -------------------------------------------------------------------------------

	@Override
	@Transactional
	public Result lockForCase(CurrentUser actor, UUID userId, UUID caseId) {
		Account account = lockRow(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		requireMayActOn(actor, userId);
		if (actor.userId().equals(userId) || account.gone()) {
			return Result.NOT_APPLICABLE;
		}
		if ("LOCKED".equals(account.status())) {
			return Result.UNCHANGED;
		}
		if (!"ACTIVE".equals(account.status())) {
			return Result.NOT_APPLICABLE;
		}
		requireNotLastPlatformAdmin(userId, LockReasonCode.MODERATION_CASE.name(), "MODERATION_CASE", caseId);
		applyLock(userId);
		record(userId, actor.userId(), LockAction.LOCK, LockReasonCode.MODERATION_CASE.name(), null, caseId);
		this.audit.record(AuditEntry.of("user.lock", AuditOutcome.SUCCESS)
			.target("user", userId)
			.metadata("reasonCode", LockReasonCode.MODERATION_CASE.name())
			.metadata("source", "MODERATION_CASE")
			.metadata("caseId", caseId.toString()));
		return Result.CHANGED;
	}

	@Override
	@Transactional
	public Result unlockForCase(CurrentUser actor, UUID userId, UUID caseId) {
		Account account = lockRow(userId).orElseThrow(() -> ApiException.notFound("user.not_found"));
		requireMayActOn(actor, userId);
		if (account.gone()) {
			return Result.NOT_APPLICABLE;
		}
		if (!"LOCKED".equals(account.status())) {
			return Result.UNCHANGED;
		}
		applyUnlock(userId);
		record(userId, actor.userId(), LockAction.UNLOCK, LockReasonCode.MODERATION_CASE.name(), null, caseId);
		this.audit.record(AuditEntry.of("user.unlock", AuditOutcome.SUCCESS)
			.target("user", userId)
			.metadata("reasonCode", LockReasonCode.MODERATION_CASE.name())
			.metadata("source", "MODERATION_CASE")
			.metadata("caseId", caseId.toString()));
		return Result.CHANGED;
	}

	// --- shared ----------------------------------------------------------------------------------------------------------

	/** True when the actor holds PLATFORM_ADMIN at platform scope (from the request's grants). */
	static boolean isPlatformAdmin(CurrentUser actor) {
		return actor.grants()
			.stream()
			.anyMatch((g) -> RoleCodes.PLATFORM_ADMIN.equals(g.roleCode()) && g.scope().level() == ScopeLevel.PLATFORM);
	}

	/**
	 * A lock never leaves the platform without an administrator: when the target holds an ACTIVE PLATFORM_ADMIN role and no
	 * other ACTIVE, not deleted account holds one, the lock is refused with 409 {@code user.last_platform_admin} and a DENIED
	 * audit row (written in its own transaction, since the caller's rolls back with the refusal). Decided under a
	 * transaction-scoped advisory lock that every lock of a platform administrator takes after the target's row lock, so such
	 * locks are serialized and the count reads the committed state of the others.
	 */
	private void requireNotLastPlatformAdmin(UUID userId, String reasonCode, String source, UUID caseId) {
		boolean admin = this.jdbc.sql("""
				select exists (select 1 from role_assignments where user_id = :u and role_code = 'PLATFORM_ADMIN'
				               and scope_type = 'PLATFORM' and status = 'ACTIVE')""")
			.param("u", userId)
			.query(Boolean.class)
			.single();
		if (!admin) {
			return;
		}
		serializeAdminLocks(); // already held since lockRow: re-entrant within the transaction
		long others = this.jdbc.sql("""
				select count(distinct ra.user_id) from role_assignments ra join users u on u.id = ra.user_id
				where ra.role_code = 'PLATFORM_ADMIN' and ra.scope_type = 'PLATFORM' and ra.status = 'ACTIVE'
				  and u.status = 'ACTIVE' and u.deleted_at is null and ra.user_id <> :u""")
			.param("u", userId)
			.query(Long.class)
			.single();
		if (others > 0) {
			return;
		}
		this.independent.executeWithoutResult((status) -> {
			AuditEntry entry = AuditEntry.of("user.lock", AuditOutcome.DENIED)
				.target("user", userId)
				.metadata("reasonCode", reasonCode)
				.metadata("source", source)
				.metadata("refusal", "user.last_platform_admin");
			if (caseId != null) {
				entry.metadata("caseId", caseId.toString());
			}
			this.audit.record(entry);
		});
		throw ApiException.conflict("user.last_platform_admin");
	}

	private void serializeAdminLocks() {
		this.jdbc.sql("select 1 from (select pg_advisory_xact_lock(:key)) as locked")
			.param("key", LAST_ADMIN_LOCK_KEY)
			.query(Integer.class)
			.single();
	}

	private void requireMayActOn(CurrentUser actor, UUID userId) {
		if (!this.roles.platformStaffRoles(userId).isEmpty() && !isPlatformAdmin(actor)) {
			throw ApiException.forbidden("user.lock_not_allowed");
		}
	}

	/**
	 * Locks the account row. When the account holds an ACTIVE PLATFORM_ADMIN assignment, the advisory lock of
	 * {@link #requireNotLastPlatformAdmin} is taken FIRST, so concurrent changes of administrators queue on it before any row
	 * lock (no lock-order deadlock). {@code for no key update} keeps foreign-key checks of other transactions (an actor id in
	 * {@code account_lock_actions}) from waiting on the row.
	 */
	private java.util.Optional<Account> lockRow(UUID userId) {
		boolean admin = this.jdbc.sql("""
				select exists (select 1 from role_assignments where user_id = :u and role_code = 'PLATFORM_ADMIN'
				               and scope_type = 'PLATFORM' and status = 'ACTIVE')""")
			.param("u", userId)
			.query(Boolean.class)
			.single();
		if (admin) {
			serializeAdminLocks();
		}
		return this.jdbc.sql("select status, deleted_at is not null as deleted from users where id = :id for no key update")
			.param("id", userId)
			.query((rs, i) -> new Account(rs.getString("status"), rs.getBoolean("deleted")))
			.optional();
	}

	private void applyLock(UUID userId) {
		int changed = this.jdbc.sql("""
				update users set status = 'LOCKED', updated_at = :now, version = version + 1
				where id = :id and status = 'ACTIVE' and deleted_at is null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", userId)
			.update();
		if (changed != 1) {
			throw ApiException.conflict("user.not_lockable");
		}
		this.snapshots.evictAfterCommit(userId);
		this.tokens.revokeAll(userId, null, "USER_INACTIVE");
	}

	private void applyUnlock(UUID userId) {
		int changed = this.jdbc.sql("""
				update users set status = 'ACTIVE', updated_at = :now, version = version + 1
				where id = :id and status = 'LOCKED' and deleted_at is null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", userId)
			.update();
		if (changed != 1) {
			throw ApiException.conflict("user.not_locked");
		}
		this.snapshots.evictAfterCommit(userId);
	}

	private void record(UUID userId, UUID actorId, LockAction action, String reasonCode, String note, UUID caseId) {
		this.jdbc.sql("""
				insert into account_lock_actions (id, user_id, actor_id, action, reason_code, note, moderation_case_id, occurred_at)
				values (:id, :user, :actor, :action, :reason, :note, :case, :at)""")
			.param("id", Ids.newId())
			.param("user", userId)
			.param("actor", actorId)
			.param("action", action.name())
			.param("reason", reasonCode)
			.param("note", note)
			.param("case", caseId)
			.param("at", Timestamp.from(this.clock.instant()))
			.update();
	}

	private static String note(String raw) {
		if (raw == null) {
			return null;
		}
		String clean = PlainText.clean(raw);
		if (clean.isEmpty()) {
			return null;
		}
		if (PlainText.length(clean) > MAX_NOTE) {
			throw ApiException.badRequest("user.lock_note_too_long", MAX_NOTE);
		}
		return clean;
	}

	private record Account(String status, boolean deleted) {

		boolean gone() {
			return this.deleted || "DEACTIVATED".equals(this.status);
		}

	}

}
