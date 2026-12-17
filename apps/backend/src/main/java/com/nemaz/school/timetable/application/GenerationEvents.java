package com.nemaz.school.timetable.application;

import com.nemaz.school.timetable.TimetableGenerationRequested;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Starts the background work of a generation job. Delivery is at least once, so the listener is idempotent: {@link GenerationRunner}
 * takes the job's lease first. Errors never propagate (the job ends as FAILED, and the user decides whether to run it again).
 */
@Component
class GenerationEvents {

	private final GenerationRunner runner;

	GenerationEvents(GenerationRunner runner) {
		this.runner = runner;
	}

	@ApplicationModuleListener
	void on(TimetableGenerationRequested event) {
		this.runner.run(event.jobId());
	}

}
