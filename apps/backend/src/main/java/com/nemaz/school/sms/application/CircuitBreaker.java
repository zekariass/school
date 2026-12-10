package com.nemaz.school.sms.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * A circuit breaker per provider (per application instance): after {@code failures} consecutive failures the provider is skipped
 * for {@code openFor}; then one probe message is let through (half-open), and its result closes the circuit or opens it again.
 */
@Component
public class CircuitBreaker {

	private final Clock clock;

	private final Map<String, State> states = new ConcurrentHashMap<>();

	CircuitBreaker(Clock clock) {
		this.clock = clock;
	}

	private static final class State {

		int failures;

		Instant openUntil;

		boolean probing;

	}

	/** True when a message may be sent to the provider now (closed, or the one probe of a half-open circuit). */
	public boolean tryAcquire(String providerId) {
		State state = this.states.computeIfAbsent(providerId, (k) -> new State());
		synchronized (state) {
			if (state.openUntil == null) {
				return true;
			}
			if (this.clock.instant().isBefore(state.openUntil)) {
				return false;
			}
			if (state.probing) {
				return false;
			}
			state.probing = true;
			return true;
		}
	}

	public void success(String providerId) {
		State state = this.states.computeIfAbsent(providerId, (k) -> new State());
		synchronized (state) {
			state.failures = 0;
			state.openUntil = null;
			state.probing = false;
		}
	}

	/** Counts a failure; true when this one opened (or re-opened) the circuit. */
	public boolean failure(String providerId, int threshold, Duration openFor) {
		State state = this.states.computeIfAbsent(providerId, (k) -> new State());
		synchronized (state) {
			state.failures++;
			boolean open = state.probing || state.failures >= threshold;
			state.probing = false;
			if (open) {
				state.openUntil = this.clock.instant().plus(openFor);
				return true;
			}
			return false;
		}
	}

	/** Gives back a half-open probe that ended without an answer (an error before the result was known): no failure is counted. */
	public void release(String providerId) {
		State state = this.states.get(providerId);
		if (state != null) {
			synchronized (state) {
				state.probing = false;
			}
		}
	}

	public boolean isOpen(String providerId) {
		State state = this.states.get(providerId);
		if (state == null) {
			return false;
		}
		synchronized (state) {
			return state.openUntil != null && this.clock.instant().isBefore(state.openUntil);
		}
	}

	/** Forgets everything (tests; a provider whose configuration was replaced). */
	public void reset(String providerId) {
		this.states.remove(providerId);
	}

	public void resetAll() {
		this.states.clear();
	}

}
