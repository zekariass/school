package com.nemaz.school.consent.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.consent.PlatformNotices;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link PlatformNotices} over {@code policy_documents} of a country (never a school's), {@code policy_versions} and the append-only
 * {@code consent_records}. Read on every call; nothing is cached, so a newly published version applies at once.
 */
@Service
@Transactional
class PlatformNoticeService implements PlatformNotices {

	private final JdbcClient jdbc;

	private final PolicyService policies;

	private final AuditLog audit;

	private final Clock clock;

	PlatformNoticeService(JdbcClient jdbc, PolicyService policies, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.audit = audit;
		this.clock = clock;
	}

	private record Doc(UUID id, String title) {
	}

	private Optional<Doc> document(Notice notice, String countryCode) {
		if (countryCode == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("""
				select id, title from policy_documents where policy_type = :t and country_code = :c and school_id is null""")
			.param("t", notice.name())
			.param("c", countryCode.toUpperCase(Locale.ROOT))
			.query((rs, i) -> new Doc(rs.getObject("id", UUID.class), rs.getString("title")))
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<NoticeText> current(Notice notice, String countryCode, String languageCode) {
		Doc doc = document(notice, countryCode).orElse(null);
		if (doc == null) {
			return Optional.empty();
		}
		return this.policies.currentVersion(doc.id(), languageCode)
			.map((v) -> new NoticeText(v.id(), v.versionLabel(), v.languageCode(), doc.title(), v.content(), v.effectiveFrom()));
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isCurrent(Notice notice, String countryCode, UUID versionId) {
		if (versionId == null) {
			return false;
		}
		Doc doc = document(notice, countryCode).orElse(null);
		if (doc == null) {
			return false;
		}
		PolicyService.Version version = this.policies.version(versionId).orElse(null);
		if (version == null || !version.documentId().equals(doc.id()) || version.publishedAt() == null) {
			return false;
		}
		return this.policies.currentVersion(doc.id(), version.languageCode())
			.map((current) -> current.versionLabel().equals(version.versionLabel()))
			.orElse(false);
	}

	@Override
	public void accept(UUID userId, Notice notice, String countryCode, UUID versionId) {
		if (!isCurrent(notice, countryCode, versionId)) {
			throw ApiException.conflict("consent.version_outdated");
		}
		AdvisoryLocks.acquire(this.jdbc, "platform-notice:" + userId + ":" + versionId);
		boolean already = this.jdbc.sql("""
				select exists (select 1 from consent_records where subject_user_id = :u and granted_by_user_id = :u
				               and consent_type = :t and policy_version_id = :v and decision = 'GRANTED')""")
			.param("u", userId)
			.param("t", notice.name())
			.param("v", versionId)
			.query(Boolean.class)
			.single();
		if (already) {
			return;
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into consent_records (id, policy_version_id, consent_type, subject_user_id, granted_by_user_id, decision, method,
				                             ip, created_at)
				values (:id, :v, :t, :u, :u, 'GRANTED', 'IN_APP', cast(:ip as inet), :now)""")
			.param("id", id)
			.param("v", versionId)
			.param("t", notice.name())
			.param("u", userId)
			.param("ip", ClientRequests.ip())
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
		this.audit.record(AuditEntry.of("consent.notice.accept", AuditOutcome.SUCCESS)
			.target("consent_record", id)
			.actor(userId)
			.metadata("notice", notice.name())
			.metadata("policyVersionId", versionId.toString()));
	}

	@Override
	@Transactional(readOnly = true)
	public boolean acceptedInForce(UUID userId, Notice notice, String countryCode) {
		Doc doc = document(notice, countryCode).orElse(null);
		if (doc == null) {
			return false;
		}
		Instant since = this.policies.reconsentSince(doc.id()).orElse(null);
		return this.jdbc.sql("""
				select exists (select 1 from consent_records cr join policy_versions v on v.id = cr.policy_version_id
				               where cr.subject_user_id = :u and cr.granted_by_user_id = :u and cr.consent_type = :t
				                 and cr.decision = 'GRANTED' and v.policy_document_id = :d and v.published_at is not null
				                 and (cast(:since as timestamptz) is null or v.effective_from >= cast(:since as timestamptz)))""")
			.param("u", userId)
			.param("t", notice.name())
			.param("d", doc.id())
			.param("since", (since != null) ? Timestamp.from(since) : null)
			.query(Boolean.class)
			.single();
	}

}
