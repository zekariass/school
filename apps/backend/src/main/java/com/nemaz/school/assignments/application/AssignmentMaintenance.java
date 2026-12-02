package com.nemaz.school.assignments.application;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The scheduled jobs of assignments: publishing the assignments whose time has come (every minute) and the reminder of a deadline
 * within a day (every ten minutes). Both are idempotent (a published assignment is no longer SCHEDULED, a reminder is recorded on the
 * row) and safe on several instances (ShedLock). The locked methods return {@code Integer}: ShedLock refuses primitive return types.
 */
@Component
public class AssignmentMaintenance {

	private final AssignmentService assignments;

	AssignmentMaintenance(AssignmentService assignments) {
		this.assignments = assignments;
	}

	@Scheduled(cron = "40 * * * * *", zone = "UTC")
	@SchedulerLock(name = "assignments.publish-scheduled", lockAtMostFor = "PT10M")
	public Integer publishScheduledJob() {
		return publishScheduled();
	}

	@Scheduled(cron = "10 */10 * * * *", zone = "UTC")
	@SchedulerLock(name = "assignments.due-soon", lockAtMostFor = "PT10M")
	public Integer dueSoonJob() {
		return dueSoon();
	}

	/** One pass of the publishing job (also what tests call); returns how many assignments were published. */
	public Integer publishScheduled() {
		return this.assignments.publishDue();
	}

	/** One pass of the reminder job (also what tests call); returns how many assignments were marked as reminded. */
	public Integer dueSoon() {
		return this.assignments.dueSoon();
	}

}
