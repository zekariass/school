package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.governance.LegalHolds;
import com.nemaz.school.governance.RetentionAction;
import com.nemaz.school.governance.RetentionPolicies;
import com.nemaz.school.governance.RetentionPolicies.RetentionRule;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.moderation.EvidenceCases;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The library's retention (M21a, category {@code LIBRARY_DELETED_RESOURCES}) and the only code that removes library resource rows
 * for good (also the erasure of a data-subject request). Two passes, both off while {@code governance.retention.enabled} is off for
 * the resource's school, both skipping resources of a school or creator under a legal hold:
 * <ol>
 * <li><b>Evidence release (U-27):</b> a resource whose moderation case no longer exists (the case's own retention removed it) is
 * released: {@code moderation_case_id} is cleared, and a resource its creator or a manager deleted while it was held now loses its
 * file and tags, as the delete would have done.</li>
 * <li><b>Tombstones:</b> a deleted resource (not held) is removed with its rules and collection entries once the period of its
 * school's policy has passed since it was deleted.</li>
 * </ol>
 * Each resource in its own transaction, which first reads the holds under the shared hold lock. Idempotent; logs counts only.
 */
@Component
public class LibraryRetention implements RetentionPurge {

	static final String CATEGORY = "LIBRARY_DELETED_RESOURCES";

	private static final Logger log = LoggerFactory.getLogger(LibraryRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final EvidenceCases evidence;

	private final MediaService files;

	private final CurriculumTagging tagging;

	private final TransactionTemplate tx;

	private final Clock clock;

	LibraryRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, EvidenceCases evidence, MediaService files,
			CurriculumTagging tagging, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.evidence = evidence;
		this.files = files;
		this.tagging = tagging;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "library";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 50 4 * * *", zone = "UTC")
	@SchedulerLock(name = "library.retention", lockAtMostFor = "PT1H")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		int released = releaseEvidence();
		int purged = purgeTombstones();
		if (released + purged > 0) {
			log.info("Library retention: {} evidence hold(s) released, {} deleted resource(s) removed", released, purged);
		}
		return released + purged;
	}

	private record Held(UUID id, UUID caseId, UUID schoolId) {
	}

	private int releaseEvidence() {
		int released = 0;
		UUID after = null;
		Map<UUID, Boolean> enabled = new HashMap<>();
		while (true) {
			List<Held> page = this.jdbc.sql("""
					select id, moderation_case_id, school_id from library_resources
					where moderation_case_id is not null and (cast(:after as uuid) is null or id > :after) order by id limit :n""")
				.param("after", after)
				.param("n", BATCH)
				.query((rs, i) -> new Held(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)))
				.list();
			if (page.isEmpty()) {
				return released;
			}
			after = page.getLast().id();
			Set<UUID> live = this.evidence.stillHeld(page.stream().map(Held::caseId).toList());
			for (Held row : page) {
				if (live.contains(row.caseId()) || !enabled.computeIfAbsent(row.schoolId(), this.policies::enabled)) {
					continue;
				}
				if (Boolean.TRUE.equals(this.tx.execute((status) -> release(row)))) {
					released++;
				}
			}
			if (page.size() < BATCH) {
				return released;
			}
		}
	}

	private boolean release(Held row) {
		LegalHolds.Snapshot held = this.holds.inForce();
		record State(UUID creator, boolean deleted, UUID media) {
		}
		State state = this.jdbc.sql("""
				select created_by, deleted_at is not null, media_id from library_resources where id = :id and moderation_case_id = :c for update""")
			.param("id", row.id())
			.param("c", row.caseId())
			.query((rs, i) -> new State(rs.getObject(1, UUID.class), rs.getBoolean(2), rs.getObject(3, UUID.class)))
			.optional()
			.orElse(null);
		if (state == null || held.schoolHeld(row.schoolId()) || held.userHeld(state.creator())) {
			return false;
		}
		if (state.deleted()) {
			// the delete the hold postponed: file and tags go now
			this.tagging.removeAllTags(CurriculumTargetType.LIBRARY_RESOURCE, row.id());
			if (state.media() != null) {
				this.jdbc.sql("""
						update library_resources set media_id = null, is_downloadable = false,
						       status = case when status = 'TAKEN_DOWN' then status else 'ARCHIVED' end where id = :id""")
					.param("id", row.id())
					.update();
				this.files.discard(state.media());
			}
		}
		this.jdbc.sql("update library_resources set moderation_case_id = null, updated_at = :now where id = :id")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", row.id())
			.update();
		return true;
	}

	private int purgeTombstones() {
		RetentionRule shortest = this.policies.shortest(CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		Instant now = this.clock.instant();
		List<UUID> schools = this.jdbc.sql("""
				select distinct school_id from library_resources where deleted_at < :oldest and moderation_case_id is null""")
			.param("oldest", Timestamp.from(shortest.cutoff(now)))
			.query(UUID.class)
			.list();
		int total = 0;
		for (UUID school : schools) {
			if (!this.policies.enabled(school)) {
				continue;
			}
			RetentionRule rule = this.policies.rule(CATEGORY, school).orElse(null);
			if (rule == null) {
				continue;
			}
			Timestamp cutoff = Timestamp.from(rule.cutoff(now));
			while (true) {
				List<UUID> ids = this.jdbc.sql("""
						select id from library_resources where school_id = :school and deleted_at < :cutoff and moderation_case_id is null
						order by id limit :n""")
					.param("school", school)
					.param("cutoff", cutoff)
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				int purged = 0;
				for (UUID id : ids) {
					Boolean removed = this.tx.execute((status) -> {
						LegalHolds.Snapshot held = this.holds.inForce();
						UUID creator = this.jdbc.sql("""
								select created_by from library_resources where id = :id and deleted_at < :cutoff and moderation_case_id is null
								for update""")
							.param("id", id)
							.param("cutoff", cutoff)
							.query(UUID.class)
							.optional()
							.orElse(null);
						if (creator == null || held.schoolHeld(school) || held.userHeld(creator)) {
							return false;
						}
						remove(id);
						return true;
					});
					if (Boolean.TRUE.equals(removed)) {
						purged++;
					}
				}
				total += purged;
				if (ids.size() < BATCH || purged == 0) {
					break;
				}
			}
		}
		return total;
	}

	/**
	 * Removes a resource for good: its curriculum tags, its entries in collections, its rules (cascade), its file (discarded) and
	 * the row. Only for a resource that no moderation case holds; the caller holds the shared hold lock and checked the holds. Also
	 * the erasure of a data-subject request.
	 */
	void remove(UUID resourceId) {
		UUID media = this.jdbc.sql("select media_id from library_resources where id = :id")
			.param("id", resourceId)
			.query(UUID.class)
			.optional()
			.orElse(null);
		this.tagging.removeAllTags(CurriculumTargetType.LIBRARY_RESOURCE, resourceId);
		this.jdbc.sql("delete from resource_collection_items where resource_id = :id").param("id", resourceId).update();
		int deleted = this.jdbc.sql("delete from library_resources where id = :id and moderation_case_id is null").param("id", resourceId).update();
		if (deleted > 0 && media != null) {
			this.files.discard(media);
		}
	}

}
