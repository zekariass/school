package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import com.nemaz.school.governance.LegalHolds;
import com.nemaz.school.governance.RetentionAction;
import com.nemaz.school.governance.RetentionPolicies;
import com.nemaz.school.governance.RetentionPurge;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention of the family's words in a dispute of a lesson or (M47c) of a group session (category {@code TUTORING_DISPUTE_NOTES}, action
 * ANONYMIZE, M21a rules): once the
 * platform policy's period has passed since a dispute was decided, its note is erased (the reason code, the outcome and the dates stay
 * as the booking's record). Skips the people under a legal hold (the adult who opened it, the tutor); does nothing while
 * {@code governance.retention.enabled} is off for the platform (the data has no school). Idempotent; logs counts only. The accounting
 * rows (bookings, refunds, the wallet ledger) are not purged here: their periods are for counsel.
 */
@Component
public class TutoringRetention implements RetentionPurge {

	static final String CATEGORY = "TUTORING_DISPUTE_NOTES";

	private static final Logger log = LoggerFactory.getLogger(TutoringRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	TutoringRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "tutoring";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.ANONYMIZE);
	}

	@Scheduled(cron = "0 25 5 * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.retention", lockAtMostFor = "PT30M")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		if (!this.policies.enabled(null)) {
			return 0;
		}
		RetentionPolicies.RetentionRule rule = this.policies.rule(CATEGORY, null).orElse(null);
		if (rule == null) {
			return 0;
		}
		Instant now = this.clock.instant();
		Timestamp cutoff = Timestamp.from(rule.cutoff(now));
		int total = 0;
		while (true) {
			Integer n = this.tx.execute((status) -> {
				LegalHolds.Snapshot held = this.holds.inForce();
				return this.jdbc.sql("""
						update tutoring_disputes d set note = null, note_erased_at = :now
						 where d.id in (
						   select x.id from tutoring_disputes x
						     left join tutoring_bookings b on b.id = x.booking_id
						     left join tutoring_group_enrolments e on e.id = x.group_enrolment_id
						    where x.status = 'DECIDED' and x.note is not null and x.decided_at < :cutoff
						      and not (coalesce(x.opened_by, b.tutor_id, e.tutor_id) = any(:users)) and not (coalesce(b.tutor_id, e.tutor_id) = any(:users))
						    order by x.decided_at limit :n)""")
					.param("now", Timestamp.from(now))
					.param("cutoff", cutoff)
					.param("users", held.userArray())
					.param("n", BATCH)
					.update();
			});
			int done = (n != null) ? n : 0;
			total += done;
			if (done < BATCH) {
				break;
			}
		}
		if (total > 0) {
			log.info("Retention: {} tutoring dispute note(s) erased", total);
		}
		return total;
	}

}
