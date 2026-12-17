package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.system.RateLimiter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A tutor removed by a confirmed moderation case cannot come back as a fresh account (Messaging_Rules R14.7, M27a): when a case
 * suspends a listing, the tutor's verified phone number and the content checksums of their verification documents are stored as
 * keyed hashes only ({@link TutorBanKeys}: a dedicated key with its id, never the sign-in pepper; never the number or the file), with the
 * case. A new tutor profile on that phone, or a verification submitted with one of those documents, is refused with the generic
 * {@code tutor.not_eligible}. The markers go when their case is lifted (a restore, a lifted suspension or account lock), when a platform
 * moderator clears one (reason-bound, audited) or after {@code tutor_listing.ban_marker_retention_days}. They are pseudonymous personal
 * data kept past the tutor's erasure and not in the export (docs/security/Threat_Model.md).
 */
@Service
@Transactional
public class TutorBanMarkers {

	static final String PHONE = "PHONE";

	static final String DOCUMENT = "DOCUMENT";

	private static final int MODERATOR_ACTIONS_PER_HOUR = 60;

	private final JdbcClient jdbc;

	private final TutorBanKeys keys;

	private final AuditLog audit;

	private final RateLimiter limiter;

	private final Clock clock;

	TutorBanMarkers(JdbcClient jdbc, TutorBanKeys keys, AuditLog audit, RateLimiter limiter, Clock clock) {
		this.jdbc = jdbc;
		this.keys = keys;
		this.audit = audit;
		this.limiter = limiter;
		this.clock = clock;
	}

	@Schema(name = "TutorBanMarker", description = "A ban marker of a case: its kind and dates only, never a value or a hash")
	public record MarkerView(@NotNull UUID id, @NotNull String kind, @NotNull UUID caseId, @NotNull String keyId, @NotNull Instant createdAt) {
	}

	@Schema(name = "TutorBanMarkerClearRequest", description = "Why the marker is cleared (10-300 characters, stored in the audit log)")
	public record ClearRequest(@NotNull(message = "validation.required") String reason) {

		@Override
		public String toString() {
			return "ClearRequest[redacted]";
		}

	}

	private List<String> phonesOf(UUID userId) {
		return this.jdbc.sql("select phone_e164 from users where id = :u and phone_e164 is not null and phone_verified_at is not null")
			.param("u", userId)
			.query(String.class)
			.list();
	}

	private List<String> documentsOf(UUID tutorId) {
		return this.jdbc.sql("""
				select distinct m.checksum_sha256 from media m
				 where m.checksum_sha256 is not null
				   and (m.id in (select d.media_id from tutor_verification_documents d join tutor_verification_requests r on r.id = d.request_id
				                 where r.tutor_id = :t)
				        or m.id in (select q.document_media_id from tutor_qualifications q where q.tutor_id = :t and q.document_media_id is not null))""")
			.param("t", tutorId)
			.query(String.class)
			.list();
	}

	/** Records the markers of the tutor for this case (idempotent). Nothing is recorded while no key is configured. */
	void record(UUID tutorId, UUID caseId) {
		if (!this.keys.ready()) {
			return;
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		String keyId = this.keys.activeKeyId();
		for (String phone : phonesOf(tutorId)) {
			insert(PHONE, keyId, this.keys.hash(keyId, PHONE, phone), caseId, now);
		}
		for (String checksum : documentsOf(tutorId)) {
			insert(DOCUMENT, keyId, this.keys.hash(keyId, DOCUMENT, checksum), caseId, now);
		}
	}

	private void insert(String kind, String keyId, String hash, UUID caseId, Timestamp now) {
		this.jdbc.sql("""
				insert into tutor_ban_markers (id, kind, key_id, marker_hash, case_id, created_at) values (:id, :k, :key, :h, :c, :now)
				on conflict (kind, key_id, marker_hash, case_id) do nothing""")
			.param("id", Ids.newId())
			.param("k", kind)
			.param("key", keyId)
			.param("h", hash)
			.param("c", caseId)
			.param("now", now)
			.update();
	}

	/** The case was lifted: its markers go. */
	void forget(UUID caseId) {
		this.jdbc.sql("delete from tutor_ban_markers where case_id = :c").param("c", caseId).update();
	}

	/** Whether the account's verified phone belongs to a tutor removed by a case (503 while no key is configured). */
	boolean phoneBanned(UUID userId) {
		this.keys.requireReady();
		return phonesOf(userId).stream().anyMatch((p) -> exists(PHONE, p));
	}

	/** Whether a document of the tutor's verification belongs to a tutor removed by a case (503 while no key is configured). */
	boolean documentsBanned(UUID tutorId) {
		this.keys.requireReady();
		return documentsOf(tutorId).stream().anyMatch((c) -> exists(DOCUMENT, c));
	}

	private boolean exists(String kind, String value) {
		for (Map.Entry<String, String> candidate : this.keys.candidates(kind, value).entrySet()) {
			boolean found = this.jdbc.sql("select exists (select 1 from tutor_ban_markers where kind = :k and key_id = :key and marker_hash = :h)")
				.param("k", kind)
				.param("key", candidate.getKey())
				.param("h", candidate.getValue())
				.query(Boolean.class)
				.single();
			if (found) {
				return true;
			}
		}
		return false;
	}

	/** Removes markers created before {@code cutoff}; returns how many. */
	int purgeBefore(Instant cutoff) {
		return this.jdbc.sql("delete from tutor_ban_markers where created_at < :cutoff").param("cutoff", Timestamp.from(cutoff)).update();
	}

	// --- platform moderators -----------------------------------------------------------------------------------------------------

	/** The markers of a case (kinds and dates only). Audited, rate limited (fails closed). */
	@Transactional
	public List<MarkerView> ofCase(CurrentUser moderator, UUID caseId) {
		this.limiter.consume("tutor-ban-markers", moderator.userId().toString(), MODERATOR_ACTIONS_PER_HOUR, Duration.ofHours(1), "tutor.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		List<MarkerView> markers = this.jdbc.sql("""
				select id, kind, case_id, key_id, created_at from tutor_ban_markers where case_id = :c order by created_at, id""")
			.param("c", caseId)
			.query((rs, i) -> new MarkerView(Rows.uuid(rs, "id"), rs.getString("kind"), Rows.uuid(rs, "case_id"), rs.getString("key_id"),
					Rows.instant(rs, "created_at")))
			.list();
		this.audit.record(AuditEntry.of("tutor.ban_marker.list", AuditOutcome.SUCCESS)
			.target("moderation_case", caseId)
			.metadata("count", markers.size()));
		return markers;
	}

	/** Clears one marker with a reason (10-300 characters, in the audit row). 404 {@code tutor.ban_marker_not_found}. */
	public void clear(CurrentUser moderator, UUID markerId, String rawReason) {
		String reason = (rawReason == null) ? "" : PlainText.clean(rawReason);
		if (reason.length() < 10) {
			throw ApiException.badRequest("tutor.reason_required");
		}
		if (reason.length() > 300) {
			throw ApiException.badRequest("tutor.reason_too_long");
		}
		this.limiter.consume("tutor-ban-markers", moderator.userId().toString(), MODERATOR_ACTIONS_PER_HOUR, Duration.ofHours(1), "tutor.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		record Marker(String kind, UUID caseId) {
		}
		Marker marker = this.jdbc.sql("delete from tutor_ban_markers where id = :id returning kind, case_id")
			.param("id", markerId)
			.query((rs, i) -> new Marker(rs.getString("kind"), Rows.uuid(rs, "case_id")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.ban_marker_not_found"));
		this.audit.record(AuditEntry.of("tutor.ban_marker.clear", AuditOutcome.SUCCESS)
			.target("tutor_ban_marker", markerId)
			.metadata("caseId", marker.caseId().toString())
			.metadata("kind", marker.kind())
			.metadata("reason", reason));
	}

}
