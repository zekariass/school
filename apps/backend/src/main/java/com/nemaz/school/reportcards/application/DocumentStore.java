package com.nemaz.school.reportcards.application;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentStatus;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;
import com.nemaz.school.reportcards.application.DocumentModels.RevocationReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The rows of {@code school_documents}. What a row says is never updated (a database trigger refuses it); only its state moves. */
@Component
class DocumentStore {

	private final JdbcClient jdbc;

	DocumentStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	record Row(UUID id, UUID schoolId, UUID studentId, DocumentType type, String serialNo, UUID classId, UUID academicPeriodId,
			UUID templateId, String language, String snapshot, DocumentStatus status, UUID preparedBy, UUID mediaId, UUID replacesId,
			String signerName, LocalDate issuedOn) {

		@Override
		public String toString() {
			return "Row[id=" + this.id + "]";
		}

	}

	record NewDocument(UUID schoolId, UUID studentId, DocumentType type, String serialNo, UUID classId, UUID academicPeriodId, String purpose,
			UUID templateId, int templateVersion, String language, String snapshot, String contentSha256, UUID preparedBy, Instant preparedAt,
			UUID replacesId) {

		@Override
		public String toString() {
			return "NewDocument[type=" + this.type + "]";
		}

	}

	private static final String COLUMNS = """
			id, school_id, student_id, document_type, serial_no, class_id, academic_period_id, template_id, language_code, snapshot, status,
			prepared_by, media_id, replaces_id, signer_name, issued_on""";

	UUID insert(NewDocument d) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into school_documents (id, school_id, student_id, document_type, serial_no, class_id, academic_period_id, purpose,
				    template_id, template_version, language_code, snapshot, content_sha256, status, prepared_by, prepared_at, replaces_id)
				values (:id, :school, :student, :type, :serial, :class, :period, :purpose, :template, :version, :language, :snapshot, :sha,
				    'PENDING_SIGNATURE', :by, :at, :replaces)""")
			.param("id", id)
			.param("school", d.schoolId())
			.param("student", d.studentId())
			.param("type", d.type().name())
			.param("serial", d.serialNo())
			.param("class", d.classId())
			.param("period", d.academicPeriodId())
			.param("purpose", d.purpose())
			.param("template", d.templateId())
			.param("version", d.templateVersion())
			.param("language", d.language())
			.param("snapshot", d.snapshot())
			.param("sha", d.contentSha256())
			.param("by", d.preparedBy())
			.param("at", Timestamp.from(d.preparedAt()))
			.param("replaces", d.replacesId())
			.update();
		return id;
	}

	/** The school's next transcript number; the counter row stays locked until the transaction ends. */
	long nextSerial(UUID schoolId) {
		return this.jdbc.sql("""
				insert into transcript_counters (school_id, last_value) values (:school, 1)
				on conflict (school_id) do update set last_value = transcript_counters.last_value + 1 returning last_value""")
			.param("school", schoolId)
			.query(Long.class)
			.single();
	}

	Optional<Row> find(UUID schoolId, UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from school_documents where id = :id and school_id = :school")
			.param("id", id)
			.param("school", schoolId)
			.query(DocumentStore::row)
			.optional();
	}

	Optional<Row> lock(UUID schoolId, UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from school_documents where id = :id and school_id = :school for update")
			.param("id", id)
			.param("school", schoolId)
			.query(DocumentStore::row)
			.optional();
	}

	/** The waiting and the issued report card of a student for a class and period. */
	List<Row> liveReportCards(UUID studentId, UUID classId, UUID periodId) {
		return this.jdbc.sql("select " + COLUMNS + " from school_documents where student_id = :student and class_id = :class "
				+ "and academic_period_id = :period and document_type = 'REPORT_CARD' and status in ('PENDING_SIGNATURE', 'ISSUED') for update")
			.param("student", studentId)
			.param("class", classId)
			.param("period", periodId)
			.query(DocumentStore::row)
			.list();
	}

	private static Row row(ResultSet rs, int i) throws SQLException {
		Date issued = rs.getDate("issued_on");
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"),
				DocumentType.valueOf(rs.getString("document_type")), rs.getString("serial_no"), Rows.uuid(rs, "class_id"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "template_id"), rs.getString("language_code"), rs.getString("snapshot"),
				DocumentStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "prepared_by"), Rows.uuid(rs, "media_id"),
				Rows.uuid(rs, "replaces_id"), rs.getString("signer_name"), (issued == null) ? null : issued.toLocalDate());
	}

	record Issue(String verificationHash, String keyId, UUID mediaId, String pdfSha256, UUID signedBy, String signerName, Instant at,
			LocalDate on) {

		@Override
		public String toString() {
			return "Issue[redacted]";
		}

	}

	void markIssued(UUID id, Issue issue) {
		int updated = this.jdbc.sql("""
				update school_documents set status = 'ISSUED', verification_hash = :hash, verification_key_id = :key, media_id = :media,
				       pdf_sha256 = :pdf, signed_by = :signed, signer_name = :signer, issued_at = :at, issued_on = :on, updated_at = now(),
				       version = version + 1
				where id = :id and status = 'PENDING_SIGNATURE'""")
			.param("hash", issue.verificationHash())
			.param("key", issue.keyId())
			.param("media", issue.mediaId())
			.param("pdf", issue.pdfSha256())
			.param("signed", issue.signedBy())
			.param("signer", issue.signerName())
			.param("at", Timestamp.from(issue.at()))
			.param("on", Date.valueOf(issue.on()))
			.param("id", id)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("The document " + id + " is not waiting to be issued");
		}
	}

	/** An issued document that a newer one replaces. */
	void supersede(UUID id, UUID by, Instant at) {
		this.jdbc.sql("""
				update school_documents set status = 'SUPERSEDED', ended_at = :at, ended_by = :by, end_reason_code = 'REPLACED',
				       updated_at = now(), version = version + 1
				where id = :id and status = 'ISSUED'""")
			.param("at", Timestamp.from(at))
			.param("by", by)
			.param("id", id)
			.update();
	}

	void cancel(UUID id, UUID by, Instant at) {
		this.jdbc.sql("""
				update school_documents set status = 'CANCELLED', ended_at = :at, ended_by = :by, end_reason_code = 'WITHDRAWN',
				       updated_at = now(), version = version + 1
				where id = :id and status = 'PENDING_SIGNATURE'""")
			.param("at", Timestamp.from(at))
			.param("by", by)
			.param("id", id)
			.update();
	}

	void revoke(UUID id, UUID by, Instant at, RevocationReason reason) {
		this.jdbc.sql("""
				update school_documents set status = 'REVOKED', ended_at = :at, ended_by = :by, end_reason_code = :reason,
				       updated_at = now(), version = version + 1
				where id = :id and status in ('ISSUED', 'SUPERSEDED')""")
			.param("at", Timestamp.from(at))
			.param("by", by)
			.param("reason", reason.name())
			.param("id", id)
			.update();
	}

}
