package com.nemaz.school.safeguarding.application;

import java.util.Set;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The safeguarding module's data-subject hook (M21b; docs/Safeguarding_Rules.md S4, S6.3). Incidents and their notes are
 * <b>never exported</b>: not their existence, the narrative, the notes, who raised or who is concerned. They answer 404 to
 * everybody but the school's safeguarding leads, and nobody is notified automatically about one, so an export or an erasure
 * must not become a way to learn that one exists.
 * <ul>
 * <li><b>Export</b>: always empty.</li>
 * <li><b>Erasure:</b> nothing is deleted or changed. An incident or note that names the person (concerned student, involved,
 * raised, assigned, author) stays for its own retention period ({@code SafeguardingRetention}, which skips legal holds) as
 * {@link RetainedReason#SAFEGUARDING_RECORD}; the encrypted text is untouched. Only the platform sees the reason code in the
 * per-module outcome; the requester and the school see no sign of it. Idempotent.</li>
 * </ul>
 */
@Component
class SafeguardingDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	SafeguardingDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "safeguarding";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		return ExportSection.empty(module());
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		boolean any = this.jdbc.sql("""
				select exists (select 1 from safeguarding_incidents
				                 where concerned_student_id = :u or :u = any(involved_user_ids) or raised_by = :u or assigned_to = :u)
				    or exists (select 1 from safeguarding_incident_notes where author_id = :u)""")
			.param("u", context.subjectUserId())
			.query(Boolean.class)
			.single();
		return any ? ErasureResult.retained(Set.of(RetainedReason.SAFEGUARDING_RECORD)) : ErasureResult.nothingHeld();
	}

}
