package com.nemaz.school.portfolio.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
 * The portfolio module's retention (M21a, category {@code PORTFOLIO_DELETED_ITEMS}) and the only code that removes portfolio rows
 * for good: the one portfolio class that opens the escape hatch of the append-only {@code portfolio_approvals} (listed in
 * {@code AppendOnlyTablesTest}). Two passes, both off while {@code governance.retention.enabled} is off for the item's school, both
 * skipping items of a school or student under a legal hold:
 * <ol>
 * <li><b>Evidence release (U-27):</b> an item whose moderation case no longer exists (the case's own retention removed it) is
 * released: {@code moderation_case_id} is cleared, and an item its creator or a reviewer deleted while it was held now loses its
 * text, tags, comments and files, as the delete would have done.</li>
 * <li><b>Tombstones:</b> a deleted item (not held) is removed with its history, comments, tags and attachment rows once the
 * period of its school's policy has passed since it was deleted.</li>
 * <li><b>Deleted collections (M20):</b> a deleted collection is removed with its append-only history and its places once the same period has
 * passed (never in a school or of a student under a legal hold).</li>
 * </ol>
 * Each item in its own transaction, which first reads the holds under the shared hold lock. Idempotent; logs counts only.
 */
@Component
public class PortfolioRetention implements RetentionPurge {

	static final String CATEGORY = "PORTFOLIO_DELETED_ITEMS";

	private static final Logger log = LoggerFactory.getLogger(PortfolioRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final EvidenceCases evidence;

	private final PortfolioMedia media;

	private final PortfolioItemExtras extras;

	private final MediaService files;

	private final TransactionTemplate tx;

	private final Clock clock;

	PortfolioRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, EvidenceCases evidence, PortfolioMedia media,
			PortfolioItemExtras extras, MediaService files, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.evidence = evidence;
		this.media = media;
		this.extras = extras;
		this.files = files;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "portfolio";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 35 4 * * *", zone = "UTC")
	@SchedulerLock(name = "portfolio.retention", lockAtMostFor = "PT1H")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		int released = releaseEvidence();
		int purged = purgeTombstones();
		// t1 portfolio (M20): deleted collections go with the same period as deleted items
		int collections = purgeCollectionTombstones();
		if (released + purged + collections > 0) {
			log.info("Portfolio retention: {} evidence hold(s) released, {} deleted item(s) and {} deleted collection(s) removed", released,
					purged, collections);
		}
		return released + purged + collections;
	}

	// --- evidence release (U-27) --------------------------------------------------------------------------------------------

	private record Held(UUID id, UUID caseId, UUID schoolId) {
	}

	private int releaseEvidence() {
		int released = 0;
		UUID after = null;
		Map<UUID, Boolean> enabled = new HashMap<>();
		while (true) {
			List<Held> page = this.jdbc.sql("""
					select id, moderation_case_id, school_id from portfolio_items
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
			for (Held item : page) {
				if (live.contains(item.caseId()) || !enabled.computeIfAbsent(item.schoolId(), this.policies::enabled)) {
					continue;
				}
				if (Boolean.TRUE.equals(this.tx.execute((status) -> release(item)))) {
					released++;
				}
			}
			if (page.size() < BATCH) {
				return released;
			}
		}
	}

	private boolean release(Held item) {
		LegalHolds.Snapshot held = this.holds.inForce();
		record State(UUID student, boolean deleted) {
		}
		State state = this.jdbc.sql("""
				select student_id, deleted_at is not null from portfolio_items where id = :id and moderation_case_id = :c for update""")
			.param("id", item.id())
			.param("c", item.caseId())
			.query((rs, i) -> new State(rs.getObject(1, UUID.class), rs.getBoolean(2)))
			.optional()
			.orElse(null);
		if (state == null || held.schoolHeld(item.schoolId()) || held.userHeld(state.student())) {
			return false;
		}
		if (state.deleted()) {
			// the delete the hold postponed (PortfolioItemService.erase): text, tags, comments and files go now
			this.jdbc.sql("""
					update portfolio_items set title = null, description = null, reflection = null, text_content = null,
					  updated_at = :now where id = :id""")
				.param("now", Timestamp.from(this.clock.instant()))
				.param("id", item.id())
				.update();
			this.jdbc.sql("delete from portfolio_item_tags where item_id = :id").param("id", item.id()).update();
			this.jdbc.sql("update portfolio_comments set status = 'DELETED', body = null, hide_reason = null where item_id = :id")
				.param("id", item.id())
				.update();
			this.extras.retract(item.id());
			this.media.discardAll(item.id());
		}
		this.jdbc.sql("update portfolio_items set moderation_case_id = null where id = :id").param("id", item.id()).update();
		return true;
	}

	// --- tombstones -------------------------------------------------------------------------------------------------------

	private int purgeTombstones() {
		RetentionRule shortest = this.policies.shortest(CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		Instant now = this.clock.instant();
		List<UUID> schools = this.jdbc.sql("""
				select distinct school_id from portfolio_items where deleted_at < :oldest and moderation_case_id is null""")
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
						select id from portfolio_items where school_id = :school and deleted_at < :cutoff and moderation_case_id is null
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
						UUID student = this.jdbc.sql("""
								select student_id from portfolio_items where id = :id and deleted_at < :cutoff and moderation_case_id is null
								for update""")
							.param("id", id)
							.param("cutoff", cutoff)
							.query(UUID.class)
							.optional()
							.orElse(null);
						if (student == null || held.schoolHeld(school) || held.userHeld(student)) {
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

	// --- deleted collections (t1 portfolio, M20) ----------------------------------------------------------------------------

	private int purgeCollectionTombstones() {
		RetentionRule shortest = this.policies.shortest(CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		Instant now = this.clock.instant();
		List<UUID> schools = this.jdbc.sql("select distinct school_id from portfolio_collections where deleted_at < :oldest")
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
				List<UUID> ids = this.jdbc.sql("select id from portfolio_collections where school_id = :school and deleted_at < :cutoff order by id limit :n")
					.param("school", school)
					.param("cutoff", cutoff)
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				int purged = 0;
				for (UUID id : ids) {
					Boolean removed = this.tx.execute((status) -> {
						LegalHolds.Snapshot held = this.holds.inForce();
						UUID student = this.jdbc.sql("select student_id from portfolio_collections where id = :id and deleted_at < :cutoff for update")
							.param("id", id)
							.param("cutoff", cutoff)
							.query(UUID.class)
							.optional()
							.orElse(null);
						if (student == null || held.schoolHeld(school) || held.userHeld(student)) {
							return false;
						}
						removeCollection(id);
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

	/** Removes a collection for good: its history (through the transaction-local escape hatch of the append-only table), its places and the row. The caller checked the holds. */
	void removeCollection(UUID collectionId) {
		this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query().listOfRows();
		this.jdbc.sql("delete from portfolio_collection_approvals where collection_id = :id").param("id", collectionId).update();
		this.jdbc.sql("delete from portfolio_collection_items where collection_id = :id").param("id", collectionId).update();
		this.jdbc.sql("delete from portfolio_collections where id = :id").param("id", collectionId).update();
	}

	/**
	 * Removes an item for good: its history (through the transaction-local escape hatch of the append-only table), comments,
	 * tags, attachments (the files are discarded) and the row. Only for an item that no moderation case holds; the caller holds
	 * the shared hold lock and checked the holds. Also the erasure of a data-subject request.
	 */
	void remove(UUID itemId) {
		List<UUID> attached = new ArrayList<>(this.jdbc.sql("select media_id from portfolio_attachments where item_id = :id")
			.param("id", itemId)
			.query(UUID.class)
			.list());
		this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query().listOfRows();
		this.jdbc.sql("delete from portfolio_approvals where item_id = :id").param("id", itemId).update();
		this.jdbc.sql("delete from portfolio_comments where item_id = :id").param("id", itemId).update();
		this.jdbc.sql("delete from portfolio_item_tags where item_id = :id").param("id", itemId).update();
		this.jdbc.sql("delete from portfolio_attachments where item_id = :id").param("id", itemId).update();
		this.extras.purge(itemId);
		this.jdbc.sql("delete from portfolio_items where id = :id and moderation_case_id is null").param("id", itemId).update();
		attached.forEach(this.files::discard);
	}

}
