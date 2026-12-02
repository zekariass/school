package com.nemaz.school.guardians.application;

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
 * The retention of guardian invitations (category {@code GUARDIAN_INVITATIONS}, action ANONYMIZE, M21a): an invitation that
 * ended (accepted, revoked, or expired) more than the period of its school's policy ago keeps its row (the link that came from it
 * refers to it) but loses the phone number or e-mail address it was sent to, the name the inviter typed and its payload: an
 * adult who never joined does not stay in the platform's records. Skips invitations of a school, a child or an accepting adult
 * under a legal hold; off while {@code governance.retention.enabled} is off for the school. Idempotent; logs counts only.
 */
@Component
public class GuardianRetention implements RetentionPurge {

	static final String CATEGORY = "GUARDIAN_INVITATIONS";

	private static final Logger log = LoggerFactory.getLogger(GuardianRetention.class);

	private static final int BATCH = 1000;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	GuardianRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "guardians";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.ANONYMIZE);
	}

	@Scheduled(cron = "0 50 4 * * *", zone = "UTC")
	@SchedulerLock(name = "guardians.retention", lockAtMostFor = "PT30M")
	public Integer retentionJob() {
		return purgeExpired();
	}

	private static final String ENDED = """
			case when status = 'ACCEPTED' then coalesce(accepted_at, expires_at)
			     when status = 'REVOKED' then revoked_at
			     else expires_at end""";

	private static final String HAS_DATA = """
			(destination_e164 is not null or destination_email is not null or guardian_name is not null or payload is not null)""";

	@Override
	public Integer purgeExpired() {
		Instant now = this.clock.instant();
		RetentionRule shortest = this.policies.shortest(CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		Timestamp nowTs = Timestamp.from(now);
		List<UUID> schools = this.jdbc.sql("select distinct school_id from invitations where " + HAS_DATA
				+ " and (status in ('ACCEPTED', 'REVOKED') or expires_at < :now) and " + ENDED + " < :oldest")
			.param("now", nowTs)
			.param("oldest", Timestamp.from(shortest.cutoff(now)))
			.query((rs, i) -> rs.getObject(1, UUID.class))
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
				Integer n = this.tx.execute((status) -> {
					LegalHolds.Snapshot held = this.holds.inForce();
					if (held.schoolHeld(school)) {
						return 0;
					}
					String candidates = "select id from invitations where school_id is not distinct from :school and " + HAS_DATA
							+ " and (status in ('ACCEPTED', 'REVOKED') or expires_at < :now) and " + ENDED + " < :cutoff"
							+ " and (student_id is null or not (student_id = any(:users)))"
							+ " and (accepted_by is null or not (accepted_by = any(:users))) order by id limit :n";
					return this.jdbc.sql("update invitations set destination_e164 = null, destination_email = null, guardian_name = null,"
							+ " payload = null where id in (" + candidates + ")")
						.param("school", school)
						.param("now", nowTs)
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
		}
		if (total > 0) {
			log.info("Retention: {} guardian invitation(s) anonymized", total);
		}
		return total;
	}

}
