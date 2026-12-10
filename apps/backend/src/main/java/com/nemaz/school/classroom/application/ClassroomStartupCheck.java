package com.nemaz.school.classroom.application;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Says at start whether the classroom can work, by names only (never a value): the chosen provider ({@code classroom.provider})
 * has no adapter on this instance (joins are refused with 503 until it is configured: INFO for the default SIMULATED, which is normal
 * while the marketplace is off, ERROR for REALTIMEKIT), or REALTIMEKIT is chosen and a preset is not named (ERROR). It never refuses
 * to start: one setting row must not take the platform down, and the join refuses on its own.
 */
@Component
class ClassroomStartupCheck implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(ClassroomStartupCheck.class);

	private final ClassroomSettings settings;

	private final VideoRoomProviders providers;

	ClassroomStartupCheck(ClassroomSettings settings, VideoRoomProviders providers) {
		this.settings = settings;
		this.providers = providers;
	}

	@Override
	public void run(ApplicationArguments args) {
		boolean realtimeKit = "REALTIMEKIT".equals(this.settings.provider());
		for (String problem : problems()) {
			if (realtimeKit) {
				log.error("Classroom: {}", problem);
			}
			else {
				// the default (SIMULATED) on a deployed instance: normal while the marketplace is off
				log.info("Classroom: {}", problem);
			}
		}
	}

	List<String> problems() {
		String provider = this.settings.provider();
		if (!this.providers.configured(provider)) {
			return List.of("the provider " + provider + " (classroom.provider) has no adapter on this instance; joins are refused until it "
					+ "is configured (docs/ops/Runbook.md, online classroom)");
		}
		if ("REALTIMEKIT".equals(provider)) {
			return this.settings.missingPresets().stream().map((key) -> "preset " + key + " is not named").toList();
		}
		return List.of();
	}

}
