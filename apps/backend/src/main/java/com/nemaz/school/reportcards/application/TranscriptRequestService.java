package com.nemaz.school.reportcards.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.reportcards.application.DocumentModels.DeclineReason;
import com.nemaz.school.reportcards.application.DocumentModels.FamilyCapabilities;
import com.nemaz.school.reportcards.application.DocumentModels.FamilyStudent;
import com.nemaz.school.reportcards.application.DocumentModels.RequestStatus;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptPurpose;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestCreate;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A family asks the school for a transcript (a student or a guardian, one open request per student); the school answers it by
 * preparing a transcript or declines it with a reason code. A transcript is never withheld by this system over unpaid fees.
 */
@Service
@Transactional
public class TranscriptRequestService {

	private static final String SELECT = """
			select r.id, r.student_id, u.display_name, r.purpose, r.status, r.requested_at, r.decided_at, r.document_id,
			       r.decline_reason_code
			from transcript_requests r join users u on u.id = r.student_id
			where r.school_id = :school""";

	private final JdbcClient jdbc;

	private final DocumentAccess access;

	private final AuditLog audit;

	private final Clock clock;

	TranscriptRequestService(JdbcClient jdbc, DocumentAccess access, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.audit = audit;
		this.clock = clock;
	}

	public TranscriptRequestView request(CurrentUser user, UUID schoolId, TranscriptRequestCreate r) {
		UUID student = this.access.familyStudent(user, schoolId, r.studentId());
		AdvisoryLocks.acquire(this.jdbc, "reportcards.request:" + schoolId + ":" + student);
		if (hasOpen(schoolId, student)) {
			throw ApiException.conflict("reportcards.request_exists");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into transcript_requests (id, school_id, student_id, requested_by, purpose, requested_at)
				values (:id, :school, :student, :by, :purpose, :at)""")
			.param("id", id)
			.param("school", schoolId)
			.param("student", student)
			.param("by", user.userId())
			.param("purpose", r.purpose().name())
			.param("at", Timestamp.from(this.clock.instant()))
			.update();
		this.audit.record(AuditEntry.of("reportcards.request.create", AuditOutcome.SUCCESS)
			.target("transcript_request", id)
			.school(schoolId)
			.metadata("purpose", r.purpose().name()));
		return one(schoolId, id);
	}

	/** Where the caller has a documents page, for the menu. */
	@Transactional(readOnly = true)
	public FamilyCapabilities capabilities(CurrentUser user) {
		return new FamilyCapabilities(this.access.familyEnrolments(user.userId())
			.stream()
			.map((e) -> new FamilyStudent(e.schoolId(), e.studentId(), !hasOpen(e.schoolId(), e.studentId())))
			.toList());
	}

	private boolean hasOpen(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("""
				select exists (select 1 from transcript_requests where school_id = :school and student_id = :student and status = 'OPEN')""")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
	}

	/** The requests of the caller's own record, or of a child they guard (newest first). */
	@Transactional(readOnly = true)
	public List<TranscriptRequestView> mine(CurrentUser user, UUID schoolId, UUID studentId) {
		UUID student = this.access.familyStudent(user, schoolId, studentId);
		return this.jdbc.sql(SELECT + " and r.student_id = :student order by r.requested_at desc, r.id limit 50")
			.param("school", schoolId)
			.param("student", student)
			.query(TranscriptRequestService::view)
			.list();
	}

	@Transactional(readOnly = true)
	public CursorPage<TranscriptRequestView> list(CurrentUser user, UUID schoolId, RequestStatus status, String cursor, Integer limit) {
		this.access.requireIssue(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder(SELECT);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("school", schoolId);
		if (status != null) {
			sql.append(" and r.status = :status");
			params.put("status", status.name());
		}
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			sql.append(" and (r.requested_at, r.id) < (:at, :after)");
			try {
				params.put("at", Timestamp.from(Instant.parse(parts.get(0))));
				params.put("after", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		sql.append(" order by r.requested_at desc, r.id desc limit :limit");
		params.put("limit", size + 1);
		List<TranscriptRequestView> rows = this.jdbc.sql(sql.toString()).params(params).query(TranscriptRequestService::view).list();
		return CursorPage.fromOverfetch(rows, size, (last) -> Cursors.encode(last.requestedAt().toString(), last.id().toString()));
	}

	public TranscriptRequestView decline(CurrentUser user, UUID schoolId, UUID requestId, DeclineReason reason) {
		this.access.requireIssue(user, schoolId);
		int updated = this.jdbc.sql("""
				update transcript_requests set status = 'DECLINED', decided_by = :by, decided_at = :at, decline_reason_code = :reason
				where id = :id and school_id = :school and status = 'OPEN'""")
			.param("by", user.userId())
			.param("at", Timestamp.from(this.clock.instant()))
			.param("reason", reason.name())
			.param("id", requestId)
			.param("school", schoolId)
			.update();
		if (updated == 0) {
			throw ApiException.notFound("reportcards.request_not_found");
		}
		this.audit.record(AuditEntry.of("reportcards.request.decline", AuditOutcome.SUCCESS)
			.target("transcript_request", requestId)
			.school(schoolId)
			.metadata("reason", reason.name()));
		return one(schoolId, requestId);
	}

	private TranscriptRequestView one(UUID schoolId, UUID id) {
		return this.jdbc.sql(SELECT + " and r.id = :id").param("school", schoolId).param("id", id).query(TranscriptRequestService::view).single();
	}

	private static TranscriptRequestView view(ResultSet rs, int i) throws SQLException {
		String reason = rs.getString("decline_reason_code");
		return new TranscriptRequestView(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getString("display_name"),
				TranscriptPurpose.valueOf(rs.getString("purpose")), RequestStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "requested_at"), Rows.instant(rs, "decided_at"), Rows.uuid(rs, "document_id"),
				(reason == null) ? null : DeclineReason.valueOf(reason));
	}

}
