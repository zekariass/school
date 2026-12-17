package com.nemaz.school.authorization.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The authorization module's data-subject hook (M21b): the administrative role assignments of a person (role, scope, status,
 * who granted it and when).
 * <ul>
 * <li><b>Export</b>, the person's own assignments: role code, scope (kind and the school, organization, campus or country it
 * covers), status and the times. Not who granted or revoked it (another person's id).</li>
 * <li><b>Erasure:</b> an ACTIVE assignment is never ended by an erasure: erasing a person must not remove the last administrator
 * of a school or of the platform, so the answer is {@link RetainedReason#ACTIVE_ROLE} and an administrator revokes the roles
 * first (the same rule as the account, see the identity hook). Revoked assignments stay as the history of who held which
 * authority ({@link RetainedReason#LEGAL_RECORD}): they hold ids, role codes and dates only, and the account they point at is
 * anonymized. Nothing is deleted. Idempotent.</li>
 * </ul>
 */
@Component
class AuthorizationDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	AuthorizationDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "authorization";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "roleAssignments", ExportRows.list(this.jdbc, """
				select id, role_code, scope_type, country_code, organization_id, school_id, campus_id, status, granted_at, revoked_at
				from role_assignments where user_id = :u order by granted_at, id""", "u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		record Counts(boolean active, boolean revoked) {
		}
		Counts counts = this.jdbc.sql("""
				select exists (select 1 from role_assignments where user_id = :u and status = 'ACTIVE') as active,
				       exists (select 1 from role_assignments where user_id = :u and status = 'REVOKED') as revoked""")
			.param("u", context.subjectUserId())
			.query((rs, i) -> new Counts(rs.getBoolean("active"), rs.getBoolean("revoked")))
			.single();
		if (counts.active()) {
			return counts.revoked() ? ErasureResult.retained(Set.of(RetainedReason.ACTIVE_ROLE, RetainedReason.LEGAL_RECORD))
					: ErasureResult.retained(Set.of(RetainedReason.ACTIVE_ROLE));
		}
		return counts.revoked() ? ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD)) : ErasureResult.nothingHeld();
	}

}
