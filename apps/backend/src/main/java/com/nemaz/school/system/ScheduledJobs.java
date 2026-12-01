package com.nemaz.school.system;

import java.time.Instant;
import java.util.List;

/**
 * The last run of every scheduled job ({@code @Scheduled} + {@code @SchedulerLock}) for the platform health overview (M13d,
 * docs/Safeguarding_Rules.md S7.5). ShedLock records no results, so {@code system.scheduling.ScheduledJobRunRecorder} wraps
 * every locked method (inside the lock, so a run skipped because another instance holds it is not counted) and writes
 * {@code scheduled_job_runs}. Nothing personal is kept: the job name, times, the outcome and the exception CLASS of a failure
 * (never its message).
 */
public interface ScheduledJobs {

	/**
	 * Every {@code @SchedulerLock} job of the application, sorted by name, with its last recorded run (the run fields are null
	 * and the counters zero for a job that has not run since the table exists). Names recorded by jobs that no longer exist are
	 * included as well.
	 */
	List<JobRun> all();

	/** {@code lastOutcome} is SUCCESS or FAILURE; {@code running} is true while a run has started and not finished. */
	record JobRun(String name, Instant lastStartedAt, Instant lastFinishedAt, String lastOutcome, String lastErrorClass,
			Long lastDurationMs, long runsTotal, long failuresTotal, boolean running) {
	}

}
