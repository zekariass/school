package com.nemaz.school.moderation.application;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.moderation.EvidenceCases;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** t6 governance (M21a): {@link EvidenceCases} from {@code moderation_cases} (a purged case is gone, so its hold ends). */
@Component
class EvidenceCaseLookup implements EvidenceCases {

	private final JdbcClient jdbc;

	EvidenceCaseLookup(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Set<UUID> stillHeld(Collection<UUID> caseIds) {
		if (caseIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(this.jdbc.sql("select id from moderation_cases where id = any(:ids)")
			.param("ids", caseIds.toArray(UUID[]::new))
			.query(UUID.class)
			.list());
	}

	@Override
	public boolean standingCaseAbout(String targetType, UUID targetId) {
		return this.jdbc.sql("""
				select exists (select 1 from moderation_cases where target_type = :t and target_id = :id
				               and status in ('OPEN', 'ASSIGNED', 'ESCALATED'))""")
			.param("t", targetType)
			.param("id", targetId)
			.query(Boolean.class)
			.single();
	}

	@Override
	public Set<UUID> standing(Collection<UUID> caseIds) {
		if (caseIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(this.jdbc.sql("select id from moderation_cases where id = any(:ids) and status in ('OPEN', 'ASSIGNED', 'ESCALATED')")
			.param("ids", caseIds.toArray(UUID[]::new))
			.query(UUID.class)
			.list());
	}

	@Override
	public boolean standingCaseWithSubject(UUID userId) {
		return this.jdbc.sql("""
				select exists (select 1 from moderation_cases where subject_user_id = :u and status in ('OPEN', 'ASSIGNED', 'ESCALATED'))""")
			.param("u", userId)
			.query(Boolean.class)
			.single();
	}

}
