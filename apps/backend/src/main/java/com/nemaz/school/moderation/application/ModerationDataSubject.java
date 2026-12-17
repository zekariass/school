package com.nemaz.school.moderation.application;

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
 * The moderation module's data-subject hook (M21b; docs/Safeguarding_Rules.md S6). The module holds the reports people filed
 * ({@code content_reports}), the cases they open ({@code moderation_cases}, the append-only {@code moderation_actions}), the
 * warnings and suspensions that follow, and the evidence holds of the reported content (U-27).
 * <ul>
 * <li><b>Export</b>, only what the person filed themself: each report (the kind of thing reported, the reason code, the words they
 * wrote in the details, the time; <b>not its status</b>: a closed report would show that a case was decided). <b>Never</b> a case, a decision, a warning, a suspension, an
 * outcome, a note, a moderator or anything that says whether a report <i>about</i> the person exists (S6.3: the person who
 * reported only ever got the generic thank-you, and the person reported is never told). A person who is the subject of a
 * case gets nothing here.</li>
 * <li><b>Erasure:</b> nothing is deleted or changed. Reports, cases, actions, warnings and suspensions that name the person (as
 * reporter, subject, warned or moderator) are kept for the case's own retention period ({@code ModerationRetention}, the
 * existing moderation purge, which skips legal holds) as {@link RetainedReason#MODERATION_EVIDENCE}: they are evidence, the
 * reporter's identity is already visible only to leads, and the account they point at is anonymized. Nothing is said about
 * whether such a row exists to anybody but the platform, who see the reason code. Idempotent.</li>
 * </ul>
 */
@Component
class ModerationDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	ModerationDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "moderation";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "reportsYouFiled", ExportRows.list(this.jdbc, """
				select id, target_type, reason_code, details, created_at from content_reports
				where reporter_id = :u order by created_at, id""", "u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		boolean any = this.jdbc.sql("""
				select exists (select 1 from content_reports where reporter_id = :u)
				    or exists (select 1 from moderation_cases where subject_user_id = :u or assigned_to = :u or decided_by = :u)
				    or exists (select 1 from moderation_actions where actor_id = :u)
				    or exists (select 1 from account_warnings where user_id = :u or issued_by = :u)
				    or exists (select 1 from school_suspensions where user_id = :u or applied_by = :u)""")
			.param("u", context.subjectUserId())
			.query(Boolean.class)
			.single();
		return any ? ErasureResult.retained(Set.of(RetainedReason.MODERATION_EVIDENCE)) : ErasureResult.nothingHeld();
	}

}
