package com.nemaz.school.reportcards.application;

import java.util.EnumSet;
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
 * The report cards module's data-subject hook (M21a).
 * <p>
 * <b>Export</b>, the person's own only: their documents as a student (kind, number, state, date of issue and the id of the PDF,
 * which holds the content) and the transcript requests they made. Never another child's id, and no name of the staff who
 * prepared or signed.
 * <p>
 * <b>Erasure:</b> the student's documents, their files and their requests are removed (a printed copy then answers UNKNOWN); a
 * school under a legal hold, or a file under one, is left alone ({@code LEGAL_HOLD}). A guardian's own open requests go with the
 * guardian. Who prepared or signed other students' documents stays with those documents.
 */
@Component
class ReportCardsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final DocumentRecords records;

	private final ReportCardsRetention retention;

	ReportCardsDataSubject(JdbcClient jdbc, DocumentRecords records, ReportCardsRetention retention) {
		this.jdbc = jdbc;
		this.records = records;
		this.retention = retention;
	}

	@Override
	public String module() {
		return "reportcards";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> documents = this.jdbc.sql("""
				select id, school_id, document_type, serial_no, status, issued_on, media_id from school_documents
				where student_id = :u and status <> 'CANCELLED' and status <> 'PENDING_SIGNATURE' order by issued_at, id""")
			.param("u", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("kind", rs.getString("document_type"));
				if (rs.getString("serial_no") != null) {
					row.put("number", rs.getString("serial_no"));
				}
				row.put("status", rs.getString("status"));
				row.put("issuedOn", rs.getDate("issued_on").toLocalDate().toString());
				if (rs.getObject("media_id") != null) {
					row.put("fileId", rs.getObject("media_id").toString());
				}
				return row;
			})
			.list();
		List<Map<String, Object>> requests = this.jdbc.sql("""
				select id, school_id, purpose, status, requested_at from transcript_requests where requested_by = :u order by requested_at, id""")
			.param("u", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("purpose", rs.getString("purpose"));
				row.put("status", rs.getString("status"));
				row.put("requestedAt", rs.getTimestamp("requested_at").toInstant().toString());
				return row;
			})
			.list();
		if (documents.isEmpty() && requests.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("documents", documents);
		data.put("transcriptRequests", requests);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		List<UUID> schools = this.jdbc.sql("""
				select school_id from school_documents where student_id = :u
				union select school_id from transcript_requests where student_id = :u""")
			.param("u", context.subjectUserId())
			.query(UUID.class)
			.list();
		for (UUID school : schools) {
			if (context.schoolHeld(school) || this.records.held(context.subjectUserId(), school)) {
				kept.add(RetainedReason.LEGAL_HOLD);
				continue;
			}
			this.retention.remove(context.subjectUserId(), school);
			any = true;
		}
		any |= this.jdbc.sql("delete from transcript_requests where requested_by = :u and status = 'OPEN' and student_id <> :u")
			.param("u", context.subjectUserId())
			.update() > 0;
		return (!any && !kept.isEmpty()) ? ErasureResult.retained(kept) : ErasureResult.of(any, kept);
	}

}
