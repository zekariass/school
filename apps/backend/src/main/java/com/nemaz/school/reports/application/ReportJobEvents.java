package com.nemaz.school.reports.application;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

import com.nemaz.school.reports.ReportJobQueued;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Starts the background work of a report. Delivery is at least once and the worker takes the job's lease first, so a redelivered
 * event is harmless. The work runs on the module's own small pool (a report can take minutes and must not hold a thread of the shared
 * event executor); when the pool is full the job simply stays QUEUED and the sweeper queues it again.
 */
@Component
class ReportJobEvents {

	private static final Logger log = LoggerFactory.getLogger(ReportJobEvents.class);

	private final ReportJobWorker worker;

	private final ThreadPoolExecutor pool;

	ReportJobEvents(ReportJobWorker worker, @Qualifier("reportWorkerPool") ThreadPoolExecutor pool) {
		this.worker = worker;
		this.pool = pool;
	}

	@ApplicationModuleListener
	void on(ReportJobQueued event) {
		try {
			this.pool.execute(() -> this.worker.run(event.jobId()));
		}
		catch (RejectedExecutionException ex) {
			log.warn("Report workers are busy; job {} waits", event.jobId());
		}
	}

}
