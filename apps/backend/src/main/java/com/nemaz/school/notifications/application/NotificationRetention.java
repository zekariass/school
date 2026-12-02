package com.nemaz.school.notifications.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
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
 * The retention of inbox rows (category {@code NOTIFICATIONS}, M21a): a notification older than the policy of its school (the
 * platform's for one without a school) is deleted with its delivery rows, unless its recipient or its school is under a legal
 * hold. Does nothing while {@code governance.retention.enabled} is off for the school. Batches of 1,000 in their own transactions,
 * each reading the holds under the shared hold lock; idempotent; logs counts only.
 */
@Component
public class NotificationRetention implements RetentionPurge {

	static final String CATEGORY = "NOTIFICATIONS";

	private static final Logger log = LoggerFactory.getLogger(NotificationRetention.class);

	private static final int BATCH = 1000;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	NotificationRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "notifications";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 20 4 * * *", zone = "UTC")
	@SchedulerLock(name = "notifications.retention", lockAtMostFor = "PT1H")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		Instant now = this.clock.instant();
		RetentionRule shortest = this.policies.shortest(CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		List<UUID> schools = new ArrayList<>(this.jdbc.sql("""
				select distinct school_id from notifications where created_at < :oldest""")
			.param("oldest", Timestamp.from(shortest.cutoff(now)))
			.query((rs, i) -> rs.getObject(1, UUID.class))
			.list());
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
				Integer n = this.tx.execute((status) -> {
					LegalHolds.Snapshot held = this.holds.inForce();
					if (held.schoolHeld(school)) {
						return 0;
					}
					return this.jdbc.sql("""
							delete from notifications where id in (
							  select id from notifications where school_id is not distinct from :school and created_at < :cutoff
							    and not (user_id = any(:users))
							  order by id limit :n)""")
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
		if (total > 0) {
			log.info("Retention purge: {} notification(s) removed", total);
		}
		return total;
	}

}
