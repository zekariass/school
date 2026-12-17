package com.nemaz.school.timetable.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Timetable generator settings ({@code school.timetable.generator.*}, M38).
 *
 * @param defaultTimeLimit the search time when a request names none
 * @param maxTimeLimit the longest search a request may ask for
 * @param startsPerHour runs one user may start per hour
 * @param lease how long a RUNNING job's worker owns it; every progress report renews it
 * @param queuedStuckAfter a job still QUEUED after this long (its event was lost) is queued again
 * @param progressInterval the least time between two progress writes
 */
@ConfigurationProperties("school.timetable.generator")
public record GeneratorProperties(@DefaultValue("PT20S") Duration defaultTimeLimit, @DefaultValue("PT120S") Duration maxTimeLimit,
		@DefaultValue("20") int startsPerHour, @DefaultValue("PT2M") Duration lease, @DefaultValue("PT2M") Duration queuedStuckAfter,
		@DefaultValue("PT1S") Duration progressInterval) {
}
