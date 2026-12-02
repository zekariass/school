package com.nemaz.school.idcards.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.governance.LegalHolds;
import com.nemaz.school.governance.RetentionAction;
import com.nemaz.school.governance.RetentionPolicies;
import com.nemaz.school.governance.RetentionPolicies.RetentionRule;
import com.nemaz.school.governance.RetentionPurge;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention of ended ID cards (M35, category {@code ID_CARDS}, action DELETE): a card that was revoked or replaced, or whose
 * validity ended, more than the period of its school's policy ago is deleted with its photo (when no other card uses it); the
 * attendance credential it carried stays (revoked or expired) and only loses the link. A card that is still live and valid is
 * never purged. Off while {@code governance.retention.enabled} is off for the school; skips cards of a school or person under a
 * legal hold; each card in its own transaction, which first reads the holds under the shared lock. Idempotent; logs counts only.
 */
@Component
public class IdCardRetention implements RetentionPurge {

	static final String CATEGORY = "ID_CARDS";

	private static final Logger log = LoggerFactory.getLogger(IdCardRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final IdCardService cards;

	private final TransactionTemplate tx;

	private final Clock clock;

	IdCardRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, IdCardService cards, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.cards = cards;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "idcards";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 50 4 * * *", zone = "UTC")
	@SchedulerLock(name = "idcards.retention", lockAtMostFor = "PT1H")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		RetentionRule shortest = this.policies.shortest(CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		Instant now = this.clock.instant();
		List<UUID> schools = this.jdbc.sql("""
				select distinct school_id from id_cards
				where (revoked_at is not null and revoked_at < :oldest)
				   or (status in ('ACTIVE', 'EXPIRED') and valid_until is not null and valid_until < :oldestDate)""")
			.param("oldest", Timestamp.from(shortest.cutoff(now)))
			.param("oldestDate", date(shortest.cutoff(now)))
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
			Instant cutoff = rule.cutoff(now);
			while (true) {
				List<UUID> ids = this.jdbc.sql("""
						select id from id_cards
						where school_id = :school and ((revoked_at is not null and revoked_at < :cutoff)
						   or (status in ('ACTIVE', 'EXPIRED') and valid_until is not null and valid_until < :cutoffDate))
						order by id limit :n""")
					.param("school", school)
					.param("cutoff", Timestamp.from(cutoff))
					.param("cutoffDate", date(cutoff))
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				int purged = 0;
				for (UUID id : ids) {
					if (Boolean.TRUE.equals(this.tx.execute((status) -> purge(id, school)))) {
						purged++;
					}
				}
				total += purged;
				if (ids.size() < BATCH || purged == 0) {
					break;
				}
			}
		}
		if (total > 0) {
			log.info("ID card retention: {} ended card(s) removed", total);
		}
		return total;
	}

	private boolean purge(UUID id, UUID school) {
		LegalHolds.Snapshot held = this.holds.inForce();
		record Row(UUID student, UUID staffUser, UUID photo) {
		}
		Row row = this.jdbc.sql("""
				select c.student_id, st.user_id as staff_user, c.photo_media_id from id_cards c
				left join school_staff st on st.id = c.staff_id where c.id = :id for update of c""")
			.param("id", id)
			.query((rs, i) -> new Row(rs.getObject("student_id", UUID.class), rs.getObject("staff_user", UUID.class),
					rs.getObject("photo_media_id", UUID.class)))
			.optional()
			.orElse(null);
		if (row == null || held.schoolHeld(school) || held.userHeld(row.student()) || held.userHeld(row.staffUser())) {
			return false;
		}
		this.jdbc.sql("delete from id_cards where id = :id").param("id", id).update();
		this.cards.discardIfUnused(row.photo());
		return true;
	}

	private static LocalDate date(Instant instant) {
		return instant.atZone(ZoneOffset.UTC).toLocalDate();
	}

}
