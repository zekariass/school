package com.nemaz.school.assignments.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentFiles.Owner;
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
 * The assignments module's retention (M21a checklist, category {@code ASSIGNMENT_SUBMISSIONS}, action DELETE): what children handed
 * in (text, feedback and files) is deleted once the period of the school's policy has passed since the attempt was started and its
 * assignment is CLOSED or ARCHIVED (work still being collected is never purged). The assignments themselves stay: they are the
 * school's class content and hold no child's data. Does nothing while {@code governance.retention.enabled} is off for the school
 * or without a policy; each attempt is purged in its own transaction that first reads the legal holds under the shared hold lock
 * and skips every attempt of a held school or student. Idempotent; logs counts only.
 */
@Component
public class AssignmentRetention implements RetentionPurge {

	static final String CATEGORY = "ASSIGNMENT_SUBMISSIONS";

	private static final Logger log = LoggerFactory.getLogger(AssignmentRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final AssignmentFiles files;

	private final TransactionTemplate tx;

	private final Clock clock;

	AssignmentRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, AssignmentFiles files, TransactionTemplate tx,
			Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.files = files;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "assignments";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 50 4 * * *", zone = "UTC")
	@SchedulerLock(name = "assignments.retention", lockAtMostFor = "PT1H")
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
				select distinct s.school_id from assignment_submissions s join assignments a on a.id = s.assignment_id
				where s.created_at < :oldest and a.status in ('CLOSED', 'ARCHIVED')""")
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
						select s.id from assignment_submissions s join assignments a on a.id = s.assignment_id
						where s.school_id = :school and s.created_at < :cutoff and a.status in ('CLOSED', 'ARCHIVED') order by s.id limit :n""")
					.param("school", school)
					.param("cutoff", cutoff)
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				int purged = 0;
				for (UUID id : ids) {
					if (Boolean.TRUE.equals(this.tx.execute((status) -> purge(id, school, cutoff)))) {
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
			log.info("Assignments retention: {} attempt(s) removed", total);
		}
		return total;
	}

	private boolean purge(UUID id, UUID school, Timestamp cutoff) {
		LegalHolds.Snapshot held = this.holds.inForce();
		// the owners of the work: the student, or every member of the group (and every contributor) for a group's shared work
		boolean expired = this.jdbc.sql("""
				select s.id from assignment_submissions s join assignments a on a.id = s.assignment_id
				where s.id = :id and s.created_at < :cutoff and a.status in ('CLOSED', 'ARCHIVED') for update of s""")
			.param("id", id)
			.param("cutoff", cutoff)
			.query(UUID.class)
			.optional()
			.isPresent();
		if (!expired || held.schoolHeld(school)) {
			return false;
		}
		List<UUID> owners = this.jdbc.sql("""
				select s.student_id from assignment_submissions s where s.id = :id and s.student_id is not null
				union
				select gm.student_id from assignment_submissions s join assignment_group_members gm on gm.group_id = s.group_id where s.id = :id
				union
				select c.student_id from submission_contributions c where c.submission_id = :id""")
			.param("id", id)
			.query(UUID.class)
			.list();
		if (owners.stream().anyMatch(held::userHeld)) {
			return false;
		}
		this.files.discardAll(Owner.SUBMISSION, id);
		this.jdbc.sql("delete from assignment_submissions where id = :id").param("id", id).update();
		return true;
	}

}
