package com.nemaz.school.consent.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The consent module's data-subject hook (M21a). <b>Export:</b> the consent decisions about the person (type, decision, how it
 * was given, by whom as a role, the school, the policy version, when, until when), never the name of a paper guardian or the
 * address it came from, and never decisions the person made about somebody else (those belong to that child). <b>Erasure:</b>
 * nothing is erased. Consent decisions are the platform's proof that it acted lawfully (append-only, Database_Design §4.18); they
 * are kept as a legal record (LEGAL_RECORD) and leave with a later retention policy agreed with counsel (M21b, U-10). A child's
 * withdrawal still takes effect at once because every read evaluates the latest decision.
 */
@Component
class ConsentDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	ConsentDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "consent";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> decisions = this.jdbc.sql("""
				select c.consent_type, c.decision, c.method, c.school_id, v.version_label, v.language_code, c.created_at, c.expires_at,
				       case when c.granted_by_user_id = c.subject_user_id then 'SELF'
				            when c.method <> 'IN_APP' then 'RECORDED_BY_SCHOOL' else 'GUARDIAN' end as given_by
				from consent_records c join policy_versions v on v.id = c.policy_version_id
				where c.subject_user_id = :id order by c.created_at""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("type", rs.getString("consent_type"));
				row.put("decision", rs.getString("decision"));
				row.put("method", rs.getString("method"));
				row.put("givenBy", rs.getString("given_by"));
				if (rs.getObject("school_id") != null) {
					row.put("schoolId", rs.getObject("school_id").toString());
				}
				row.put("policyVersion", rs.getString("version_label"));
				row.put("policyLanguage", rs.getString("language_code"));
				row.put("decidedAt", rs.getTimestamp("created_at").toInstant().toString());
				if (rs.getTimestamp("expires_at") != null) {
					row.put("expiresAt", rs.getTimestamp("expires_at").toInstant().toString());
				}
				return row;
			})
			.list();
		return decisions.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), Map.of("decisions", decisions));
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		boolean any = this.jdbc.sql("""
				select exists (select 1 from consent_records where subject_user_id = :id or granted_by_user_id = :id or recorded_by = :id)""")
			.param("id", context.subjectUserId())
			.query(Boolean.class)
			.single();
		return any ? ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD)) : ErasureResult.nothingHeld();
	}

}
