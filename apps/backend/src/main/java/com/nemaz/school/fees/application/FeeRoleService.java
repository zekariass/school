package com.nemaz.school.fees.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.fees.application.FeeModels.FeeRole;
import com.nemaz.school.fees.application.FeeModels.FeeRoleRequest;
import com.nemaz.school.fees.application.FeeModels.FeeRoleView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The staff screen's way to give the two finance roles (bursar and finance manager) to the school's own active staff, so that the
 * two-person rules have two real people. A school administrator holds {@code school.staff.manage} but not the permissions of these
 * roles, so the generic role endpoint (which needs every permission of the role) cannot hand them out: this endpoint checks the
 * school decision itself ({@code school.staff.manage}, the person is ACTIVE staff of the school, the school has the feature) and
 * assigns at the school's scope only, audited, like a safeguarding lead.
 */
@Service
@Transactional
public class FeeRoleService {

	private final FeeAccess access;

	private final RoleAssignments roles;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	FeeRoleService(FeeAccess access, RoleAssignments roles, JdbcClient jdbc, AuditLog audit) {
		this.access = access;
		this.roles = roles;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public List<FeeRoleView> list(CurrentUser user, UUID schoolId) {
		this.access.require(user, schoolId, Permissions.SCHOOL_STAFF_MANAGE);
		return holders(schoolId);
	}

	public List<FeeRoleView> assign(CurrentUser user, UUID schoolId, FeeRoleRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_STAFF_MANAGE);
		if (user.userId().equals(r.userId())) {
			// nobody gives themself a finance role: it would add the verify and void rights an administrator does not hold, and
			// the two-person rules need two people
			throw ApiException.forbidden("fee.role_self_assign");
		}
		boolean staff = this.jdbc.sql("select exists (select 1 from school_staff where school_id = :s and user_id = :u and status = 'ACTIVE')")
			.param("s", schoolId)
			.param("u", r.userId())
			.query(Boolean.class)
			.single();
		if (!staff) {
			throw ApiException.badRequest("fee.role_staff_required");
		}
		boolean already = holders(schoolId).stream().anyMatch((h) -> h.userId().equals(r.userId()) && h.role() == r.role());
		if (!already) {
			this.roles.grantAsSystem(r.userId(), r.role().roleCode(), AccessScope.school(schoolId));
			this.audit.record(AuditEntry.of("fees.role.assign", AuditOutcome.SUCCESS)
				.target("user", r.userId())
				.school(schoolId)
				.metadata("role", r.role().name()));
		}
		return holders(schoolId);
	}

	public List<FeeRoleView> remove(CurrentUser user, UUID schoolId, UUID userId, FeeRole role) {
		this.access.require(user, schoolId, Permissions.SCHOOL_STAFF_MANAGE);
		if (this.roles.revokeAsSystem(userId, role.roleCode(), AccessScope.school(schoolId))) {
			this.audit.record(AuditEntry.of("fees.role.remove", AuditOutcome.SUCCESS)
				.target("user", userId)
				.school(schoolId)
				.metadata("role", role.name()));
		}
		return holders(schoolId);
	}

	private List<FeeRoleView> holders(UUID schoolId) {
		return this.jdbc.sql("""
				select ra.user_id, u.display_name, ra.role_code, ra.granted_at from role_assignments ra
				join users u on u.id = ra.user_id
				where ra.status = 'ACTIVE' and ra.scope_type = 'SCHOOL' and ra.school_id = :s
				  and ra.role_code in ('SCHOOL_BURSAR', 'SCHOOL_FINANCE_MANAGER') and u.status = 'ACTIVE' and u.deleted_at is null
				order by ra.granted_at, ra.id""")
			.param("s", schoolId)
			.query((rs, i) -> new FeeRoleView(Rows.uuid(rs, "user_id"), rs.getString("display_name"),
					"SCHOOL_BURSAR".equals(rs.getString("role_code")) ? FeeRole.BURSAR : FeeRole.FINANCE_MANAGER,
					Rows.instant(rs, "granted_at")))
			.list();
	}

}
