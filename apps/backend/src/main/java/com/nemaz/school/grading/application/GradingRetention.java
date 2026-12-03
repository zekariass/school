package com.nemaz.school.grading.application;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * The grading module's retention (M21a, category {@code GRADING_RECORDS}): the marks and period grades of a student whose record
 * in a school ended (withdrawn, transferred or graduated) go once the period of that school's policy has passed since they left
 * (the seeded platform default is a long placeholder, 10 years, not legally reviewed). Off while {@code governance.retention.enabled}
 * is off for the school; skips a school or student under a legal hold; each student in their own transaction, which first reads the
 * holds under the shared hold lock; never touches a student who is enrolled again in the school. Idempotent; logs counts only.
 * A published report card or transcript (M41) is a snapshot and has its own category.
 */
@Component
public class GradingRetention implements RetentionPurge {

	static final String CATEGORY = "GRADING_RECORDS";

	/** t1 exams (M42): integrity signals and accommodations, kept for a shorter period than the marks, whoever the student is now. */
	static final String EXAM_CATEGORY = "EXAM_INTEGRITY_RECORDS";

	private static final Logger log = LoggerFactory.getLogger(GradingRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final GradingRecords records;

	private final TransactionTemplate tx;

	private final Clock clock;

	GradingRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, GradingRecords records, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.records = records;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "grading";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE, EXAM_CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 50 4 * * *", zone = "UTC")
	@SchedulerLock(name = "grading.retention", lockAtMostFor = "PT1H")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		return purgeExamRecords() + purgeMarks();
	}

	/**
	 * Signals older than the period and accommodations of sittings that closed longer ago go; a school or student under a legal hold
	 * keeps them. Returns the number of rows removed.
	 */
	private int purgeExamRecords() {
		RetentionRule shortest = this.policies.shortest(EXAM_CATEGORY).orElse(null);
		if (shortest == null) {
			return 0;
		}
		Instant now = this.clock.instant();
		Timestamp oldest = Timestamp.from(shortest.cutoff(now));
		List<UUID> schools = this.jdbc.sql("""
				select school_id from quiz_attempt_events where occurred_at < :oldest
				union select ac.school_id from exam_accommodations ac join exam_sittings es on es.id = ac.exam_sitting_id where es.closes_at < :oldest""")
			.param("oldest", oldest)
			.query(UUID.class)
			.list();
		int total = 0;
		for (UUID school : schools) {
			RetentionRule rule = this.policies.enabled(school) ? this.policies.rule(EXAM_CATEGORY, school).orElse(null) : null;
			if (rule == null) {
				continue;
			}
			Timestamp cutoff = Timestamp.from(rule.cutoff(now));
			Integer removed = this.tx.execute((status) -> {
				LegalHolds.Snapshot held = this.holds.inForce();
				if (held.schoolHeld(school)) {
					return 0;
				}
				List<UUID> students = this.jdbc.sql("""
						select t.student_id from quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id
						where e.school_id = :school and e.occurred_at < :cutoff
						union select ac.student_id from exam_accommodations ac join exam_sittings es on es.id = ac.exam_sitting_id
						where ac.school_id = :school and es.closes_at < :cutoff""")
					.param("school", school)
					.param("cutoff", cutoff)
					.query(UUID.class)
					.list();
				int count = 0;
				for (UUID student : students) {
					if (held.userHeld(student)) {
						continue;
					}
					count += this.jdbc.sql("""
							delete from quiz_attempt_events e using quiz_attempts t
							where t.id = e.attempt_id and t.student_id = :student and e.school_id = :school and e.occurred_at < :cutoff""")
						.param("student", student)
						.param("school", school)
						.param("cutoff", cutoff)
						.update();
					count += this.jdbc.sql("""
							delete from exam_accommodations ac using exam_sittings es
							where es.id = ac.exam_sitting_id and ac.student_id = :student and ac.school_id = :school and es.closes_at < :cutoff""")
						.param("student", student)
						.param("school", school)
						.param("cutoff", cutoff)
						.update();
				}
				return count;
			});
			total += (removed == null) ? 0 : removed;
		}
		if (total > 0) {
			log.info("Grading retention: {} exam signal and accommodation row(s) removed", total);
		}
		return total;
	}

	private int purgeMarks() {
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
						  and (exists (select 1 from assessment_results r where r.student_id = ss.student_id and r.school_id = ss.school_id)
						    or exists (select 1 from period_grades p where p.student_id = ss.student_id and p.school_id = ss.school_id)
						    or exists (select 1 from period_results x where x.student_id = ss.student_id and x.school_id = ss.school_id)
						    or exists (select 1 from result_amendments am where am.student_id = ss.student_id and am.school_id = ss.school_id)
						    or exists (select 1 from quiz_attempts qa where qa.student_id = ss.student_id and qa.school_id = ss.school_id)
						    or exists (select 1 from exam_accommodations ea where ea.student_id = ss.student_id and ea.school_id = ss.school_id))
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
						if (held.schoolHeld(school) || held.userHeld(student)) {
							return false;
						}
						// t1 marklists (M40): the ledger of amendments is append-only; this transaction, and only this one, may delete from it
						this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query(String.class).single();
						this.records.erase(student, school, Set.of());
						this.records.purgeAmendments(student, school);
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
			log.info("Grading retention: the marks of {} former student(s) removed", total);
		}
		return total;
	}

	private static LocalDate day(Instant instant) {
		return LocalDate.ofInstant(instant, ZoneOffset.UTC);
	}

}
