package com.nemaz.school.governance.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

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
 * The retention of finished data-subject requests (category {@code DATA_SUBJECT_REQUESTS}, data without a school: the platform
 * policy): a request that ended (completed, refused, cancelled or expired) is deleted with its approvals and outcomes once the
 * period has passed since it ended, unless its person is under a legal hold. Off while {@code governance.retention.enabled} is off
 * at platform level.
 */
@Component
public class GovernanceRetention implements RetentionPurge {

	static final String CATEGORY = "DATA_SUBJECT_REQUESTS";

	private static final Logger log = LoggerFactory.getLogger(GovernanceRetention.class);

	private static final int BATCH = 500;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	GovernanceRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "governance";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 5 4 * * *", zone = "UTC")
	@SchedulerLock(name = "governance.retention", lockAtMostFor = "PT30M")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		if (!this.policies.enabled(null)) {
			return 0;
		}
		RetentionRule rule = this.policies.rule(CATEGORY, null).orElse(null);
		if (rule == null) {
			return 0;
		}
		Instant cutoff = rule.cutoff(this.clock.instant());
		int total = 0;
		while (true) {
			Integer n = this.tx.execute((status) -> {
				LegalHolds.Snapshot held = this.holds.inForce();
				return this.jdbc.sql("""
						delete from data_subject_requests where id in (
						  select id from data_subject_requests
						  where status in ('COMPLETED', 'PARTIALLY_COMPLETED', 'REFUSED', 'CANCELLED', 'EXPIRED')
						    and coalesce(completed_at, updated_at) < :cutoff
						    and not (subject_user_id = any(:users)) and not (requested_by = any(:users))
						  order by id limit :n)""")
					.param("cutoff", Timestamp.from(cutoff))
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
		if (total > 0) {
			log.info("Retention purge: {} finished data-subject request(s) removed", total);
		}
		return total;
	}

}
