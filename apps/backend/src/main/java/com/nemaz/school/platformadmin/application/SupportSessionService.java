package com.nemaz.school.platformadmin.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.platformadmin.application.SupportModels.OpenRequest;
import com.nemaz.school.platformadmin.application.SupportModels.OversightRow;
import com.nemaz.school.platformadmin.application.SupportModels.SessionView;
import com.nemaz.school.platformadmin.application.SupportModels.SupportAccount;
import com.nemaz.school.platformadmin.application.SupportModels.SupportAccountView;
import com.nemaz.school.platformadmin.application.SupportModels.SupportReasonCode;
import com.nemaz.school.platformadmin.application.SupportModels.SupportSessionWindow;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Support sessions (M13d, docs/Safeguarding_Rules.md S7.4). Deny by default, fail closed:
 * <ul>
 * <li><b>Open</b>: a reason code and a reason of 10 to 500 characters (after {@link PlainText} cleaning); not on oneself, not on
 * platform staff (403 {@code support.target_not_allowed}, audited DENIED), not on an unknown or deleted account (404
 * {@code user.not_found}); rate limited per agent (Redis down = 503). The window is {@code school.support.session-minutes}
 * from now and never changes.</li>
 * <li><b>Read</b>: only the agent's own session while {@code closed_at} is null and {@code expires_at > now} (the injected
 * {@link Clock}); anything else is 404 {@code support.session_not_found}, audited DENIED with the session id only. The target
 * is checked again (deleted: 404; platform staff since the open: 403). Rate limited per agent. Each read is counted on the
 * session and audited ({@code support.account.read}).</li>
 * <li><b>Close</b>: the agent's own open session; anything else 404.</li>
 * </ul>
 * Audit rows hold ids and codes only: the reason text stays in {@code support_access_sessions}, listed to platform
 * administrators by {@link #oversight}.
 */
@Service
public class SupportSessionService {

	static final int MIN_REASON = 10;

	static final int MAX_REASON = 500;

	static final String RATE_CODE = "support.rate_limited";

	private final JdbcClient jdbc;

	private final SupportAccountQueries queries;

	private final RoleAssignments roles;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	private final SupportProperties properties;

	SupportSessionService(JdbcClient jdbc, SupportAccountQueries queries, RoleAssignments roles, RateLimiter limiter,
			AuditLog audit, Clock clock, SupportProperties properties) {
		this.jdbc = jdbc;
		this.queries = queries;
		this.roles = roles;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
		this.properties = properties;
	}

	@Transactional(noRollbackFor = ApiException.class)
	public SessionView open(CurrentUser agent, OpenRequest request) {
		if (request.reasonCode() == null) {
			throw ApiException.badRequest("support.reason_code_required");
		}
		String reason = PlainText.clean(request.reason());
		if (PlainText.length(reason) < MIN_REASON) {
			throw ApiException.badRequest("support.reason_required", MIN_REASON);
		}
		if (PlainText.length(reason) > MAX_REASON) {
			throw ApiException.badRequest("support.reason_too_long", MAX_REASON);
		}
		this.limiter.consume("support-open-agent", agent.userId().toString(), this.properties.opensPerHour(),
				Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		UUID target = request.userId();
		boolean exists = this.jdbc.sql("select exists (select 1 from users where id = :id and deleted_at is null)")
			.param("id", target)
			.query(Boolean.class)
			.single();
		if (!exists) {
			throw ApiException.notFound("user.not_found");
		}
		if (agent.userId().equals(target) || !this.roles.platformStaffRoles(target).isEmpty()) {
			this.audit.record(AuditEntry.of("support.session.opened", AuditOutcome.DENIED)
				.target("user", target)
				.metadata("reasonCode", request.reasonCode().name()));
			throw ApiException.forbidden("support.target_not_allowed");
		}
		Instant now = this.clock.instant();
		Instant expires = now.plus(Duration.ofMinutes(this.properties.sessionMinutes()));
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into support_access_sessions (id, agent_id, target_user_id, reason_code, reason, opened_at, expires_at)
				values (:id, :agent, :target, :code, :reason, :now, :expires)""")
			.param("id", id)
			.param("agent", agent.userId())
			.param("target", target)
			.param("code", request.reasonCode().name())
			.param("reason", reason)
			.param("now", Timestamp.from(now))
			.param("expires", Timestamp.from(expires))
			.update();
		this.audit.record(AuditEntry.of("support.session.opened", AuditOutcome.SUCCESS)
			.target("user", target)
			.metadata("sessionId", id.toString())
			.metadata("reasonCode", request.reasonCode().name()));
		return new SessionView(id, target, request.reasonCode(), now, expires);
	}

	@Transactional(noRollbackFor = ApiException.class)
	public SupportAccountView read(CurrentUser agent, UUID sessionId) {
		this.limiter.consume("support-read-agent", agent.userId().toString(), this.properties.readsPerHour(),
				Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Instant now = this.clock.instant();
		Open session = openSession(agent, sessionId, now).orElse(null);
		if (session == null) {
			this.audit.record(AuditEntry.of("support.account.read", AuditOutcome.DENIED)
				.metadata("sessionId", sessionId.toString()));
			throw ApiException.notFound("support.session_not_found");
		}
		boolean targetExists = this.jdbc.sql("select exists (select 1 from users where id = :id and deleted_at is null)")
			.param("id", session.target())
			.query(Boolean.class)
			.single();
		if (!targetExists) {
			throw ApiException.notFound("support.session_not_found");
		}
		if (!this.roles.platformStaffRoles(session.target()).isEmpty()) {
			this.audit.record(AuditEntry.of("support.account.read", AuditOutcome.DENIED)
				.target("user", session.target())
				.metadata("sessionId", sessionId.toString()));
			throw ApiException.forbidden("support.target_not_allowed");
		}
		this.jdbc.sql("update support_access_sessions set read_count = read_count + 1, last_read_at = :now where id = :id")
			.param("now", Timestamp.from(now))
			.param("id", sessionId)
			.update();
		this.audit.record(AuditEntry.of("support.account.read", AuditOutcome.SUCCESS)
			.target("user", session.target())
			.metadata("sessionId", sessionId.toString()));
		UUID target = session.target();
		SupportAccount account = this.queries.account(target);
		return new SupportAccountView(new SupportSessionWindow(sessionId, session.expiresAt()), account,
				this.queries.memberships(target), this.queries.otherRoles(target), this.queries.devices(target, now),
				this.queries.recentActivity(target, now), this.queries.deliveries(target),
				this.queries.lockState(target, account.status()));
	}

	@Transactional
	public void close(CurrentUser agent, UUID sessionId) {
		Instant now = this.clock.instant();
		Open session = openSession(agent, sessionId, now)
			.orElseThrow(() -> ApiException.notFound("support.session_not_found"));
		this.jdbc.sql("update support_access_sessions set closed_at = :now where id = :id and closed_at is null")
			.param("now", Timestamp.from(now))
			.param("id", sessionId)
			.update();
		this.audit.record(AuditEntry.of("support.session.closed", AuditOutcome.SUCCESS)
			.target("user", session.target())
			.metadata("sessionId", sessionId.toString()));
	}

	/** The caller's own sessions that are open now, newest first. */
	@Transactional(readOnly = true)
	public List<SessionView> mine(CurrentUser agent) {
		return this.jdbc.sql("""
				select id, target_user_id, reason_code, opened_at, expires_at from support_access_sessions
				where agent_id = :agent and closed_at is null and expires_at > :now
				order by opened_at desc, id desc limit 50""")
			.param("agent", agent.userId())
			.param("now", Timestamp.from(this.clock.instant()))
			.query((rs, i) -> new SessionView(rs.getObject("id", UUID.class), rs.getObject("target_user_id", UUID.class),
					SupportReasonCode.valueOf(rs.getString("reason_code")), rs.getTimestamp("opened_at").toInstant(),
					rs.getTimestamp("expires_at").toInstant()))
			.list();
	}

	/** Every session, newest first, for platform administrators (audit.read): reason text, state and read count. */
	@Transactional(readOnly = true)
	public CursorPage<OversightRow> oversight(UUID agentId, UUID targetUserId, Instant from, Instant to, String cursor,
			Integer limit) {
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("""
				select s.id, s.agent_id, u.display_name as agent_name, s.target_user_id, s.reason_code, s.reason, s.opened_at,
				       s.expires_at, s.closed_at, s.read_count, s.last_read_at
				from support_access_sessions s join users u on u.id = s.agent_id where true""");
		List<Object[]> params = new ArrayList<>();
		if (agentId != null) {
			sql.append(" and s.agent_id = :agent");
			params.add(new Object[] { "agent", agentId });
		}
		if (targetUserId != null) {
			sql.append(" and s.target_user_id = :target");
			params.add(new Object[] { "target", targetUserId });
		}
		if (from != null) {
			sql.append(" and s.opened_at >= :from");
			params.add(new Object[] { "from", Timestamp.from(from) });
		}
		if (to != null) {
			sql.append(" and s.opened_at < :to");
			params.add(new Object[] { "to", Timestamp.from(to) });
		}
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.add(new Object[] { "at", Timestamp.from(Instant.parse(parts.get(0))) });
				params.add(new Object[] { "after", UUID.fromString(parts.get(1)) });
			}
			catch (DateTimeParseException | IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			sql.append(" and (s.opened_at, s.id) < (:at, :after)");
		}
		sql.append(" order by s.opened_at desc, s.id desc limit :limit");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString()).param("limit", size + 1);
		for (Object[] param : params) {
			spec = spec.param((String) param[0], param[1]);
		}
		Instant now = this.clock.instant();
		List<OversightRow> rows = spec.query((rs, i) -> {
			Instant closed = (rs.getTimestamp("closed_at") != null) ? rs.getTimestamp("closed_at").toInstant() : null;
			Instant expires = rs.getTimestamp("expires_at").toInstant();
			String state = (closed != null) ? "CLOSED" : expires.isAfter(now) ? "OPEN" : "EXPIRED";
			return new OversightRow(rs.getObject("id", UUID.class), rs.getObject("agent_id", UUID.class),
					rs.getString("agent_name"), rs.getObject("target_user_id", UUID.class),
					SupportReasonCode.valueOf(rs.getString("reason_code")), rs.getString("reason"),
					rs.getTimestamp("opened_at").toInstant(), expires, closed, state, rs.getInt("read_count"),
					(rs.getTimestamp("last_read_at") != null) ? rs.getTimestamp("last_read_at").toInstant() : null);
		}).list();
		return CursorPage.fromOverfetch(rows, size, (row) -> Cursors.encode(row.openedAt().toString(), row.id().toString()));
	}

	private java.util.Optional<Open> openSession(CurrentUser agent, UUID sessionId, Instant now) {
		return this.jdbc.sql("""
				select target_user_id, expires_at from support_access_sessions
				where id = :id and agent_id = :agent and closed_at is null and expires_at > :now for update""")
			.param("id", sessionId)
			.param("agent", agent.userId())
			.param("now", Timestamp.from(now))
			.query((rs, i) -> new Open(rs.getObject("target_user_id", UUID.class), rs.getTimestamp("expires_at").toInstant()))
			.optional();
	}

	private record Open(UUID target, Instant expiresAt) {
	}

}
