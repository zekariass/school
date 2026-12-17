package com.nemaz.school.platformadmin.application;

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
 * The platform administration module's data-subject hook (M21b, U-45 (6)). The module holds two append-only ledgers: the lock
 * history of accounts ({@code account_lock_actions}: who locked or unlocked whom, with a reason code and a note) and the support
 * access sessions ({@code support_access_sessions}: which agent opened which account for how long, with a reason text). Neither
 * is ever updated, and a row leaves only through the retention job of the platform.
 * <ul>
 * <li><b>Export</b>: as a member of the platform staff, the locks and unlocks they performed (the action, the reason code and
 * time; not the account they acted on) and the support sessions they opened (reason code, their own reason text, times, how many
 * reads; not the account); as the subject of a support session, that one was opened on the account (the time, the reason code and
 * how many times it was read, never the agent's reason text or identity). <b>The lock history of the person's own account is never
 * exported</b>: a lock can come from a safeguarding or moderation case, and the existence of a case is not shown (S6.3).</li>
 * <li><b>Erasure:</b> both ledgers are kept ({@link RetainedReason#LEGAL_RECORD}): they prove that the platform's access to
 * accounts was authorized, reasoned and time-boxed. They hold ids, codes, counts and the agents' own reason texts, and the
 * accounts they point at are anonymized. A retention policy (counsel, U-59) removes them later. Idempotent.</li>
 * </ul>
 */
@Component
class PlatformAdminDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	PlatformAdminDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "platformadmin";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "accountActionsPerformed", ExportRows.list(this.jdbc, """
				select action, reason_code, occurred_at from account_lock_actions where actor_id = :u order by occurred_at, id""",
				"u", subject.userId()));
		ExportRows.putIfAny(data, "supportSessionsOpened", ExportRows.list(this.jdbc, """
				select reason_code, reason, opened_at, expires_at, closed_at, read_count from support_access_sessions
				where agent_id = :u order by opened_at, id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "supportSessionsAboutYou", ExportRows.list(this.jdbc, """
				select reason_code, opened_at, expires_at, closed_at, read_count from support_access_sessions
				where target_user_id = :u order by opened_at, id""", "u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		boolean any = this.jdbc.sql("""
				select exists (select 1 from account_lock_actions where user_id = :u or actor_id = :u)
				    or exists (select 1 from support_access_sessions where agent_id = :u or target_user_id = :u)""")
			.param("u", context.subjectUserId())
			.query(Boolean.class)
			.single();
		return any ? ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD)) : ErasureResult.nothingHeld();
	}

}
