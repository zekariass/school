package com.nemaz.school.governance.application;

import java.util.LinkedHashMap;
import java.util.List;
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
 * The audit module's data-subject hook (M21b), <b>hosted here</b>: {@code governance} depends on {@code audit} (it records its own
 * audit rows), so a hook inside {@code audit} would make a cycle; this adapter reads the table directly, the module name is "audit"
 * ({@code PersonalDataHooksGuardTest.HOOKS_HOSTED_BY_GOVERNANCE}). The audit log is the platform's append-only record of who did what (actor ids, the
 * address and device of the request, ids of the objects touched): a legal record that no UPDATE or DELETE touches, and the only way
 * rows leave it is a retention job under a counsel-approved policy (not built yet, U-59).
 * <ul>
 * <li><b>Export</b>, the person's own rows only: what they did (the action, time, outcome, the kind of object, the address and
 * device of the request), newest first, at most {@link #EXPORT_LIMIT}. Never the {@code changes} or {@code metadata} of a row (they
 * can hold other people's values), never a row that is about the person but was written by somebody else (a lock, a hold, a
 * moderation or safeguarding action: its existence is not shown, S6.3), and never another person's row.</li>
 * <li><b>Erasure:</b> nothing is changed. The rows are kept as {@link RetainedReason#LEGAL_RECORD}: the account they point at is
 * anonymized by the identity hook, so what remains is an id without a name. The address and device of a request are removed when
 * a retention policy for the audit log (U-59) expires the rows.</li>
 * </ul>
 */
@Component
class AuditLogDataSubject implements PersonalDataHook {

	static final int EXPORT_LIMIT = 5000;

	private final JdbcClient jdbc;

	AuditLogDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "audit";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> rows = ExportRows.list(this.jdbc, """
				select occurred_at, action, outcome, target_type, school_id, host(ip) as address, user_agent as device
				from audit_logs where actor_user_id = :u and impersonator_user_id is null
				order by occurred_at desc, id desc limit\s""" + EXPORT_LIMIT, "u", subject.userId());
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "actions", rows);
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		boolean any = this.jdbc.sql("select exists (select 1 from audit_logs where actor_user_id = :u or impersonator_user_id = :u)")
			.param("u", context.subjectUserId())
			.query(Boolean.class)
			.single();
		return any ? ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD)) : ErasureResult.nothingHeld();
	}

}
