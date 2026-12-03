package com.nemaz.school.reportcards.application;

import java.sql.Date;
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
 * The retention of issued documents (M41, category {@code SCHOOL_DOCUMENTS}, action DELETE): the report cards and transcripts of a
 * student whose record in a school ended are removed, with their files, once the period of the school's policy has passed since
 * they left. The seeded platform default is a long placeholder, not legally reviewed. Off while
 * {@code governance.retention.enabled} is off for the school; skips a school, a student or a file under a legal hold; each student
 * in their own transaction, which first reads the holds under the shared lock. Idempotent; logs counts only.
 */
@Component
public class ReportCardsRetention implements RetentionPurge {

	static final String CATEGORY = "SCHOOL_DOCUMENTS";

	private static final Logger log = LoggerFactory.getLogger(ReportCardsRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final DocumentRecords records;

	private final TransactionTemplate tx;

	private final Clock clock;

	ReportCardsRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, DocumentRecords records, TransactionTemplate tx,
			Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.records = records;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "reportcards";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 10 5 * * *", zone = "UTC")
	@SchedulerLock(name = "reportcards.retention", lockAtMostFor = "PT1H")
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
				select distinct school_id from school_students where status in ('WITHDRAWN', 'TRANSFERRED', 'GRADUATED') and left_on < :oldest""")
			.param("oldest", Date.valueOf(day(shortest.cutoff(now))))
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
			Date cutoff = Date.valueOf(day(rule.cutoff(now)));
			while (true) {
				List<UUID> students = this.jdbc.sql("""
						select distinct ss.student_id from school_students ss
						where ss.school_id = :school and ss.status in ('WITHDRAWN', 'TRANSFERRED', 'GRADUATED') and ss.left_on < :cutoff
						  and not exists (select 1 from school_students a where a.school_id = ss.school_id and a.student_id = ss.student_id
						                  and a.status in ('PENDING', 'ACTIVE'))
						  and exists (select 1 from school_documents d where d.student_id = ss.student_id and d.school_id = ss.school_id)
						order by ss.student_id limit :n""")
					.param("school", school)
					.param("cutoff", cutoff)
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				int purged = 0;
				for (UUID student : students) {
					Boolean removed = this.tx.execute((status) -> {
						LegalHolds.Snapshot held = this.holds.inForce();
						if (held.schoolHeld(school) || held.userHeld(student) || this.records.held(student, school)) {
							return false;
						}
						remove(student, school);
						return true;
					});
					if (Boolean.TRUE.equals(removed)) {
						purged++;
					}
				}
				total += purged;
				if (students.size() < BATCH || purged == 0) {
					break;
				}
			}
		}
		if (total > 0) {
			log.info("Report card retention: the documents of {} former student(s) removed", total);
		}
		return total;
	}

	/**
	 * Removes the student's documents of the school in the caller's transaction (also the erasure of a data-subject request).
	 * Issued documents can be deleted only through the retention hatch, opened for this transaction only.
	 */
	void remove(UUID studentId, UUID schoolId) {
		this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query(String.class).single();
		this.records.erase(studentId, schoolId);
	}

	private static LocalDate day(Instant instant) {
		return LocalDate.ofInstant(instant, ZoneOffset.UTC);
	}

}
