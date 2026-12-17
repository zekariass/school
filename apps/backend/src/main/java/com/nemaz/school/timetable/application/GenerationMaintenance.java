package com.nemaz.school.timetable.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.timetable.TimetableGenerationRequested;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Housekeeping of generation jobs (M38). A RUNNING job whose lease passed lost its worker (the instance died or restarted): it ends as
 * FAILED {@code interrupted}, and the draft was never touched because the result is written in one transaction at the end. A job still
 * QUEUED after a while (its event was lost) is queued again; the runner takes the lease first, so this is harmless when the worker is
 * merely slow.
 */
@Component
public class GenerationMaintenance {

	private static final Logger log = LoggerFactory.getLogger(GenerationMaintenance.class);

	private final GenerationStore store;

	private final GeneratorProperties properties;

	private final ApplicationEventPublisher events;

	private final AuditLog audit;

	GenerationMaintenance(GenerationStore store, GeneratorProperties properties, ApplicationEventPublisher events, AuditLog audit) {
		this.store = store;
		this.properties = properties;
		this.events = events;
		this.audit = audit;
	}

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
	@SchedulerLock(name = "timetable.generation-sweep", lockAtMostFor = "PT5M")
	@Transactional
	public Integer sweep() {
		int handled = 0;
		for (UUID id : this.store.lostWorkers()) {
			var job = this.store.find(id).orElse(null);
			if (job != null && this.store.fail(id, "interrupted")) {
				this.audit.record(AuditEntry.of("timetable.generation.fail", AuditOutcome.FAILURE)
					.actor(job.requestedBy())
					.target("timetable_generation_job", id)
					.school(job.schoolId())
					.metadata("code", "interrupted"));
				log.warn("The timetable generation job {} lost its worker", id);
				handled++;
			}
		}
		List<UUID[]> queued = this.store.staleQueued(this.properties.queuedStuckAfter());
		for (UUID[] job : queued) {
			this.events.publishEvent(new TimetableGenerationRequested(job[0], job[1]));
			handled++;
		}
		return handled;
	}

}
