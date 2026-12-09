package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.identity.CodeHasher;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A tutor removed by a confirmed moderation case cannot come back as a fresh account (Messaging_Rules R14.7, M27a): when a case
 * suspends a listing, the tutor's verified phone number and the content checksums of their verification documents are stored as
 * keyed hashes only ({@link CodeHasher}, purposes {@code tutor-ban-phone} and {@code tutor-ban-document}; never the number or the
 * file), with the case. A new tutor profile on that phone, or a verification submitted with one of those documents, is refused with
 * the generic {@code tutor.not_eligible}. Lifting the case removes its markers; the retention purge removes old ones
 * ({@code TUTOR_BAN_MARKERS}). The markers survive the erasure of the tutor: they hold no personal value in the clear.
 */
@Component
class TutorBanMarkers {

	static final String PHONE = "PHONE";

	static final String DOCUMENT = "DOCUMENT";

	private final JdbcClient jdbc;

	private final CodeHasher hasher;

	private final Clock clock;

	TutorBanMarkers(JdbcClient jdbc, CodeHasher hasher, Clock clock) {
		this.jdbc = jdbc;
		this.hasher = hasher;
		this.clock = clock;
	}

	private String hash(String kind, String value) {
		return this.hasher.hmac("tutor-ban-" + kind.toLowerCase(java.util.Locale.ROOT), value);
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

	/** Records the markers of the tutor for this case (idempotent). */
	void record(UUID tutorId, UUID caseId) {
		Timestamp now = Timestamp.from(this.clock.instant());
		for (String phone : phonesOf(tutorId)) {
			insert(PHONE, hash(PHONE, phone), caseId, now);
		}
		for (String checksum : documentsOf(tutorId)) {
			insert(DOCUMENT, hash(DOCUMENT, checksum), caseId, now);
		}
	}

	private void insert(String kind, String hash, UUID caseId, Timestamp now) {
		this.jdbc.sql("""
				insert into tutor_ban_markers (id, kind, marker_hash, case_id, created_at) values (:id, :k, :h, :c, :now)
				on conflict (kind, marker_hash, case_id) do nothing""")
			.param("id", Ids.newId())
			.param("k", kind)
			.param("h", hash)
			.param("c", caseId)
			.param("now", now)
			.update();
	}

	/** The case was lifted: its markers go. */
	void forget(UUID caseId) {
		this.jdbc.sql("delete from tutor_ban_markers where case_id = :c").param("c", caseId).update();
	}

	/** Whether the account's verified phone belongs to a tutor removed by a case. */
	boolean phoneBanned(UUID userId) {
		return phonesOf(userId).stream().anyMatch((p) -> exists(PHONE, hash(PHONE, p)));
	}

	/** Whether a document of the tutor's verification belongs to a tutor removed by a case. */
	boolean documentsBanned(UUID tutorId) {
		return documentsOf(tutorId).stream().anyMatch((c) -> exists(DOCUMENT, hash(DOCUMENT, c)));
	}

	private boolean exists(String kind, String hash) {
		return this.jdbc.sql("select exists (select 1 from tutor_ban_markers where kind = :k and marker_hash = :h)")
			.param("k", kind)
			.param("h", hash)
			.query(Boolean.class)
			.single();
	}

	/** Removes markers created before {@code cutoff}; returns how many. */
	int purgeBefore(Instant cutoff) {
		return this.jdbc.sql("delete from tutor_ban_markers where created_at < :cutoff").param("cutoff", Timestamp.from(cutoff)).update();
	}

}
