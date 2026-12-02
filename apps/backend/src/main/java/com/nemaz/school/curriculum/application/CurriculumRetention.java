package com.nemaz.school.curriculum.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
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
 * The retention of the two tables that hold children's learning data (M21a rules, registered by M16b): categories
 * {@code LEARNING_EVIDENCE} (older than the policy's period since {@code observed_at}) and {@code MASTERY_RECORDS} (since
 * {@code decided_at}), both DELETE. The platform defaults are placeholders pending counsel (long, not reviewed). Off while
 * {@code governance.retention.enabled} is off; each batch first takes the shared legal-hold lock and skips a school or a student
 * under a hold; idempotent; logs counts only.
 */
@Component
public class CurriculumRetention implements RetentionPurge {

	static final String EVIDENCE = "LEARNING_EVIDENCE";

	static final String MASTERY = "MASTERY_RECORDS";

	private static final Logger log = LoggerFactory.getLogger(CurriculumRetention.class);

	private static final int BATCH = 1000;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	CurriculumRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "curriculum";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(EVIDENCE, RetentionAction.DELETE, MASTERY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 35 4 * * *", zone = "UTC")
	@SchedulerLock(name = "curriculum.retention", lockAtMostFor = "PT1H")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		int total = purge(EVIDENCE, "learning_evidence", "observed_at") + purge(MASTERY, "mastery_records", "decided_at");
		if (total > 0) {
			log.info("Retention purge: {} curriculum row(s) removed", total);
		}
		return total;
	}

	private int purge(String category, String table, String timeColumn) {
		Instant now = this.clock.instant();
		RetentionRule shortest = this.policies.shortest(category).orElse(null);
		if (shortest == null) {
			return 0;
		}
		List<UUID> schools = this.jdbc.sql("select distinct school_id from " + table + " where " + timeColumn + " < :oldest")
			.param("oldest", Timestamp.from(shortest.cutoff(now)))
			.query((rs, i) -> rs.getObject(1, UUID.class))
			.list();
		int total = 0;
		for (UUID school : schools) {
			if (!this.policies.enabled(school)) {
				continue;
			}
			RetentionRule rule = this.policies.rule(category, school).orElse(null);
			if (rule == null) {
				continue;
			}
			Timestamp cutoff = Timestamp.from(rule.cutoff(now));
			while (true) {
				Integer n = this.tx.execute((status) -> {
					LegalHolds.Snapshot held = this.holds.inForce();
					if (held.schoolHeld(school)) {
						return 0;
					}
					return this.jdbc.sql("delete from " + table + " where id in (select id from " + table + " where school_id = :school and "
							+ timeColumn + " < :cutoff and not (student_id = any(:users)) order by id limit :n)")
						.param("school", school)
						.param("cutoff", cutoff)
						.param("users", held.userArray())
						.param("n", BATCH)
						.update();
				});
				int purged = (n != null) ? n : 0;
				total += purged;
				if (purged < BATCH) {
					break;
				}
			}
		}
		return total;
	}

}
