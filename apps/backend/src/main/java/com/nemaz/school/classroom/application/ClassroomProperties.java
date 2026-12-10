package com.nemaz.school.classroom.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Deployment-level settings of the classroom ({@code school.classroom.*}). What a platform administrator changes at run time
 * (provider, presets, join window) are platform settings ({@code classroom.*} in {@code R__20_definitions.sql}); the RealtimeKit
 * adapter has its own block ({@code school.classroom.realtimekit.*}); the simulated provider is
 * {@code school.classroom.simulated.enabled} (local and test only).
 *
 * @param webhookMaxBytes the largest webhook body read (larger: 413 before the signature is computed)
 * @param webhookPerMinute webhook calls per client address and minute (fails closed)
 * @param joinPerMinute joins per person and minute (each mints a token at the provider; fails closed)
 * @param maxJoinsPerSeat joins of one seat (each creates a provider participant); the database caps the list at 50
 * @param displayNameRetention how long after its room ended (or was created) a seat keeps the first name it was given
 * @param roomRetention how long rooms, seats, presence and usage are kept (reports compare a year)
 * @param webhookEventRetention how long the normalized webhook events (the replay guard) are kept
 * @param reconcileLookback rooms created within this period are reconciled with the provider's session report each night
 */
@ConfigurationProperties("school.classroom")
public record ClassroomProperties(@DefaultValue("65536") int webhookMaxBytes, @DefaultValue("600") int webhookPerMinute,
		@DefaultValue("10") int joinPerMinute, @DefaultValue("50") int maxJoinsPerSeat,
		@DefaultValue("P30D") Duration displayNameRetention, @DefaultValue("P400D") Duration roomRetention,
		@DefaultValue("P30D") Duration webhookEventRetention, @DefaultValue("P2D") Duration reconcileLookback) {

	public ClassroomProperties {
		maxJoinsPerSeat = Math.max(1, Math.min(50, maxJoinsPerSeat));
	}

}
