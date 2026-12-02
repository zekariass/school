package com.nemaz.school.fees.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The scheduled jobs of fees. Both run every hour and both are idempotent, so they behave as daily jobs <em>per school</em>: each
 * pass bills what is due on the school's own date (a school far from UTC is served in its own morning) and a pass after downtime
 * simply catches up. Safe on several instances (ShedLock) and, if the lock ever fails, still safe: an invoice is unique per student and
 * billing period. The locked methods return {@code Integer}, never a primitive (ShedLock refuses primitives).
 */
@Component
public class FeeMaintenance {

	private static final Logger log = LoggerFactory.getLogger(FeeMaintenance.class);

	private final InvoiceRunService runs;

	private final FeeReminders reminders;

	private final FeeSettings settings;

	private final JdbcClient jdbc;

	private final Clock clock;

	FeeMaintenance(InvoiceRunService runs, FeeReminders reminders, FeeSettings settings, JdbcClient jdbc, Clock clock) {
		this.runs = runs;
		this.reminders = reminders;
		this.settings = settings;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Scheduled(cron = "0 10 * * * *", zone = "UTC")
	@SchedulerLock(name = "fees.schedule-run", lockAtMostFor = "PT50M")
	public Integer scheduleRunJob() {
		return runSchedules();
	}

	@Scheduled(cron = "0 40 * * * *", zone = "UTC")
	@SchedulerLock(name = "fees.reminders", lockAtMostFor = "PT30M")
	public Integer remindersJob() {
		return sendReminders();
	}

	/**
	 * One pass of the invoicing job (also what tests call): every ACTIVE schedule of a school with the feature whose next period is
	 * due in the school's own date is billed. Returns how many invoices were created.
	 */
	public Integer runSchedules() {
		// the school's date can be a day ahead of UTC's: look one day ahead, the exact test is per school
		List<Due> due = this.jdbc.sql("""
				select id, school_id from fee_billing_schedules
				where status = 'ACTIVE' and next_run_on is not null and next_run_on <= :horizon
				order by next_run_on, id""")
			.param("horizon", LocalDate.now(this.clock.withZone(ZoneOffset.UTC)).plusDays(1))
			.query((rs, i) -> new Due(rs.getObject("id", UUID.class), rs.getObject("school_id", UUID.class)))
			.list();
		int created = 0;
		for (Due d : due) {
			try {
				if (this.settings.featureEnabled(d.schoolId())) {
					created += this.runs.runSchedule(d.schoolId(), d.scheduleId());
				}
			}
			catch (RuntimeException ex) {
				// one failing schedule must not stop the others; the next pass tries it again
				log.error("Fee schedule {} could not be run: {}", d.scheduleId(), ex.getClass().getSimpleName());
			}
		}
		return created;
	}

	/** One pass of the reminder job (also what tests call): overdue status changes and the due and overdue notices written. */
	public Integer sendReminders() {
		return this.reminders.run();
	}

	private record Due(UUID scheduleId, UUID schoolId) {
	}

}
