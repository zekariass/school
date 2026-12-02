package com.nemaz.school.governance.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * The governance module's own data about a person: the data-subject requests about them. Exported as type, status and dates (no
 * hold, approval or outcome detail: those could say that a hold or a case exists). Never erased by a request: the requests are
 * the record that the platform handled the person's rights, kept for {@code DATA_SUBJECT_REQUESTS}; legal holds are records of
 * the platform and the schools, not of the person.
 */
@Component
class GovernanceDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	GovernanceDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "governance";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> requests = this.jdbc.sql("""
				select request_type, acting_as, status, created_at, completed_at from data_subject_requests
				where subject_user_id = :id order by created_at""")
			.param("id", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("type", rs.getString("request_type"));
				row.put("filedBy", rs.getString("acting_as"));
				row.put("status", RequestModels.Status.valueOf(rs.getString("status")).toPublic().name());
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				if (rs.getTimestamp("completed_at") != null) {
					row.put("completedAt", rs.getTimestamp("completed_at").toInstant().toString());
				}
				return row;
			})
			.list();
		return requests.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), Map.of("dataRequests", requests));
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		return ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD));
	}

}
