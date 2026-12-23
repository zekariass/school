package com.nemaz.school.lessonplans.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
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
 * The retention of lesson plans (M21a rules): category {@code LESSON_PLANS}, a plan not changed for the policy's period goes with
 * its revisions, reviews, links and objective tags. The platform default is a placeholder pending counsel. Off while
 * {@code governance.retention.enabled} is off; each batch first takes the shared legal-hold lock and skips a school or an author
 * under a hold; idempotent; logs counts only. Also the one place that removes a plan with a history (the erasure uses it).
 */
@Component
class LessonPlanRetention implements RetentionPurge {

	static final String CATEGORY = "LESSON_PLANS";

	private static final Logger log = LoggerFactory.getLogger(LessonPlanRetention.class);

	private static final int BATCH = 500;

	private final JdbcClient jdbc;

	private final CurriculumTagging tagging;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	LessonPlanRetention(JdbcClient jdbc, CurriculumTagging tagging, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx,
			Clock clock) {
		this.jdbc = jdbc;
		this.tagging = tagging;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "lessonplans";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 50 4 * * *", zone = "UTC")
	@SchedulerLock(name = "lessonplans.retention", lockAtMostFor = "PT1H")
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
		List<UUID> schools = this.jdbc.sql("select distinct school_id from lesson_plans where updated_at < :oldest")
			.param("oldest", Timestamp.from(shortest.cutoff(now)))
			.query((rs, i) -> rs.getObject(1, UUID.class))
			.list();
		int total = 0;
		for (UUID school : schools) {
			RetentionRule rule = this.policies.enabled(school) ? this.policies.rule(CATEGORY, school).orElse(null) : null;
			if (rule == null) {
				continue;
			}
			Timestamp cutoff = Timestamp.from(rule.cutoff(now));
			int purged;
			do {
				Integer n = this.tx.execute((status) -> {
					LegalHolds.Snapshot held = this.holds.inForce();
					if (held.schoolHeld(school)) {
						return 0;
					}
					List<UUID> expired = this.jdbc.sql("""
							select id from lesson_plans where school_id = :school and updated_at < :cutoff and not (owner_id = any(:users))
							order by id limit :n for update""")
						.param("school", school)
						.param("cutoff", cutoff)
						.param("users", held.userArray())
						.param("n", BATCH)
						.query(UUID.class)
						.list();
					expired.forEach(this::remove);
					return expired.size();
				});
				purged = (n != null) ? n : 0;
				total += purged;
			}
			while (purged == BATCH);
		}
		if (total > 0) {
			log.info("Retention purge: {} lesson plan(s) removed", total);
		}
		return total;
	}

	/**
	 * Removes a plan for good, inside the caller's transaction: its objective tags, then the row of lesson_plans, which takes its
	 * revisions and reviews with it (on delete cascade) inside the SECURITY DEFINER function {@code purge_lesson_plan}, the only
	 * way past the append-only triggers of those tables (U-52). The caller checked the holds.
	 */
	void remove(UUID planId) {
		this.tagging.removeAllTags(CurriculumTargetType.LESSON_PLAN, planId);
		this.jdbc.sql("select purge_lesson_plan(:id)").param("id", planId).query(Integer.class).single();
	}

}
