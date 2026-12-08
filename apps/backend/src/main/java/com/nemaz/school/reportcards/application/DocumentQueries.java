package com.nemaz.school.reportcards.application;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentCan;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentStatus;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentView;
import com.nemaz.school.reportcards.application.DocumentModels.MyDocumentView;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptPurpose;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The registry of documents for staff and a family's own issued documents. Never a mark or a rank. */
@Service
@Transactional(readOnly = true)
public class DocumentQueries {

	private static final String SELECT = """
			select d.id, d.document_type, d.status, d.serial_no, d.purpose, d.student_id, u.display_name, d.class_id, c.name as class_name,
			       d.academic_period_id, p.name as period_name, d.language_code, d.prepared_at, d.prepared_by, d.issued_at, d.issued_on,
			       d.media_id, d.replaces_id, d.ended_at
			from school_documents d
			join users u on u.id = d.student_id
			left join classes c on c.id = d.class_id and c.school_id = d.school_id
			left join academic_periods p on p.id = d.academic_period_id and p.school_id = d.school_id
			where d.school_id = :school""";

	private final JdbcClient jdbc;

	private final DocumentAccess access;

	private final DocumentKeys keys;

	DocumentQueries(JdbcClient jdbc, DocumentAccess access, DocumentKeys keys) {
		this.jdbc = jdbc;
		this.access = access;
		this.keys = keys;
	}

	/** The caller's permissions, read once per answer. */
	private record Caller(UUID userId, boolean issue, boolean sign, boolean ready) {
	}

	private Caller caller(CurrentUser user, UUID schoolId) {
		return new Caller(user.userId(), this.access.canIssue(user, schoolId), this.access.canSign(user, schoolId), this.keys.ready());
	}

	public CursorPage<DocumentView> list(CurrentUser user, UUID schoolId, DocumentType type, DocumentStatus status, UUID studentId,
			UUID classId, UUID academicPeriodId, String cursor, Integer limit) {
		this.access.requireReadAll(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder(SELECT);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("school", schoolId);
		filter(sql, params, "d.document_type = :type", "type", (type != null) ? type.name() : null);
		filter(sql, params, "d.status = :status", "status", (status != null) ? status.name() : null);
		filter(sql, params, "d.student_id = :student", "student", studentId);
		filter(sql, params, "d.class_id = :class", "class", classId);
		filter(sql, params, "d.academic_period_id = :period", "period", academicPeriodId);
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			sql.append(" and (d.prepared_at, d.id) < (:at, :after)");
			try {
				params.put("at", Timestamp.from(Instant.parse(parts.get(0))));
				params.put("after", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		sql.append(" order by d.prepared_at desc, d.id desc limit :limit");
		params.put("limit", size + 1);
		Caller caller = caller(user, schoolId);
		List<DocumentView> rows = this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> view(rs, caller)).list();
		return CursorPage.fromOverfetch(rows, size, (last) -> Cursors.encode(last.preparedAt().toString(), last.id().toString()));
	}

	public DocumentView get(CurrentUser user, UUID schoolId, UUID documentId) {
		this.access.requireReadAll(user, schoolId);
		return one(user, schoolId, documentId);
	}

	/** The row after an action whose permission was just checked. */
	public DocumentView one(CurrentUser user, UUID schoolId, UUID documentId) {
		Caller caller = caller(user, schoolId);
		return this.jdbc.sql(SELECT + " and d.id = :id")
			.param("school", schoolId)
			.param("id", documentId)
			.query((rs, i) -> view(rs, caller))
			.optional()
			.orElseThrow(() -> ApiException.notFound("reportcards.document_not_found"));
	}

	/** The issued documents of the caller, or of a child they guard. */
	public List<MyDocumentView> mine(CurrentUser user, UUID schoolId, UUID studentId) {
		UUID student = this.access.familyStudent(user, schoolId, studentId);
		return this.jdbc.sql("""
				select d.id, d.document_type, d.serial_no, d.purpose, c.name as class_name, p.name as period_name, d.issued_on, d.media_id
				from school_documents d
				left join classes c on c.id = d.class_id and c.school_id = d.school_id
				left join academic_periods p on p.id = d.academic_period_id and p.school_id = d.school_id
				where d.school_id = :school and d.student_id = :student and d.status = 'ISSUED' and d.media_id is not null
				order by d.issued_at desc, d.id limit 200""")
			.param("school", schoolId)
			.param("student", student)
			.query((rs, i) -> new MyDocumentView(Rows.uuid(rs, "id"), DocumentType.valueOf(rs.getString("document_type")),
					rs.getString("serial_no"), purpose(rs), rs.getString("class_name"), rs.getString("period_name"),
					rs.getDate("issued_on").toLocalDate(), Rows.uuid(rs, "media_id")))
			.list();
	}

	private static void filter(StringBuilder sql, Map<String, Object> params, String condition, String name, Object value) {
		if (value != null) {
			sql.append(" and ").append(condition);
			params.put(name, value);
		}
	}

	private static TranscriptPurpose purpose(ResultSet rs) throws SQLException {
		String purpose = rs.getString("purpose");
		return (purpose == null) ? null : TranscriptPurpose.valueOf(purpose);
	}

	private static DocumentView view(ResultSet rs, Caller caller) throws SQLException {
		DocumentStatus status = DocumentStatus.valueOf(rs.getString("status"));
		Date issuedOn = rs.getDate("issued_on");
		LocalDate on = (issuedOn == null) ? null : issuedOn.toLocalDate();
		DocumentType type = DocumentType.valueOf(rs.getString("document_type"));
		UUID student = Rows.uuid(rs, "student_id");
		UUID preparedBy = Rows.uuid(rs, "prepared_by");
		UUID classId = Rows.uuid(rs, "class_id");
		UUID periodId = Rows.uuid(rs, "academic_period_id");
		UUID media = (status == DocumentStatus.ISSUED) ? Rows.uuid(rs, "media_id") : null;
		boolean either = caller.issue() || caller.sign();
		DocumentCan can = new DocumentCan(media != null, either && DocumentRules.previewable(status),
				caller.sign() && caller.ready() && DocumentRules.signable(status)
						&& DocumentRules.secondPerson(caller.userId(), preparedBy, student),
				either && DocumentRules.cancellable(status),
				caller.issue() && caller.ready() && DocumentRules.replaceable(type, status)
						&& (type == DocumentType.TRANSCRIPT || (classId != null && periodId != null)),
				caller.issue() && DocumentRules.revocable(status), caller.issue() && DocumentRules.printable(status));
		return new DocumentView(Rows.uuid(rs, "id"), type, status, rs.getString("serial_no"), purpose(rs), student,
				rs.getString("display_name"), classId, rs.getString("class_name"), periodId, rs.getString("period_name"),
				rs.getString("language_code"), Rows.instant(rs, "prepared_at"), caller.userId().equals(preparedBy),
				Rows.instant(rs, "issued_at"), on, media, Rows.uuid(rs, "replaces_id"), Rows.instant(rs, "ended_at"), can);
	}

}
